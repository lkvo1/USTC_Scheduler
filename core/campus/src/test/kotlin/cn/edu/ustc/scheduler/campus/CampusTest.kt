package cn.edu.ustc.scheduler.campus

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class CasClientTest {
    @Test fun validTgcRedirectsAndYieldsTicket() { FakeCampusServer().use { server ->
        val cas = CasClient(CampusHttp(), "TGC-good", server.base)
        assertTrue(cas.isValid())
        val ticket = cas.ticket("https://jw.ustc.edu.cn/ucas-sso/login")
        assertTrue(ticket, ticket.startsWith("ST-"))
    } }

    @Test fun expiredTgcNeedsLogin() { FakeCampusServer().use { server ->
        val cas = CasClient(CampusHttp(), "TGC-expired", server.base)
        assertFalse(cas.isValid())
        assertThrows(NeedLoginException::class.java) { cas.ticket("https://jw.ustc.edu.cn/ucas-sso/login") }
    } }

    @Test fun ticketFollowsAccessGateway() { FakeCampusServer(gatewayForEams = true).use { server ->
        val cas = CasClient(CampusHttp(), "TGC-good", server.base)
        val ticket = cas.ticket(server.base + "/ucas-sso/login")
        assertTrue(ticket, ticket.startsWith("ST-"))
        assertTrue(server.requests.any { it.startsWith("GET /.isg/gateway/sso-verify") })
    } }

    @Test fun gatewaySyncStillReadsTimetable() { FakeCampusServer(gatewayForEams = true).use { server ->
        val snapshot = CampusSync(CampusEndpoints(server.base, server.base, server.base, server.base)).run("TGC-good", null, LocalDate.of(2026, 10, 9), 1L)
        assertTrue(snapshot.sources.all { it.ok })
        assertEquals(24, snapshot.events.count { it.kind == EventKind.COURSE })
    } }

    @Test fun refusedTicketIsNotAnExpiredLogin() { FakeCampusServer().use { server ->
        val cas = CasClient(CampusHttp(), "TGC-good", server.base)
        val error = assertThrows(TicketRefusedException::class.java) { cas.ticket(server.base + "/refused-service") }
        assertEquals("服务未授权", error.title)
        assertTrue(cas.isValid())
    } }

    @Test fun quotedLocationIsUnwrapped() {
        val r = HttpResult(302, "https://a.ustc.edu.cn/p", mapOf("Location" to listOf("\"/next?x=1\"")), "")
        assertEquals("https://a.ustc.edu.cn/next?x=1", r.resolvedLocation())
        val inner = HttpResult(302, "https://a.ustc.edu.cn/p", mapOf("Location" to listOf("\"https://id.ustc.edu.cn/cas/login?service=s\"&__ag_skip_recaptcha=1")), "")
        assertEquals("https://id.ustc.edu.cn/cas/login?service=s&__ag_skip_recaptcha=1", inner.resolvedLocation())
        assertEquals("https://b.ustc.edu.cn/cb", CampusHttp.upgrade("http://b.ustc.edu.cn/cb"))
        assertEquals("http://127.0.0.1:1/cb", CampusHttp.upgrade("http://127.0.0.1:1/cb"))
    }

    @Test fun queryParamDecodes() {
        assertEquals("ST-1 2", CampusHttp.queryParam("https://a/b?x=1&ticket=ST-1+2#f", "ticket"))
        assertNull(CampusHttp.queryParam("https://a/b", "ticket"))
    }
}

