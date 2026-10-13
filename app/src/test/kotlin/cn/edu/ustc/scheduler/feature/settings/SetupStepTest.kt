package cn.edu.ustc.scheduler.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupStepTest {
    private val ready = SystemStatus(
        notificationAccess = true, listenerConnected = true, calendar = true, notifications = true,
        exactAlarms = false, accessibilityEnabled = false, accessibilityConnected = false,
    )

    @Test fun nothingMissingWhenTheEssentialsAreOn() {
        // Exact alarms and accessibility are optional and never block the setup card.
        assertTrue(ready.missingSetup().isEmpty())
    }

    @Test fun freshInstallListsAllThreeInOrder() {
        val fresh = ready.copy(notificationAccess = false, listenerConnected = false, calendar = false, notifications = false)
        assertEquals(listOf(SetupStep.NOTIFICATION_ACCESS, SetupStep.CALENDAR, SetupStep.NOTIFICATIONS), fresh.missingSetup())
    }

    @Test fun grantedButDisconnectedListenerAsksToReconnect() {
        assertEquals(listOf(SetupStep.NOTIFICATION_RECONNECT), ready.copy(listenerConnected = false).missingSetup())
    }

    @Test fun noReconnectStepWhileTheAppIsRebinding() {
        assertTrue(ready.copy(listenerConnected = false, listenerReconnecting = true).missingSetup().isEmpty())
    }
}
