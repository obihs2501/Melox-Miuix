package com.melox.player

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.melox.player.model.AppSettings
import com.melox.player.ui.screen.home.rememberCloudHomeRecommendations
import com.melox.player.ui.screen.playlist.rememberCloudPlaylists
import com.melox.player.ui.screen.home.HomeScreen
import com.melox.player.ui.theme.MeloxTheme
import org.junit.Test
import org.junit.runner.RunWith
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior

@RunWith(AndroidJUnit4::class)
class HomeStartupLayoutTest {
    @Test
    fun cloudSectionsAppearWithoutScanning() {
        lateinit var listState: LazyListState
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContentView(ComposeView(activity).apply {
                    setContent {
                        MeloxTheme(AppSettings(blurEnabled = false)) {
                            listState = rememberLazyListState()
                            Box(Modifier.size(width = 360.dp, height = 500.dp)) {
                                HomeScreen(
                                    cloudRecommendationController = rememberCloudHomeRecommendations(),
                                    myCloudPlaylistsState = rememberCloudPlaylists(),
                                    blurEnabled = false,
                                    onOpenPlaylists = {},
                                    onOpenAccount = {},
                                    onRecommendationClick = { _, _ -> },
                                    onRecommendationGestureActiveChanged = {},
                                    scrollBehavior = MiuixScrollBehavior(),
                                    listState = listState,
                                    landscape = false,
                                )
                            }
                        }
                    }
                })
            }
            val deadline = SystemClock.uptimeMillis() + 5_000
            do {
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
                var measured = false
                scenario.onActivity {
                    val keys = listState.layoutInfo.visibleItemsInfo.map { it.key }
                    measured = "home_recommendation_title" in keys && "home_song_radio_title" in keys
                }
                if (measured) return
                SystemClock.sleep(16)
            } while (SystemClock.uptimeMillis() < deadline)
            error("Missing cloud recommendations or radio section")
        }
    }
}