class CookieJarTest {
    @Test fun keepsLongValuesAndScopes() {
        var now = 0L
        val jar = CookieJar { now }
        val long = "x".repeat(1472) + "=="
        jar.receive("https://analytics.ustc.edu.cn/.isg/gateway/cas/callback", "AG_session=$long; Path=/; HttpOnly; SameSite=Lax; Max-Age=36000")
        jar.receive("https://id.ustc.edu.cn/cas/login", "SOURCEID_TGC=abc; Path=/cas")
        jar.receive("https://jw.ustc.edu.cn/x", "SHARED=1; Domain=.ustc.edu.cn; Path=/")
        jar.receive("https://jw.ustc.edu.cn/x", "EVIL=1; Domain=example.org")
        assertEquals("AG_session=$long; SHARED=1", jar.header("https://analytics.ustc.edu.cn/.isg/gateway/sso-init"))
        assertEquals("SOURCEID_TGC=abc; SHARED=1", jar.header("https://id.ustc.edu.cn/cas/login"))
        assertEquals("SHARED=1", jar.header("https://id.ustc.edu.cn/other"))
        assertNull(jar.header("https://example.org/"))
        now = 36_000_001L
        assertEquals("SHARED=1", jar.header("https://analytics.ustc.edu.cn/"))
    }

    @Test fun maxAgeZeroDeletes() {
        val jar = CookieJar()
        jar.receive("https://a.ustc.edu.cn/p", "AG_SSO_RD=v; Path=/")
        jar.receive("https://a.ustc.edu.cn/p", "AG_SSO_RD=deleted; Max-Age=0; Path=/")
        assertNull(jar.header("https://a.ustc.edu.cn/"))
    }

    @Test fun secureCookiesStayOnHttps() {
        val jar = CookieJar()
        jar.receive("https://a.ustc.edu.cn/", "S=1; Secure")
        assertNull(jar.header("http://a.ustc.edu.cn/"))
        assertEquals("S=1", jar.header("https://a.ustc.edu.cn/"))
    }
}

class EamsParserTest {
    @Test fun semestersKeepSelected() {
        val list = EamsParser.semesters(
            """<option value="301">2026年春季学期</option><option selected="selected" value="321">2026年秋季学期</option><option value="9">请选择</option>""",
        )
        assertEquals(listOf(301L, 321L), list.map { it.id })
        assertEquals(321L, list.single { it.selected }.id)
    }

    @Test fun studentIdFromRedirect() {
        assertEquals(424242L, EamsParser.studentId("https://jw.ustc.edu.cn/for-std/course-table/info/424242"))
        assertNull(EamsParser.studentId("https://jw.ustc.edu.cn/for-std/course-table/info/abc"))
    }

    @Test fun teachWeekBounds() {
        assertEquals(6, EamsParser.teachWeek("""{"weekIndex":6}"""))
        assertNull(EamsParser.teachWeek("""{"weekIndex":0}"""))
        assertNull(EamsParser.teachWeek("""{"weekIndex":40}"""))
    }

    @Test fun firstMondayFromWeek() {
        // 2026-10-09 is a Friday in week 6, so week 1 starts on Monday 2026-08-31.
        assertEquals(LocalDate.of(2026, 8, 31), EamsParser.firstMonday(LocalDate.of(2026, 10, 9), 6))
        assertEquals(LocalDate.of(2026, 10, 5), EamsParser.firstMonday(LocalDate.of(2026, 10, 5), 1))
    }

    private fun table(weekIndexes: String?) = JSONObject(
        """{"studentTableVm":{"activities":[{"courseName":"数学分析","lessonCode":"MATH1001.01","room":null,"customPlace":"合成教室",
           "building":"五教","weekday":2,"startDate":"7:50","endDate":"09:25","startUnit":1,"endUnit":2,
           "teacherDeepVms":[{"person":{"nameZh":"甲"}},{"person":{"nameZh":"乙"}}]${weekIndexes?.let { ",\"weekIndexes\":$it" } ?: ""}},
           {"courseName":"坏数据","weekday":9,"startDate":"x","endDate":"y"}]}}""",
    ).toString()

    @Test fun courseTableWithWeekIndexes() {
        val list = EamsParser.courseTable(table("[1,2,3]"), null)
        assertEquals(1, list.size)
        val a = list.single()
        assertEquals("合成教室", a.place)
        assertEquals(listOf("甲", "乙"), a.teachers)
        assertEquals(listOf(1, 2, 3), a.weeks)
        assertFalse(EamsParser.needsPerWeekFetch(table("[1]")))
    }

