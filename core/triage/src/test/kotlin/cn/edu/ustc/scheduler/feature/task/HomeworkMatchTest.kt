package cn.edu.ustc.scheduler.feature.task

import cn.edu.ustc.scheduler.Task
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class HomeworkMatchTest {
    private val received = Instant.parse("2026-11-29T07:00:00Z").toEpochMilli()
    private val due = Instant.parse("2026-11-29T11:30:00Z").toEpochMilli()
    private fun notice(title: String = "记得提交作业", group: String = "线性代数课程群") = Task().also {
        it.title = title
        it.originalText = title
        it.source = "QQ · $group"
        it.createdAt = received
    }
    private fun bb(title: String = "线性代数作业", deadline: Long = due, course: String = "线性代数") = Task().also {
        it.title = title
        it.source = "BB · $course"
        it.createdAt = received
        it.dueAt = deadline
        it.importKey = "bb:" + it.id
    }

    @Test fun uniqueCourseAssignmentKeepsAnUndatedNotice() {
        val matches = HomeworkMatch.review(notice("提交作业，纸质版交到办公室"), listOf(bb()), null, emptySet())
        assertTrue(matches!!.automatic)
    }

    @Test fun twoAssignmentsRequireAChoiceEvenIfOneIsCloser() {
        val options = listOf(bb("作业 5"), bb("作业 6", due + 86400000))
        val match = HomeworkMatch.review(notice(), options, null, emptySet())!!
        assertFalse(match.automatic)
        assertEquals(options, match.candidates)
        assertNull(HomeworkMatch.review(notice(), options, null, options.map { it.importKey }.toSet()))
        val clock = HomeworkMatch.review(notice().also { it.dueAt = due }, options, null, emptySet())!!
        assertTrue(clock.automatic)
        assertEquals(listOf(options.first()), clock.candidates)
    }

    @Test fun matchingOrdinalAndChapterDisambiguateWithoutConflatingOtherNumbers() {
        val target = bb("作业5")
        val other = bb("作业15")
        assertEquals(listOf(target), HomeworkMatch.review(notice("交第五次习题"), listOf(target, other), null, emptySet())!!.candidates)
        assertNull(HomeworkMatch.review(notice("交第六章作业"), listOf(bb("第五章作业")), null, emptySet()))
        val raw = notice().also { it.originalText = "记得提交第六次作业" }
        assertNull(HomeworkMatch.review(raw, listOf(target), null, emptySet()))
    }

    @Test fun abbreviatedGroupNeedsBindingAndUnrelatedChatDoesNotMatch() {
        assertFalse(HomeworkMatch.review(notice(group = "线代群"), listOf(bb()), null, emptySet())!!.automatic)
        assertTrue(HomeworkMatch.review(notice(group = "线代群"), listOf(bb()), "线性代数", emptySet())!!.automatic)
        assertNull(HomeworkMatch.review(notice(group = "班级大群"), listOf(bb()), null, emptySet()))
        assertNull(HomeworkMatch.review(notice(), listOf(bb(course = "大学物理")), null, emptySet()))
        val forwarded = notice().also { it.originalText = "记得提交大学物理作业" }
        val crossCourse = HomeworkMatch.review(forwarded, listOf(bb(), bb(course = "大学物理")), null, emptySet())!!
        assertFalse(crossCourse.automatic)
        assertEquals("BB · 大学物理", crossCourse.candidates.single().source)
    }

    @Test fun inferredEndOfDayIsCompatibleButExplicitConflictIsReviewed() {
        val chat = notice().also { it.dueAt = Instant.parse("2026-11-29T15:59:00Z").toEpochMilli() }
        assertFalse(HomeworkMatch.review(chat, listOf(bb()), null, emptySet())!!.automatic)
        chat.notes = "AI 只给出日期，暂按 23:59"
        assertTrue(HomeworkMatch.review(chat, listOf(bb()), null, emptySet())!!.automatic)
        chat.dueAt += 86400000
        assertTrue(HomeworkMatch.conflicts(chat, bb()))
    }

    @Test fun extensionsCompletedAndOldItemsDoNotAbsorbGenericNotices() {
        val move = notice("第五次作业延期到明晚")
        assertFalse(HomeworkMatch.review(move, listOf(bb("作业5")), null, emptySet())!!.automatic)
        assertFalse(HomeworkMatch.review(notice(), listOf(bb().also { it.completed = true }), null, emptySet())!!.automatic)
        assertNull(HomeworkMatch.review(notice(), listOf(bb(deadline = due - 8 * 86400000L)), null, emptySet()))
        assertNull(HomeworkMatch.review(notice("作业答疑报名"), listOf(bb()), null, emptySet()))
    }
}
