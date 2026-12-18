package com.melox.player

import com.melox.player.ui.AppRoute
import com.melox.player.ui.isCloudLogin
import com.melox.player.ui.screen.settings.CloudBackAction
import com.melox.player.ui.screen.settings.cloudBackAction
import org.junit.Assert.assertEquals
import org.junit.Test

class CloudNavigationTest {
    @Test fun webBackConsumesOneLayerAtATime() {
        assertEquals(CloudBackAction.Overlay, cloudBackAction(true, true, true))
        assertEquals(CloudBackAction.Keyboard, cloudBackAction(false, true, true))
        assertEquals(CloudBackAction.History, cloudBackAction(false, false, true))
        assertEquals(CloudBackAction.Exit, cloudBackAction(false, false, false))
    }

    @Test fun onlyLoginScreensReturnToCloudAccount() {
        assertEquals(setOf(AppRoute.CLOUD_PHONE, AppRoute.CLOUD_QR, AppRoute.CLOUD_WEB),
            AppRoute.entries.filter { it.isCloudLogin }.toSet())
    }
}