    @Test fun courseTableWithoutWeekIndexesUsesRequestedWeek() {
        assertTrue(EamsParser.needsPerWeekFetch(table(null)))
        assertEquals(listOf(4), EamsParser.courseTable(table(null), 4).single().weeks)
        val merged = EamsParser.merge(EamsParser.courseTable(table(null), 4) + EamsParser.courseTable(table(null), 2))
        assertEquals(listOf(2, 4), merged.single().weeks)
    }

    @Test fun weekStringsAndArrays() {
        assertEquals((1..16).toList(), EamsParser.parseWeeks("1-16"))
        assertEquals((1..8).toList() + (10..16).toList(), EamsParser.parseWeeks("1-8,10-16"))
        assertEquals(listOf(2, 4, 6), EamsParser.parseWeeks("2-6(双)"))
        assertEquals(listOf(1, 3, 5), EamsParser.parseWeeks("1~5周(单)"))
        assertEquals(listOf(3, 5, 7), EamsParser.parseWeeks("3、5、7"))
        assertEquals(emptyList<Int>(), EamsParser.parseWeeks("未排"))
        val live = JSONObject("""{"studentTableVm":{"activities":[{"courseName":"甲","lessonCode":"A","weekday":1,"startDate":"08:00","endDate":"09:35",
            "startUnit":1,"endUnit":2,"weeksArray":[1,2,3],"weeksStr":"1-3"},{"courseName":"乙","lessonCode":"B","weekday":2,"startDate":"14:00",
            "endDate":"15:35","startUnit":6,"endUnit":7,"weeksStr":"2-6(双)"}]}}""").toString()
        assertFalse(EamsParser.needsPerWeekFetch(live))
        assertEquals(listOf(listOf(1, 2, 3), listOf(2, 4, 6)), EamsParser.courseTable(live, null).map { it.weeks })
    }

    @Test fun expandPlacesMeetingsOnDates() {
        val events = EamsParser.expand(EamsParser.courseTable(table("[1,3]"), null), LocalDate.of(2026, 8, 31))
        assertEquals(2, events.size)
        assertEquals(LocalDateTime.of(2026, 9, 1, 7, 50), events[0].start)
        assertEquals(LocalDateTime.of(2026, 9, 15, 9, 25), events[1].end)
        assertEquals(EventKind.COURSE, events[0].kind)
        assertTrue(events[0].detail, events[0].detail.startsWith("第1-2节 · 甲、乙"))
    }

    @Test fun missingStudentTableIsReported() {
        assertThrows(CampusException::class.java) { EamsParser.courseTable("{}", null) }
    }
}

class YoungTest {
    @Test fun encryptionRoundTrip() {
        val token = YoungClient.PUBLIC_TOKEN
        val cipher = YoungClient.encrypt(mapOf("pageNo" to 1, "itemName" to "讲座"), 1_700_000_000_000, token)
        val plain = JSONObject(YoungClient.decrypt(cipher, token))
        assertEquals(1, plain.getInt("pageNo"))
        assertEquals("讲座", plain.getString("itemName"))
        assertEquals(1_700_000_000_000, plain.getLong("_t"))
        assertEquals(0, java.util.Base64.getDecoder().decode(cipher).size % 16)
    }

    @Test fun eventsSkipRecordsWithoutTime() {
        val events = YoungClient.events(
            listOf(
                JSONObject("""{"id":"a","itemName":"讲座","st":"2026-10-10 19:00:00","et":"2026-10-10 21:00:00","itemStatus":28,"validHour":2.0,"placeInfo":"报告厅"}"""),
                JSONObject("""{"id":"b","itemName":"无时间","itemStatus":26}"""),
                JSONObject("""{"id":"c","itemName":"反向时间","st":"2026-10-11 10:00:00","et":"2026-10-11 09:00:00"}"""),
            ),
        )
        assertEquals(listOf("young:a", "young:c"), events.map { it.id })
        assertEquals("第二课堂 · 报名已结束 · 2 学时", events[0].detail)
        assertEquals("报告厅", events[0].location)
        assertEquals(LocalDateTime.of(2026, 10, 11, 11, 0), events[1].end)
    }
}

