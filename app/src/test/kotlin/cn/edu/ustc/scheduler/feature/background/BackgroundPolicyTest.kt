package cn.edu.ustc.scheduler.feature.background

import cn.edu.ustc.scheduler.campus.CampusSnapshot
import cn.edu.ustc.scheduler.feature.campus.CampusState
import cn.edu.ustc.scheduler.feature.mail.MailState
import org.junit.Assert.*
import org.junit.Test

class BackgroundPolicyTest {
    private val spec = BackgroundPolicy.SPEC

    @Test fun keepsAMatchingPendingJobSoAppStartsDoNotPushTheRunBack() {
        assertTrue(BackgroundPolicy.needsSchedule(null))
        assertFalse(BackgroundPolicy.needsSchedule(spec.copy()))
        assertTrue(BackgroundPolicy.needsSchedule(spec.copy(intervalMillis = spec.intervalMillis * 2)))
        assertTrue(BackgroundPolicy.needsSchedule(spec.copy(flexMillis = spec.flexMillis / 2)))
        assertTrue(BackgroundPolicy.needsSchedule(spec.copy(needsNetwork = false)))
        assertTrue(BackgroundPolicy.needsSchedule(spec.copy(persisted = false)))
    }

    @Test fun timingStaysInsideJobSchedulerLimitsAndSyncsCampusLessOftenThanItRuns() {
        // JobScheduler's minimum period is 15 minutes and its minimum flex 5 minutes.
        assertTrue(spec.intervalMillis >= 15 * 60_000L)
        assertTrue(spec.flexMillis in 5 * 60_000L..spec.intervalMillis)
        assertTrue(spec.needsNetwork && spec.persisted)
        assertTrue(BackgroundPolicy.RUN_TIMEOUT_MILLIS < 10 * 60_000L)
        // Fresher than the pages' 12 hours, but not on every run.
        assertTrue(BackgroundPolicy.CAMPUS_MAX_AGE_MILLIS > spec.intervalMillis)
        assertTrue(BackgroundPolicy.CAMPUS_MAX_AGE_MILLIS < 12 * 60 * 60_000L)
    }

    @Test fun campusOutcomes() {
        val signedOut = CampusState()
        val signedIn = CampusState(loggedIn = true, snapshot = snapshot(1_000))
        assertEquals(SyncOutcome.NOT_SET_UP, BackgroundPolicy.campusOutcome(false, signedOut, signedOut, true))
        assertEquals(SyncOutcome.FRESH, BackgroundPolicy.campusOutcome(false, signedIn, signedIn, true))
        assertEquals(SyncOutcome.UNFINISHED, BackgroundPolicy.campusOutcome(true, signedIn, signedIn.copy(syncing = true), false))
        assertEquals(SyncOutcome.SYNCED, BackgroundPolicy.campusOutcome(true, signedIn, signedIn.copy(snapshot = snapshot(2_000)), true))
        // An expired credential found by an earlier sync stays flagged; a newer result still counts.
        val flagged = signedIn.copy(needLogin = true)
        assertEquals(SyncOutcome.SYNCED, BackgroundPolicy.campusOutcome(true, flagged, flagged.copy(snapshot = snapshot(2_000)), true))
        assertEquals(SyncOutcome.NEED_LOGIN, BackgroundPolicy.campusOutcome(true, signedIn, flagged, true))
        assertEquals(SyncOutcome.NEED_LOGIN, BackgroundPolicy.campusOutcome(true, signedIn, signedOut, true))
        assertEquals(SyncOutcome.FAILED, BackgroundPolicy.campusOutcome(true, signedIn, signedIn.copy(error = "超时"), true))
        // First sync of a new login: no earlier snapshot at all.
        val first = CampusState(loggedIn = true)
        assertEquals(SyncOutcome.SYNCED, BackgroundPolicy.campusOutcome(true, first, first.copy(snapshot = snapshot(5)), true))
    }

    @Test fun mailOutcomesNeverTreatARefusedPasswordAsSomethingToRetry() {
        val none = MailState()
        val ready = MailState(address = "a@mail.ustc.edu.cn", configured = true, syncedAt = 1_000)
        val refused = ready.copy(authFailed = true, error = "密码被拒")
        assertEquals(SyncOutcome.NOT_SET_UP, BackgroundPolicy.mailOutcome(false, none, none, true))
        assertEquals(SyncOutcome.BLOCKED, BackgroundPolicy.mailOutcome(false, refused, refused, true))
        assertEquals(SyncOutcome.FRESH, BackgroundPolicy.mailOutcome(false, ready, ready, true))
        assertEquals(SyncOutcome.UNFINISHED, BackgroundPolicy.mailOutcome(true, ready, ready.copy(syncing = true), false))
        assertEquals(SyncOutcome.SYNCED, BackgroundPolicy.mailOutcome(true, ready, ready.copy(syncedAt = 2_000), true))
        assertEquals(SyncOutcome.BLOCKED, BackgroundPolicy.mailOutcome(true, ready, refused, true))
        assertEquals(SyncOutcome.FAILED, BackgroundPolicy.mailOutcome(true, ready, ready.copy(error = "读取邮箱失败"), true))
    }

    @Test fun listenerOutcomes() {
        assertEquals(ListenerOutcome.NOT_GRANTED, BackgroundPolicy.listenerOutcome(false, false, false))
        assertEquals(ListenerOutcome.CONNECTED, BackgroundPolicy.listenerOutcome(true, true, true))
        assertEquals(ListenerOutcome.RECONNECTED, BackgroundPolicy.listenerOutcome(true, false, true))
        assertEquals(ListenerOutcome.NOT_CONNECTED, BackgroundPolicy.listenerOutcome(true, false, false))
    }

    private fun snapshot(syncedAt: Long) = CampusSnapshot(syncedAt, null, emptyList(), emptyList())
}
