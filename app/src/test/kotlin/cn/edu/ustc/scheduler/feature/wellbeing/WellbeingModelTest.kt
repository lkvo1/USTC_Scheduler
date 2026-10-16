package cn.edu.ustc.scheduler.feature.wellbeing

import cn.edu.ustc.scheduler.campus.CAMPUS_ZONE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class WellbeingModelTest {
    private val day = LocalDate.of(2026, 10, 16)
    private fun millis(t: LocalDateTime) = t.atZone(CAMPUS_ZONE).toInstant().toEpochMilli()
    private val dayMillis = 24L * 60 * 60 * 1000

    private fun entry(at: LocalDateTime, quadrant: Quadrant?, note: String? = null) = MoodEntry(
        at = millis(at),
        energy = quadrant?.energy ?: 0,
        pleasantness = quadrant?.pleasantness ?: 0,
        note = note,
    )

    @Test fun quadrantsRoundTripThroughTheStoredNumbers() {
        Quadrant.entries.forEach { assertEquals(it, Quadrant.of(it.energy, it.pleasantness)) }
        assertNull(Quadrant.of(0, 0))
        assertEquals(Quadrant.HIGH_UNPLEASANT, Quadrant.of(2, -2))
        assertTrue(Quadrant.LOW_UNPLEASANT.unpleasant)
        assertFalse(Quadrant.LOW_PLEASANT.unpleasant)
    }

    @Test fun recordedDaysCountsDaysAndNeverResetsAfterAGap() {
        val entries = listOf(
            entry(day.atTime(9, 0), Quadrant.HIGH_PLEASANT),
            entry(day.atTime(21, 0), Quadrant.LOW_PLEASANT),
            // A week off, then one more: still three days, nothing reset.
            entry(day.minusDays(8).atTime(21, 0), Quadrant.LOW_UNPLEASANT),
            entry(day.minusDays(9).atTime(21, 0), null, note = "做完了实验报告"),
        )
        assertEquals(3, MoodModel.recordedDays(entries))
        assertTrue(MoodModel.hasEntryOn(entries, day))
        assertFalse(MoodModel.hasEntryOn(entries, day.minusDays(1)))
    }

    @Test fun fiveLowCheckInsInARowSuggestHelpOnceEveryTwoWeeks() {
        val now = millis(day.atTime(21, 30))
        val low = (0 until 5).map { entry(day.minusDays(it.toLong()).atTime(21, 0), Quadrant.LOW_UNPLEASANT) }
        assertTrue(MoodModel.suggestHelp(low, lastSuggestedAt = 0, now = now))
        assertFalse(MoodModel.suggestHelp(low, lastSuggestedAt = now - 3 * dayMillis, now = now))
        assertTrue(MoodModel.suggestHelp(low, lastSuggestedAt = now - 15 * dayMillis, now = now))
        // Four are not enough.
        assertFalse(MoodModel.suggestHelp(low.take(4), lastSuggestedAt = 0, now = now))
        // A better day in between breaks the run.
        val mixed = low.take(2) + entry(day.minusDays(2).atTime(12, 0), Quadrant.LOW_PLEASANT) + low.drop(2)
        assertFalse(MoodModel.suggestHelp(mixed, lastSuggestedAt = 0, now = now))
        // Answers without a quadrant do not count either way.
        val withNotes = low + entry(day.atTime(22, 0), null, note = "明天先写报告")
        assertTrue(MoodModel.suggestHelp(withNotes, lastSuggestedAt = 0, now = now))
    }

    @Test fun notesAreTrimmedCappedAndBlankBecomesNull() {
        assertNull(MoodModel.cleanNote("   "))
        assertNull(MoodModel.cleanNote(null))
        assertEquals("还行", MoodModel.cleanNote("  还行 \n"))
        assertEquals(MoodModel.NOTE_LIMIT, MoodModel.cleanNote("字".repeat(300))!!.length)
    }

    @Test fun eveningQuestionsRotateByDay() {
        val asked = (0L until 3L).map { EveningQuestions.forDay(day.plusDays(it)) }.toSet()
        assertEquals(EveningQuestions.all.toSet(), asked)
        assertEquals(EveningQuestions.forDay(day), EveningQuestions.forDay(day.plusDays(3)))
        // Days before 1970 must not crash on a negative index.
        EveningQuestions.forDay(LocalDate.of(1969, 12, 30))
    }

    @Test fun distressPhrasesMatchAcrossSpacingAndWidth() {
        assertTrue(DistressSignals.matches("最近真的不想活了"))
        assertTrue(DistressSignals.matches("想 死"))
        assertTrue(DistressSignals.matches("有点想伤害自己"))
        assertTrue(DistressSignals.matches("I thought about Suicide"))
        assertTrue(DistressSignals.matches("ｓｕｉｃｉｄｅ"))
        // Deliberate over-matching: a joke still shows the help card, which costs little.
        assertTrue(DistressSignals.matches("这题难得我想死"))
        assertFalse(DistressSignals.matches("作业好多，有点累"))
        assertFalse(DistressSignals.matches("今天的实验死活做不出来"))
        assertFalse(DistressSignals.matches(""))
        assertFalse(DistressSignals.matches(null))
    }

    @Test fun breathingPatternsLastAboutAMinute() {
        assertEquals(8, BreathingPattern.BALANCED.cycles())
        assertEquals(3, BreathingPattern.FOUR_SEVEN_EIGHT.cycles())
        BreathingPattern.entries.forEach {
            val total = it.cycles() * it.cycleSeconds
            assertTrue("${it.label} lasts $total s", total in 50..70)
        }
        assertEquals(5, Grounding.steps.size)
    }

    @Test fun overdueWordingSaysWhenItWasDue() {
        val now = day.atTime(10, 0)
        assertEquals("昨天 23:59 截止", Overdue.label(day.minusDays(1).atTime(23, 59), day))
        assertEquals("今天 08:00 截止", Overdue.label(day.atTime(8, 0), day))
        assertEquals("10月11日 12:00 截止", Overdue.label(LocalDateTime.of(2026, 10, 11, 12, 0), day))
        assertEquals("3 项过了截止", Overdue.count(3))
        assertTrue(Overdue.isOverdue(millis(now) - 1, completed = false, now = millis(now)))
        assertFalse(Overdue.isOverdue(millis(now) - 1, completed = true, now = millis(now)))
        assertFalse(Overdue.isOverdue(0, completed = false, now = millis(now)))
    }

    @Test fun rescheduleChoicesOfferTonightOnlyWhileThereIsTime() {
        val due = day.minusDays(1).atTime(23, 59)
        val morning = Overdue.choices(due, day.atTime(10, 0))
        assertEquals(listOf("今晚 22:00", "明天 23:59"), morning.map { it.label })
        assertEquals(millis(day.atTime(22, 0)), morning[0].dueAt)
        assertEquals(millis(day.plusDays(1).atTime(23, 59)), morning[1].dueAt)
        val late = Overdue.choices(due, day.atTime(21, 40))
        assertEquals(listOf("明天 23:59"), late.map { it.label })
    }

    @Test fun eveningNotificationLinesFollowTheSwitches() {
        assertEquals("", WellbeingNotices.eveningLines(checkIn = false, checkedInToday = false, question = false, today = day))
        val both = WellbeingNotices.eveningLines(checkIn = true, checkedInToday = false, question = true, today = day)
        assertTrue(both.startsWith("\n\n"))
        assertTrue(both.contains(WellbeingCopy.EVENING_CHECK_IN))
        assertTrue(both.contains(EveningQuestions.forDay(day)))
        // Already checked in today: only the question is left.
        val asked = WellbeingNotices.eveningLines(checkIn = true, checkedInToday = true, question = true, today = day)
        assertFalse(asked.contains(WellbeingCopy.EVENING_CHECK_IN))
    }

    @Test fun copyFollowsTheWritingRules() {
        WellbeingCopy.all.forEach { line ->
            assertFalse("exclamation mark in: $line", line.contains('!') || line.contains('！'))
            assertFalse("应该 in: $line", line.contains("应该"))
            assertFalse("verdict in: $line", line.contains("太焦虑") || line.contains("加油"))
        }
        assertTrue(WellbeingCopy.all.size > 40)
    }

    @Test fun helpContactsAreComplete() {
        val all = HelpResources.campus + HelpResources.national + HelpResources.emergency
        assertTrue(all.any { it.value == "12356" })
        assertTrue(all.any { it.value == "0551-63606003" })
        all.filter { it.kind == ContactKind.PHONE }.forEach { assertTrue(it.value, it.value.replace("-", "").all(Char::isDigit)) }
        all.filter { it.kind == ContactKind.WEB }.forEach { assertTrue(it.target.startsWith("http")) }
    }
}