class ScheduleTest {
    private val now = LocalDateTime.of(2026, 10, 9, 12, 0)
    private fun ev(kind: EventKind, start: LocalDateTime, minutes: Long, done: Boolean = false, id: String = start.toString()) =
        CampusEvent(id, kind, "t", start, start.plusMinutes(minutes), done = done)

    @Test fun deadlineUrgencyThresholds() {
        fun deadline(dueInMinutes: Long, done: Boolean = false) = ev(EventKind.DEADLINE, now.plusMinutes(dueInMinutes - 30), 30, done)
        assertEquals(Urgency.URGENT, Intensity.of(deadline(-10), now))
        assertEquals(Urgency.URGENT, Intensity.of(deadline(120), now))
        assertEquals(Urgency.WARNING, Intensity.of(deadline(121), now))
        assertEquals(Urgency.WARNING, Intensity.of(deadline(23 * 60 + 59), now))
        assertEquals(Urgency.NORMAL, Intensity.of(deadline(24 * 60), now))
        assertEquals(Urgency.CALM, Intensity.of(deadline(30, done = true), now))
    }

    @Test fun courseAndExamUrgency() {
        assertEquals(Urgency.CALM, Intensity.of(ev(EventKind.COURSE, now.minusHours(3), 95), now))
        assertEquals(Urgency.NORMAL, Intensity.of(ev(EventKind.COURSE, now.plusHours(1), 95), now))
        assertEquals(Urgency.URGENT, Intensity.of(ev(EventKind.EXAM, now.plusDays(2), 120), now))
        assertEquals(Urgency.WARNING, Intensity.of(ev(EventKind.EXAM, now.plusDays(5), 120), now))
    }

    @Test fun dayLoadLevels() {
        val day = now.toLocalDate().atTime(8, 0)
        assertEquals(DayLoad.FREE, Intensity.load(emptyList(), now))
        assertEquals(DayLoad.LIGHT, Intensity.load(listOf(ev(EventKind.COURSE, day, 95)), now))
        assertEquals(DayLoad.BUSY, Intensity.load(listOf(ev(EventKind.COURSE, day, 95), ev(EventKind.COURSE, day.plusHours(6), 95)), now))
        assertEquals(DayLoad.BUSY, Intensity.load(listOf(ev(EventKind.DEADLINE, now.plusDays(3), 30)), now))
        assertEquals(DayLoad.INTENSE, Intensity.load(listOf(ev(EventKind.EXAM, day.plusDays(9), 60)), now))
        assertEquals(DayLoad.INTENSE, Intensity.load(listOf(ev(EventKind.DEADLINE, now.plusMinutes(30), 30)), now))
        assertEquals(DayLoad.LIGHT, Intensity.load(listOf(ev(EventKind.DEADLINE, now.plusMinutes(30), 30, done = true), ev(EventKind.COURSE, day, 60)), now))
    }

    @Test fun multiDaySpansDoNotFillTheDay() {
        val day = now.toLocalDate()
        val fair = ev(EventKind.SECOND_CLASS, day.atTime(12, 0), 4 * 24 * 60L, id = "fair")
        assertTrue(fair.isSpan())
        assertEquals(DayLoad.LIGHT, Intensity.load(listOf(fair), now))
        assertTrue(DayLayout.timeline(listOf(fair), day).isEmpty())
        assertTrue(DayLayout.occursOn(fair, day.plusDays(2)))
    }

    @Test fun busyMinutesCountsOverlapOnce() {
        val day = now.toLocalDate().atTime(8, 0)
        assertEquals(150, Intensity.busyMinutes(listOf(ev(EventKind.COURSE, day, 120), ev(EventKind.COURSE, day.plusMinutes(60), 90))))
        assertEquals(120, Intensity.busyMinutes(listOf(ev(EventKind.COURSE, day, 120), ev(EventKind.COURSE, day.plusMinutes(10), 30))))
    }

    @Test fun simultaneousDeadlineAndCourseShareTheRealClockLabel() {
        val day = now.toLocalDate()
        val start = day.atTime(7, 50)
        val task = ev(EventKind.DEADLINE, start, 0, id = "due")
        val course = ev(EventKind.COURSE, start, 95, id = "class")
        assertEquals(listOf(
            DaySegment.Free(0, 470), DaySegment.Scheduled(470, 565, listOf(task, course)),
            DaySegment.Free(565, 1440),
        ), DayLayout.timeline(listOf(course, task), day))
    }

