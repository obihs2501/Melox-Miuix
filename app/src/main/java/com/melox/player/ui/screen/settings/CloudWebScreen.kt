package com.melox.player.ui.screen.settings

import android.annotation.SuppressLint
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.melox.cloud.api.CloudAuthRepository
import com.melox.cloud.api.CloudError
import com.melox.cloud.api.CloudException
import com.melox.player.R
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val ORIGIN = "https://music.163.com/"
private const val LOGIN = "${ORIGIN}#/login"

internal enum class CloudBackAction { Overlay, Keyboard, History, Exit }

internal fun cloudBackAction(overlay: Boolean, ime: Boolean, history: Boolean) = when {
    overlay -> CloudBackAction.Overlay
    ime -> CloudBackAction.Keyboard
    history -> CloudBackAction.History
    else -> CloudBackAction.Exit
}

internal class WebBackState {
    var hasLocalBack by mutableStateOf(false)
    var consume: () -> Boolean = { false }
    fun back(exit: () -> Unit) {
        if (!consume()) exit()
    }
}

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CloudWebScreen(auth: CloudAuthRepository, back: WebBackState, bottomContentPadding: Dp, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val ime = WindowInsets.isImeVisible
    var web by remember { mutableStateOf<WebView?>(null) }
    var history by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    var rejected by remember { mutableStateOf(false) }
    var verificationRequired by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val cookies = remember { CookieManager.getInstance() }
    val close by rememberUpdatedState(onBack)
    SideEffect {
        back.hasLocalBack = ime || history
        back.consume = {
            val view = web
            // Overlays are handled by the host before dispatching page-local back.
            when (cloudBackAction(false, ime, view?.canGoBack() == true)) {
                CloudBackAction.Keyboard -> { keyboard?.hide(); true }
                CloudBackAction.History -> { view?.goBack(); true }
                CloudBackAction.Overlay, CloudBackAction.Exit -> false
            }
        }
    }
    DisposableEffect(back) {
        onDispose {
            back.hasLocalBack = false
            back.consume = { false }
        }
    }
    CloudSettingsPage(R.string.cloud_entry_web, bottomContentPadding, { back.back(onBack) }) {
        item {
            Column(Modifier.fillParentMaxHeight().fillMaxWidth().padding(horizontal = 12.dp)) {
                Box(Modifier.fillMaxWidth().height(3.dp)) {
                    if (progress in 1..99) Box(Modifier.fillMaxHeight().fillMaxWidth(progress / 100f)
                        .background(MiuixTheme.colorScheme.primary))
                }
                AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { context ->
                        WebView(context).apply {
                            isSaveEnabled = false
                            isSaveFromParentEnabled = false
                            settings.apply {
                                // The mobile site redirects away from the desktop login dialog.
                                val chrome = Regex("Chrome/[0-9.]+ ").find(userAgentString)?.value ?: "Chrome/130.0.0.0 "
                                userAgentString = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 " +
                                    "(KHTML, like Gecko) ${chrome}Safari/537.36"
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                builtInZoomControls = true
                                displayZoomControls = false
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                allowFileAccess = false
                                allowContentAccess = false
                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                cacheMode = WebSettings.LOAD_NO_CACHE
                            }
                            cookies.setAcceptThirdPartyCookies(this, false)
                            webChromeClient = object : WebChromeClient() {
                                override fun onConsoleMessage(consoleMessage: ConsoleMessage?) = true
                                override fun onProgressChanged(view: WebView, newProgress: Int) {
                                    progress = newProgress
                                    history = view.canGoBack()
                                }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val origin = request.url
                                    val blocked = origin.scheme != "https" || origin.userInfo != null ||
                                        origin.port !in setOf(-1, 443) || origin.host !in setOf(
                                            "music.163.com", "m.music.163.com", "y.music.163.com",
                                            "reg.163.com", "dl.reg.163.com",
                                        )
                                    if (blocked && request.isForMainFrame && view.contentHeight == 0) failed = true
                                    return blocked
                                }
                                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest,
                                    errorResponse: android.webkit.WebResourceResponse) {
                                    if (request.isForMainFrame) failed = true
                                }
                                override fun onPageFinished(view: WebView, url: String?) {
                                    view.postDelayed({
                                        if (web === view && view.progress == 100 && view.contentHeight == 0) failed = true
                                    }, 1500)
                                }
                                override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                                    history = view.canGoBack()
                                }
                                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                    if (request.isForMainFrame) failed = true
                                }
                            }
                            web = this
                            // This app only uses WebView for sign-in. Start with a clean authorization session.
                            cookies.removeAllCookies { if (web === this) loadUrl(LOGIN) }
                        }
                    },
                    onRelease = { view ->
                        web = null
                        view.stopLoading()
                        view.webChromeClient = null
                        view.webViewClient = WebViewClient()
                        view.destroy()
                        cookies.removeAllCookies(null)
                    },
                )
                if (failed || rejected) {
                    Text(text = stringResource(when {
                        failed -> R.string.cloud_web_load_error
                        verificationRequired -> R.string.cloud_web_error_verification
                        else -> R.string.cloud_web_error
                    }), modifier = Modifier.padding(vertical = 8.dp))
                }
                Button(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), enabled = !busy, onClick = {
                    if (failed) {
                        failed = false
                        web?.loadUrl(LOGIN)
                    } else if (!busy) {
                        busy = true
                        rejected = false
                        verificationRequired = false
                        scope.launch {
                            try {
                                auth.authorizeWeb(cookies.getCookie(ORIGIN).orEmpty())
                                close()
                            } catch (e: CloudException) {
                                rejected = true
                                verificationRequired = e.error == CloudError.VerificationRequired
                            } finally { busy = false }
                        }
                    }
                }) { Text(text = stringResource(if (failed) R.string.cloud_web_retry else R.string.cloud_web_done)) }
            }
        }
    }
}
