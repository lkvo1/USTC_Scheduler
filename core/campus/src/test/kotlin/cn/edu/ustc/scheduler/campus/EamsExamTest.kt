package cn.edu.ustc.scheduler.campus

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class EamsExamTest {
    private val today = LocalDate.of(2026, 10, 9)
    private val now = today.atTime(12, 0).atZone(CAMPUS_ZONE).toInstant().toEpochMilli()

    private fun sync(server: FakeCampusServer, previous: CampusSnapshot? = null) =
        CampusSync(CampusEndpoints(server.base, server.base, server.base, server.base)).run("TGC-good", previous, today, now)

    @Test fun pageRowsBecomeExams() {
        val exams = ExamParser.parse(FakeCampusServer.EXAM_PAGE)!!
        assertEquals(3, exams.size)
        val math = exams[1]
        assertEquals("MATH1001.02", math.lessonCode)
        assertEquals("数学分析（期中考试）", math.title)
        assertEquals(LocalDateTime.of(2026, 10, 20, 14, 30), math.start)
        assertEquals(LocalDateTime.of(2026, 10, 20, 16, 30), math.end)
        assertEquals("5104 · 第五教学楼 · 东区", math.location)
        assertEquals("请携带学生证&计算器", math.note)
        assertEquals("exam:MATH1001.02:数学分析:期中考试", math.key)
        val event = math.event()!!
        assertEquals(EventKind.EXAM, event.kind)
        assertEquals(math.key, event.id)
        assertEquals("期中考试 · 请携带学生证&计算器", event.detail)
        // Not yet arranged: kept as an exam, but there is nothing to put on the calendar.
        assertEquals("时间未安排", exams[2].timeText)
        assertNull(exams[2].start)
        assertNull(exams[2].event())
    }

    @Test fun missingTableIsNotAnEmptyList() {
        assertNull(ExamParser.parse("<html><form id=\"login\"></form></html>"))
        assertEquals(emptyList<Exam>(), ExamParser.parse("""<table id="exams"><tbody></tbody></table>"""))
        // An empty-state row spanning the table is not an exam.
        assertEquals(emptyList<Exam>(), ExamParser.parse("""<table id='exams'><tbody><tr><td colspan="8">暂无数据</td></tr></tbody></table>"""))
        // Header cells written as <td> inside <thead> without a <tbody>.
        val headed = """<table id="exams"><thead><tr><td>课堂号</td><td>考试类型</td><td>课程名</td><td>考试时间</td></tr></thead>
            <tr><td>X1</td><td>期末考试</td><td>线性代数</td><td>2027-01-08 09:00~11:00</td></tr></table>"""
        assertEquals(listOf("线性代数"), ExamParser.parse(headed)!!.map { it.course })
    }

    @Test fun timeFormats() {
        val day = LocalDate.of(2027, 1, 8)
        assertEquals(day.atTime(8, 30) to day.atTime(10, 30), ExamParser.times("2027-01-08 08:30~10:30"))
        assertEquals(day.atTime(8, 30) to day.atTime(10, 30), ExamParser.times("2027年1月8日 8:30-10:30"))
        assertEquals(day.atTime(8, 30) to day.atTime(10, 30), ExamParser.times("2027/01/08 08：30 至 10：30"))
        // One time only: no guessed duration.
        assertEquals(day.atTime(9, 0) to day.atTime(9, 0), ExamParser.times("2027-01-08 09:00"))
        // An end before the start is ignored rather than wrapped past midnight.
        assertEquals(day.atTime(9, 0) to day.atTime(9, 0), ExamParser.times("2027-01-08 09:00~08:00"))
        assertNull(ExamParser.times("2027-01-08"))
        assertNull(ExamParser.times("2027-13-40 08:00~09:00"))
        assertNull(ExamParser.times("时间未安排"))
        assertNull(ExamParser.times(""))
    }

    @Test fun syncAddsExamsAndStatus() { FakeCampusServer().use { server ->
        val snapshot = sync(server)
        val exams = snapshot.events.filter { it.id.startsWith(Exam.KEY_PREFIX) }
        assertEquals(listOf("数学分析（期中考试）", "算法基础（期末考试）"), exams.map { it.title })
        val status = snapshot.sources.single { it.id == CampusSnapshot.SOURCE_EXAM }
        assertTrue(status.ok)
        assertEquals("2 场考试，1 场时间未定", status.message)
        assertEquals(2, status.count)
        // The exam page reuses the session the timetable signed in with.
        assertEquals(1, server.requests.count { it.startsWith("GET /ucas-sso/login") })
    } }

    @Test fun examFailureKeepsPreviousExams() { FakeCampusServer().use { server ->
        val first = sync(server)
        server.examFails = true
        val second = sync(server, previous = first)
        val status = second.sources.single { it.id == CampusSnapshot.SOURCE_EXAM }
        assertFalse(status.ok)
        assertTrue(status.message, status.message.contains("503"))
        assertEquals(first.events.filter { it.kind == EventKind.EXAM }, second.events.filter { it.kind == EventKind.EXAM })
        assertTrue(second.sources.single { it.id == CampusSnapshot.SOURCE_TIMETABLE }.ok)
    } }

    @Test fun timetableFailureDoesNotDuplicateExams() { FakeCampusServer().use { server ->
        val first = sync(server)
        server.timetableFails = true
        val second = sync(server, previous = first)
        assertFalse(second.sources.single { it.id == CampusSnapshot.SOURCE_TIMETABLE }.ok)
        assertTrue(second.sources.single { it.id == CampusSnapshot.SOURCE_EXAM }.ok)
        // Courses and the timetable's own exam come from the cache, page exams from the fresh read; none twice.
        assertEquals(first.events.filter { it.kind != EventKind.SECOND_CLASS }.map { it.id }.sorted(),
            second.events.filter { it.kind != EventKind.SECOND_CLASS }.map { it.id }.sorted())
    } }

    @Test fun examsSurviveTheCache() { FakeCampusServer().use { server ->
        val snapshot = sync(server)
        assertEquals(snapshot, SnapshotCodec.decode(SnapshotCodec.encode(snapshot)))
    } }
}