    @Test fun sparseDayKeepsTheExactEdgesOfAllThreeGaps() {
        val day = now.toLocalDate()
        val early = ev(EventKind.COURSE, day.atTime(9, 45), 145)
        val late = ev(EventKind.COURSE, day.atTime(15, 55), 95)
        assertEquals(listOf(
            DaySegment.Free(0, 585), DaySegment.Scheduled(585, 730, listOf(early)),
            DaySegment.Free(730, 955), DaySegment.Scheduled(955, 1050, listOf(late)),
            DaySegment.Free(1050, 1440),
        ), DayLayout.timeline(listOf(late, early), day))
    }

    @Test fun nestedEventsKeepTheOuterClassBusyUntilItEnds() {
        val day = now.toLocalDate()
        val course = ev(EventKind.COURSE, day.atTime(14, 0), 95)
        val inside = ev(EventKind.DEADLINE, day.atTime(14, 30), 0)
        val next = ev(EventKind.EXAM, day.atTime(15, 35), 60)
        val segments = DayLayout.timeline(listOf(next, inside, course), day)
        assertEquals(listOf(DaySegment.Free(0, 840), DaySegment.Free(995, 1440)),
            segments.filterIsInstance<DaySegment.Free>())
        assertEquals(listOf(870, 935, 995), segments.filterIsInstance<DaySegment.Scheduled>().map { it.endMinute })
    }

    @Test fun concurrentPointsAreStableAndDoNotCreateAPhantomDuration() {
        val day = now.toLocalDate()
        val points = (0..14).map { ev(EventKind.DEADLINE, day.atTime(23, 59), 0, id = "task-$it") }
        val a = DayLayout.timeline(points, day)
        assertEquals(a, DayLayout.timeline(points.reversed(), day))
        val group = a.filterIsInstance<DaySegment.Scheduled>().single()
        assertEquals(1439, group.startMinute)
        assertEquals(group.startMinute, group.endMinute)
        assertEquals(points.toSet(), group.events.toSet())
        assertEquals(DaySegment.Free(1439, 1440), a.last())
    }

    @Test fun timelineClipsAtMidnightAndKeepsAllDayItemsSeparate() {
        val day = now.toLocalDate()
        val endsAtMidnight = ev(EventKind.COURSE, day.minusDays(1).atTime(23, 0), 60)
        val span = ev(EventKind.SECOND_CLASS, day.atStartOfDay(), 1440)
        assertTrue(DayLayout.timeline(listOf(span, endsAtMidnight), day).isEmpty())
        val carriesIn = ev(EventKind.COURSE, day.minusDays(1).atTime(23, 30), 90)
        val point = ev(EventKind.DEADLINE, day.atStartOfDay(), 0)
        val carriesOut = ev(EventKind.SECOND_CLASS, day.atTime(23, 0), 120)
        assertEquals(listOf(
            DaySegment.Scheduled(0, 60, listOf(point, carriesIn)), DaySegment.Free(60, 1380),
            DaySegment.Scheduled(1380, 1440, listOf(carriesOut)),
        ), DayLayout.timeline(listOf(span, carriesIn, point, endsAtMidnight, carriesOut), day))
    }
}

class CampusSyncTest {
    private val today = LocalDate.of(2026, 10, 9)
    private val NOW = LocalDate.of(2026, 10, 9).atTime(12, 0).atZone(CAMPUS_ZONE).toInstant().toEpochMilli()

    private fun sync(server: FakeCampusServer, tgc: String = "TGC-good", previous: CampusSnapshot? = null) =
        CampusSync(CampusEndpoints(server.base, server.base, server.base, server.base)).run(tgc, previous, today, NOW)

