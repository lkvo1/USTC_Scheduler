package cn.edu.ustc.scheduler.campus

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class TamIntegrationTest {
    private val tam = TamSnapshot(
        courses = listOf(TamCourse("tam:course:1", "合成课程", "TEST", "TEST.01", "合成教师", "周一上午", "批改作业")),
        workItems = listOf(
            TamWorkItem("tam:weekly:1", "助教周汇报", "合成课程", "汇报日：2026-10-12"),
            TamWorkItem("tam:notice:2", "提交工作总结", due = LocalDateTime.of(2026, 10, 16, 18, 0)),
            TamWorkItem("tam:monthly:3", "助教月汇报", done = true),
        ),
    )

    @Test fun cacheRoundTripKeepsUndatedAndCompletedWork() {
        val original = CampusSnapshot(1L, null, emptyList(), emptyList(), tam = tam)
        assertEquals(original, SnapshotCodec.decode(SnapshotCodec.encode(original)))
        assertFalse(SnapshotCodec.encode(original).contains("idToken"))
    }

    @Test fun previousCacheWithoutTamStillDecodes() {
        val old = """{"version":1,"syncedAt":1,"events":[],"sources":[],"bb":[]}"""
        assertNotNull(SnapshotCodec.decode(old))
        assertNull(SnapshotCodec.decode(old)?.tam)
    }

    @Test fun failedTamRetainsSavedWorkAndDoesNotBlockOtherSources() = FakeCampusServer().use { server ->
        val previous = CampusSnapshot(1L, null, emptyList(), emptyList(), tam = tam)
        val result = CampusSync(CampusEndpoints(server.base, server.base, server.base, server.base, server.base))
            .run("TGC-good", previous, LocalDate.of(2026, 10, 12), 2L, includeTam = true)
        assertEquals(tam, result.tam)
        assertTrue(result.events.isNotEmpty())
        assertTrue(result.sources.filter { it.id != CampusSnapshot.SOURCE_TAM }.all { it.ok })
        val failure = result.sources.single { it.id == CampusSnapshot.SOURCE_TAM }
        assertFalse(failure.ok)
        assertFalse(failure.message.contains("ticket"))
        assertFalse(failure.message.contains("ST-"))
    }

    @Test fun disabledTamMakesNoTamRequestsAndKeepsCachedCourses() = FakeCampusServer().use { server ->
        val previous = CampusSnapshot(1L, null, emptyList(), emptyList(), tam = tam)
        val result = CampusSync(CampusEndpoints(server.base, server.base, server.base, server.base, server.base))
            .run("TGC-good", previous, LocalDate.of(2026, 10, 12), 2L)
        assertEquals(tam, result.tam)
        assertFalse(result.sources.any { it.id == CampusSnapshot.SOURCE_TAM })
        assertFalse(server.requests.any { it.contains("ustcta") })
    }
}
