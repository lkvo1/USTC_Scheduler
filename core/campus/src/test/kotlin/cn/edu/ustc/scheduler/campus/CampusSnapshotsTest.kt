package cn.edu.ustc.scheduler.campus

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime

class CampusSnapshotsTest {
    private val time = LocalDateTime.of(2026, 10, 12, 18, 0)
    private val event = CampusEvent("course:new", EventKind.COURSE, "合成课程", time, time.plusHours(1))
    private val tam = TamSnapshot(workItems = listOf(TamWorkItem("tam:weekly:1", "合成周报")))
    private val tamStatus = SourceStatus(CampusSnapshot.SOURCE_TAM, true, "成功", 1)
    private val campus = CampusSnapshot(100L, null, listOf(event), listOf(SourceStatus(CampusSnapshot.SOURCE_TIMETABLE, true, "成功", 1)))

    @Test fun tamFinishingFirstDoesNotMakeMissingTimetableFresh() {
        val first = CampusSnapshots.mergeTam(null, tam, tamStatus, 200L)
        assertEquals(0L, first.syncedAt)
        assertEquals(200L, first.tamSyncedAt)
        val final = CampusSnapshots.mergeCampus(first, campus)
        assertEquals(campus.events, final.events)
        assertEquals(100L, final.syncedAt)
        assertEquals(tam, final.tam)
        assertEquals(200L, final.tamSyncedAt)
        assertEquals(tamStatus, final.sources.single { it.id == CampusSnapshot.SOURCE_TAM })
    }

    @Test fun campusFinishingFirstIsPreservedByLaterTam() {
        val final = CampusSnapshots.mergeTam(campus, tam, tamStatus, 200L)
        assertEquals(campus.events, final.events)
        assertEquals(campus.sources.single(), final.sources.first())
        assertEquals(100L, final.syncedAt)
        assertEquals(tam, final.tam)
    }

    @Test fun delayedCampusResultCannotRestoreOldTamOrItsFailure() {
        val current = CampusSnapshots.mergeTam(campus, tam, tamStatus, 200L)
        val stale = campus.copy(tam = TamSnapshot(), tamSyncedAt = 10L,
            sources = campus.sources + tamStatus.copy(ok = false, message = "旧失败"))
        assertEquals(current, CampusSnapshots.mergeCampus(current, stale))
    }

    @Test fun tamFailureKeepsContentAndBothFreshnessClocks() {
        val current = CampusSnapshots.mergeTam(campus, tam, tamStatus, 200L)
        val failedStatus = tamStatus.copy(ok = false, message = "读取失败")
        val failed = CampusSnapshots.mergeTam(current, null, failedStatus, 300L)
        assertEquals(current.copy(sources = campus.sources + failedStatus), failed)
        assertEquals(failed, CampusSnapshots.mergeCampus(failed, campus))
    }

    @Test fun cacheRoundTripPreservesIndependentClocksAndOldCacheDefaultsToZero() {
        val current = CampusSnapshots.mergeTam(campus, tam, tamStatus, 200L)
        assertEquals(current, SnapshotCodec.decode(SnapshotCodec.encode(current)))
        val oldCache = """{"version":1,"syncedAt":100,"events":[],"sources":[],"bb":[]}"""
        assertEquals(0L, SnapshotCodec.decode(oldCache)!!.tamSyncedAt)
    }
}
