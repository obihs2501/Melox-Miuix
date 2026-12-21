package com.milu.music

import com.milu.music.ui.AppRoute
import com.milu.music.ui.isCloudLogin
import com.milu.music.ui.screen.settings.CloudBackAction
import com.milu.music.ui.screen.settings.cloudBackAction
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