    @Test fun fullSyncWithWeekIndexes() { FakeCampusServer().use { server ->
        val snapshot = sync(server)
        assertEquals("2026年秋季学期", snapshot.semester!!.name)
        assertEquals(LocalDate.of(2026, 8, 31), snapshot.semester!!.firstMonday)
        assertEquals(6, snapshot.semester!!.weekOf(today))
        val courses = snapshot.events.filter { it.kind == EventKind.COURSE }
        assertEquals(16 + 8, courses.size)
        // One exam from the timetable, two dated ones from the exam page.
        assertEquals(3, snapshot.events.count { it.kind == EventKind.EXAM })
        assertEquals(2, snapshot.events.count { it.kind == EventKind.SECOND_CLASS })
        val notice = snapshot.events.single { it.kind == EventKind.ANNOUNCEMENT }
        assertEquals("课程安排", notice.title)
        assertEquals("本周照常上课", notice.bbNotice?.notice?.text)
        assertEquals(LocalDate.of(2026, 10, 8).atTime(14, 0), notice.start)
        assertTrue(snapshot.sources.all { it.ok })
        // Only one print-data request when week lists are present, and one EAMS login for both pages.
        assertEquals(1, server.requests.count { it.contains("print-data") })
    } }

    @Test fun perWeekFetchWhenWeekIndexesMissing() { FakeCampusServer(weekIndexesInResponse = false).use { server ->
        val snapshot = sync(server)
        val math = snapshot.events.filter { it.title == "数学分析" }
        assertEquals(16, math.size)
        assertEquals(LocalDate.of(2026, 8, 31), math.first().start.toLocalDate())
        assertTrue(server.requests.count { it.contains("print-data") } in 17..23)
    } }

    @Test fun bbAssignmentsWithStatus() { FakeCampusServer().use { server ->
        val snapshot = sync(server)
        val bb = snapshot.bb.associateBy { it.id }
        assertEquals(setOf("_1_1", "_2_1", "_3_1", "_4_1", "_6_1"), bb.keys)
        assertEquals(LocalDateTime.of(2026, 10, 10, 18, 0), bb.getValue("_1_1").due)
        assertEquals(BbDueSource.BB, bb.getValue("_1_1").dueSource)
        assertEquals("算法基础", bb.getValue("_1_1").course)
        assertEquals(true, bb.getValue("_1_1").submitted)
        assertEquals(false, bb.getValue("_2_1").submitted)
        assertNull(bb.getValue("_3_1").submitted)
        // No due date in BB: the deadline comes from the instructions, in the posting year.
        assertEquals(LocalDateTime.of(2026, 10, 19, 7, 49), bb.getValue("_4_1").due)
        assertEquals(BbDueSource.TEXT, bb.getValue("_4_1").dueSource)
        // No date anywhere but posted this week: kept undated, status still checked.
        assertNull(bb.getValue("_6_1").due)
        assertEquals(BbDueSource.NONE, bb.getValue("_6_1").dueSource)
        assertEquals(false, bb.getValue("_6_1").submitted)
        val source = snapshot.sources.single { it.id == CampusSnapshot.SOURCE_BB }
        assertTrue(source.message, source.ok && source.message.startsWith("5 项作业"))
        assertEquals(4, server.requests.count { it.contains("/launch/attempt/") })
        // Every visible current-term assignment, in the window or not (_5_1 old undated, _8_1 past);
        // not the hidden _7_1 and _92_1, nor _90_1 from last term's course.
        assertEquals(setOf("_1_1", "_2_1", "_3_1", "_4_1", "_5_1", "_6_1", "_8_1"), snapshot.bbKnown)
        assertEquals(snapshot, SnapshotCodec.decode(SnapshotCodec.encode(snapshot)))
    } }

    @Test fun bbPartialReadKnowsNothing() { FakeCampusServer(bbColumnsFail = true).use { server ->
        val snapshot = sync(server)
        // 计算机网络's gradebook failed: its items are missing, so the known set must not be trusted.
        assertEquals(setOf("_1_1", "_4_1", "_6_1"), snapshot.bb.map { it.id }.toSet())
        assertNull(snapshot.bbKnown)
    } }

