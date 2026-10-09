package cn.edu.ustc.scheduler.feature.groups

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupAllowlistPolicyTest {
    private val course = GroupKey("com.tencent.mobileqq", "数据结构2026秋")
    private val chat = GroupKey("com.tencent.mobileqq", "社团闲聊")

    @Test fun allModeAcceptsEverythingIncludingUntitled() {
        assertTrue(GroupAllowlistPolicy.accepts(CollectMode.ALL, emptySet(), chat))
        assertTrue(GroupAllowlistPolicy.accepts(CollectMode.ALL, emptySet(), GroupKey("com.tencent.mm", "")))
    }

    @Test fun selectedModeAcceptsOnlyTickedChats() {
        val allowed = setOf(course)
        assertTrue(GroupAllowlistPolicy.accepts(CollectMode.SELECTED, allowed, course))
        assertFalse(GroupAllowlistPolicy.accepts(CollectMode.SELECTED, allowed, chat))
    }

    @Test fun selectedModeRejectsUntitledNotifications() {
        val untitled = GroupKey("com.tencent.mm", " ")
        assertFalse(GroupAllowlistPolicy.accepts(CollectMode.SELECTED, setOf(untitled), untitled))
    }

    @Test fun sameTitleInAnotherAppIsADifferentChat() {
        val wechatTwin = GroupKey("com.tencent.mm", course.title)
        assertFalse(GroupAllowlistPolicy.accepts(CollectMode.SELECTED, setOf(course), wechatTwin))
    }

    @Test fun touchMovesChatToFrontWithoutDuplicates() {
        val recent = listOf(SeenGroup(chat, 200), SeenGroup(course, 100))
        val updated = GroupAllowlistPolicy.touch(recent, course, 300)
        assertEquals(listOf(course, chat), updated.map { it.key })
        assertEquals(300L, updated.first().lastSeenAt)
    }

    @Test fun touchKeepsAtMostMaxRecent() {
        var recent = emptyList<SeenGroup>()
        for (i in 0 until GroupAllowlistPolicy.MAX_RECENT + 20) {
            recent = GroupAllowlistPolicy.touch(recent, GroupKey("com.tencent.mobileqq", "群$i"), i.toLong())
        }
        assertEquals(GroupAllowlistPolicy.MAX_RECENT, recent.size)
        assertEquals("群${GroupAllowlistPolicy.MAX_RECENT + 19}", recent.first().key.title)
    }

    @Test fun keyRoundTripsThroughEncoding() {
        assertEquals(course, GroupKey.decode(course.encode()))
        assertNull(GroupKey.decode("no-separator"))
    }

    @Test fun summaryDescribesMode() {
        assertEquals("全部群", GroupAllowlistPolicy.summary(CollectMode.ALL, 5))
        assertEquals("已选 2 个", GroupAllowlistPolicy.summary(CollectMode.SELECTED, 2))
    }
}