    @Test fun bbLeavesOutOtherTermsAndOldOrHiddenItems() { FakeCampusServer().use { server ->
        val ids = sync(server).bb.map { it.id }.toSet()
        // _90_1 belongs to last term's course, _92_1 was copied from last year and is still hidden,
        // _5_1 is undated and three weeks old,
        // _7_1 is hidden from students, _8_1 was due before the window.
        assertTrue(ids.none { it in setOf("_90_1", "_92_1", "_5_1", "_7_1", "_8_1") })
        assertFalse(server.requests.any { it.contains("/courses/_200_1/gradebook") })
        assertFalse(server.requests.any { it.contains("/courses/_330_1") })
        // The calendar is only the fallback.
        assertFalse(server.requests.any { it.contains("selectedCalendarEvents") })
    } }

    @Test fun bbFallsBackToCalendarWithoutRestApi() { FakeCampusServer(bbRestFails = true).use { server ->
        // _91_1 comes from a 2025FA course: dropped by its 课堂号 even without the term list.
        val snapshot = sync(server)
        val bb = snapshot.bb.associateBy { it.id }
        assertEquals(setOf("_1_1", "_2_1", "_3_1"), bb.keys)
        assertNull(snapshot.bbKnown)
        assertEquals(true, bb.getValue("_1_1").submitted)
        assertEquals(2, server.requests.count { it.contains("/launch/attempt/") })
    } }

    @Test fun bbThroughOffCampusGate() { FakeCampusServer(bbGate = true).use { server ->
        assertEquals(5, sync(server).bb.size)
        assertTrue(server.requests.any { it.startsWith("GET /nginx_auth/login.php") && it.contains("ticket=ST-") })
    } }

    @Test fun bbCurrentTermsIncludeEdges() {
        val json = JSONObject("""{"results":[
            {"id":"_37_1","availability":{"duration":{"type":"DateRange","start":"2026-02-28T16:00:00.000Z","end":"2026-07-03T15:59:59.000Z"}}},
            {"id":"_39_1","availability":{"duration":{"type":"DateRange","start":"2026-08-29T16:00:00.000Z","end":"2027-01-15T15:59:59.000Z"}}},
            {"id":"_1_1","availability":{"duration":{"type":"Continuous"}}}]}""")
        assertEquals(setOf("_39_1"), BbClient.parseCurrentTerms(json, LocalDate.of(2026, 10, 13)))
        // Two weeks of grace after the spring term, a week before the fall term starts.
        assertEquals(setOf("_37_1"), BbClient.parseCurrentTerms(json, LocalDate.of(2026, 7, 15)))
        assertEquals(setOf("_39_1"), BbClient.parseCurrentTerms(json, LocalDate.of(2026, 8, 25)))
        assertEquals(emptySet<String>(), BbClient.parseCurrentTerms(json, LocalDate.of(2026, 8, 1)))
        assertNull(BbClient.parseCurrentTerms(JSONObject("""{"results":[{"id":"_1_1"}]}"""), LocalDate.of(2026, 10, 13)))
        // The fallback's term codes: fall runs into January, terms overlap in February, July and August.
        assertEquals(setOf("2026FA"), BbClient.currentTermCodes(LocalDate.of(2026, 10, 13)))
        assertEquals(setOf("2026FA"), BbClient.currentTermCodes(LocalDate.of(2027, 1, 10)))
        assertEquals(setOf("2026FA", "2027SP"), BbClient.currentTermCodes(LocalDate.of(2027, 2, 25)))
        assertEquals(setOf("2027SP", "2027SU"), BbClient.currentTermCodes(LocalDate.of(2027, 7, 10)))
    }

    @Test fun bbDeadlineFromInstructions() {
        val posted = LocalDateTime.of(2026, 10, 11, 14, 47)
        assertEquals(
            LocalDateTime.of(2026, 10, 19, 7, 49),
            BbClient.deadlineFromText("HW5", "<p>Ch3</p><p>10 11 27</p><p>本次DDL为10月19号7：49，迟交将扣除一定比例的分数</p>", posted),
        )
        // A date with no clock means the end of that day; a December post due in January is next year.
        assertEquals(
            LocalDateTime.of(2027, 1, 5, 23, 59),
            BbClient.deadlineFromText("期末报告", "<p>1月5日前提交到 BB</p>", LocalDateTime.of(2026, 12, 20, 9, 0)),
        )
        // A date next to a deadline word wins over other dates in the text.
        assertEquals(
            LocalDateTime.of(2026, 10, 22, 23, 59),
            BbClient.deadlineFromText("实验二", "<p>10月15日上课讲解实验要求。</p><p>10月22日前提交实验报告。</p>", posted),
        )
        assertEquals(
            LocalDateTime.of(2026, 10, 21, 23, 59),
            BbClient.deadlineFromText("作业", "<p>第8周周三前提交</p>", posted, firstTeachingMonday = LocalDate.of(2026, 8, 31)),
        )
        assertNull(BbClient.deadlineFromText("HW4", "<p>Ch2</p><p>16, 24</p>", posted))
    }

    @Test fun bbFailureKeepsPreviousAssignments() { FakeCampusServer().use { server ->
        val first = sync(server)
        server.bbFails = true
        val second = sync(server, previous = first)
        assertEquals(first.bb, second.bb)
        assertNull(second.bbKnown)
        assertFalse(second.sources.single { it.id == CampusSnapshot.SOURCE_BB }.ok)
        assertTrue(second.sources.single { it.id == CampusSnapshot.SOURCE_TIMETABLE }.ok)
    } }

    @Test fun bbParsersTolerateOddPages() {
        assertNull(BbClient.parseStatus("<html><title>别的页面</title></html>"))
        assertEquals(false, BbClient.parseStatus("<title>x</title><h1 id=\"pageTitleText\"><span>上载作业: A</span></h1>"))
        assertEquals(emptyList<BbAssignment>(), BbClient.parseCalendar("[{\"title\":\"no id or time\"}]"))
        assertThrows(CampusException::class.java) { BbClient.parseCalendar("<html>") }
    }

    @Test fun youngPagesThroughRecords() { FakeCampusServer().use { server ->
        val http = CampusHttp()
        val young = YoungClient(http, CasClient(http, "TGC-good", server.base), server.base)
        young.login()
        assertEquals(listOf("sc-1", "sc-2", "sc-3"), young.participated(pageSize = 2).map { it.getString("id") })
        assertEquals(2, server.requests.count { it.contains("scParticipateItem") })
        assertEquals(listOf("sc-1"), young.participated(max = 1, pageSize = 2).map { it.getString("id") })
    } }

    @Test fun expiredTgcStopsSync() { FakeCampusServer().use { server ->
        assertThrows(NeedLoginException::class.java) { sync(server, tgc = "TGC-old") }
    } }

    @Test fun failingSourceKeepsPreviousEvents() { FakeCampusServer().use { server ->
        val first = sync(server)
        server.youngFails = true
        val second = sync(server, previous = first)
        assertEquals(first.events.count { it.kind == EventKind.SECOND_CLASS }, second.events.count { it.kind == EventKind.SECOND_CLASS })
        val young = second.sources.single { it.id == CampusSnapshot.SOURCE_SECOND_CLASS }
        assertFalse(young.ok)
        assertTrue(young.message, young.message.contains("502"))
    } }

    @Test fun vacationReusesKnownFirstMonday() { FakeCampusServer().use { server ->
        val first = sync(server)
        server.currentWeek = 0
        val second = sync(server, previous = first)
        assertEquals(LocalDate.of(2026, 8, 31), second.semester!!.firstMonday)
        assertFalse(second.sources.single { it.id == CampusSnapshot.SOURCE_TEACH_WEEK }.ok)
        assertTrue(second.sources.single { it.id == CampusSnapshot.SOURCE_TIMETABLE }.ok)
    } }

    @Test fun snapshotRoundTrip() { FakeCampusServer().use { server ->
        val snapshot = sync(server)
        val decoded = SnapshotCodec.decode(SnapshotCodec.encode(snapshot))
        assertNotNull(decoded)
        assertEquals(snapshot, decoded)
        assertNull(SnapshotCodec.decode("{\"version\":99}"))
        assertNull(SnapshotCodec.decode("not json"))
    } }
}
