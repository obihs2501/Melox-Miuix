// SPDX-License-Identifier: AGPL-3.0-or-later
package com.milu.music.ui.screen.settings

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import top.yukonga.miuix.kmp.glass.GlassDialogButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.milu.music.R
import com.milu.music.providers.MusicProviderId
import com.milu.music.providers.MusicProviderRegistry
import com.milu.music.providers.account.ProviderAccount
import com.milu.music.providers.account.ProviderAccounts
import com.milu.music.providers.account.ProviderLogin
import com.milu.music.providers.account.ProviderQrPoll
import com.milu.music.providers.account.ProviderQrSession
import com.milu.music.providers.account.ProviderQrStatus
import com.milu.music.providers.account.decodeQrImageBitmap
import com.milu.music.ui.component.OverlayDialog
import com.milu.music.ui.component.OverlayDialogActions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class ProviderLoginPage { Menu, Qr, Cookie, Web }

internal fun supportsQrLogin(provider: MusicProviderId): Boolean = when (provider) {
    MusicProviderId.BILIBILI, MusicProviderId.KUGOU, MusicProviderId.BODIAN, MusicProviderId.KUWO -> true
    else -> false
}

internal fun supportsWebLogin(provider: MusicProviderId): Boolean = when (provider) {
    MusicProviderId.QQ, MusicProviderId.BILIBILI -> true
    else -> false
}

/**
 * Single dialog state machine for platform login (QR, cookie import, official web page, logout).
 * Only one [OverlayDialog] is visible at a time, so page switches never stack windows.
 */
@Composable
internal fun ProviderAccountDialogHost(
    provider: MusicProviderId?,
    onDismiss: () -> Unit,
    kugouAutoClaimVipEnabled: Boolean = false,
    onKugouAutoClaimVipChange: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentProvider = provider ?: MusicProviderId.BILIBILI
    var page by remember { mutableStateOf(ProviderLoginPage.Menu) }
    var qrSession by remember { mutableStateOf<ProviderQrSession?>(null) }
    var qrStatus by remember { mutableStateOf(ProviderQrStatus.Waiting) }
    var qrLoading by remember { mutableStateOf(false) }
    var qrRefreshToken by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    val cookieState = rememberTextFieldState()
    val qrCreateFailedMsg = stringResource(R.string.provider_login_qr_create_failed)
    val networkErrorMsg = stringResource(R.string.provider_search_error)
    val invalidCredentialMsg = stringResource(R.string.provider_login_invalid_credential)

    LaunchedEffect(currentProvider, provider != null) {
        page = ProviderLoginPage.Menu
        qrSession = null
        qrStatus = ProviderQrStatus.Waiting
        qrLoading = false
        busy = false
        errorText = null
        cookieState.setTextAndPlaceCursorAtEnd("")
    }

    fun openLogin(next: ProviderLoginPage) {
        page = next
        errorText = null
        qrStatus = ProviderQrStatus.Waiting
        if (next == ProviderLoginPage.Qr) {
            qrSession = null
            qrRefreshToken += 1
        }
    }

    fun finishLogin(account: ProviderAccount) {
        ProviderAccounts.save(currentProvider, account)
        Toast.makeText(
            context,
            context.getString(R.string.provider_login_success, account.nickname),
            Toast.LENGTH_SHORT,
        ).show()
        onDismiss()
    }

    // Create QR and poll status while on the QR page.
    LaunchedEffect(currentProvider, page, qrRefreshToken) {
        if (page != ProviderLoginPage.Qr) return@LaunchedEffect
        qrLoading = true
        qrSession = null
        qrStatus = ProviderQrStatus.Waiting
        errorText = null
        val created = try {
            withContext(Dispatchers.IO) { ProviderLogin.startQr(currentProvider) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            qrLoading = false
            errorText = qrCreateFailedMsg
            null
        }
        qrLoading = false
        if (created == null) return@LaunchedEffect
        qrSession = created
        var pollErrorCount = 0
        while (isActive) {
            delay(1_800L)
            val poll: ProviderQrPoll? = try {
                withContext(Dispatchers.IO) { ProviderLogin.pollQr(currentProvider, created) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
            if (!isActive) break
            if (poll == null) {
                pollErrorCount += 1
                if (pollErrorCount >= 5) {
                    errorText = networkErrorMsg
                    break
                }
                continue
            }
            pollErrorCount = 0
            qrStatus = poll.status
            when (poll.status) {
                ProviderQrStatus.Confirmed -> {
                    val account = poll.account
                    if (account != null) finishLogin(account)
                    break
                }
                ProviderQrStatus.Expired, ProviderQrStatus.Failed -> break
                else -> Unit
            }
        }
    }

    // QQ / Bilibili web login polling.
    val webViewHolder = remember { arrayOf<WebView?>(null) }
    LaunchedEffect(currentProvider, page) {
        if (page != ProviderLoginPage.Web) return@LaunchedEffect
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        webViewHolder[0]?.let { cookieManager.setAcceptThirdPartyCookies(it, true) }
        while (isActive) {
            delay(1_600L)
            val cookie = when (currentProvider) {
                MusicProviderId.QQ -> listOf("https://y.qq.com", "https://u.y.qq.com", "https://c.y.qq.com")
                    .mapNotNull { cookieManager.getCookie(it)?.let { c -> "$c; " } }
                    .joinToString("")
                    .let { raw ->
                        val parsed = LinkedHashMap<String, String>()
                        raw.split(';').forEach { part ->
                            val name = part.substringBefore('=', "").trim()
                            val value = part.substringAfter('=', "").trim()
                            if (name.isNotEmpty() && value.isNotEmpty() && name !in parsed) parsed[name] = value
                        }
                        parsed.entries.joinToString("; ") { (k, v) -> "$k=$v" }
                    }
                else -> cookieManager.getCookie("https://www.bilibili.com")
                    ?: cookieManager.getCookie("https://passport.bilibili.com").orEmpty()
            }
            val found = runCatching {
                val map = ProviderAccounts.parseCookieMap(cookie)
                if (currentProvider == MusicProviderId.BILIBILI) !map["SESSDATA"].isNullOrBlank()
                else ProviderLogin.qqUin(map).isNotEmpty() &&
                    (!map["qqmusic_key"].isNullOrBlank() || !map["qm_keyst"].isNullOrBlank())
            }.getOrDefault(false)
            if (found) {
                try {
                    val account = withContext(Dispatchers.IO) {
                        ProviderLogin.importCookie(currentProvider, cookie)
                    }
                    webViewHolder[0]?.let { web ->
                        web.stopLoading()
                        web.destroy()
                    }
                    webViewHolder[0] = null
                    finishLogin(account)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    // Transient cookie race: keep polling.
                }
            }
        }
    }

    val title = when (page) {
        ProviderLoginPage.Menu -> stringResource(R.string.provider_account_title, MusicProviderRegistry.displayName(currentProvider))
        ProviderLoginPage.Qr -> stringResource(R.string.provider_login_qr_title, MusicProviderRegistry.displayName(currentProvider))
        ProviderLoginPage.Cookie -> stringResource(R.string.provider_login_cookie_title)
        ProviderLoginPage.Web -> stringResource(R.string.provider_login_web_title, MusicProviderRegistry.displayName(currentProvider))
    }

    OverlayDialog(
        show = provider != null,
        title = title,
        summary = if (page == ProviderLoginPage.Menu) {
            ProviderAccounts.account(currentProvider)?.nickname?.let { name ->
                stringResource(R.string.asmr_account_signed_in, name)
            }
        } else null,
        enableWindowDim = true,
        onDismissRequest = {
            if (!busy) {
                webViewHolder[0]?.let { runCatching { it.destroy() } }
                webViewHolder[0] = null
                onDismiss()
            }
        },
    ) {
        key(currentProvider, page) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (page) {
                    ProviderLoginPage.Menu -> {
                        val account = ProviderAccounts.account(currentProvider)
                        val dismissAction = {
                            if (!busy) {
                                webViewHolder[0]?.let { runCatching { it.destroy() } }
                                webViewHolder[0] = null
                                onDismiss()
                            }
                        }
                        // Options live in their own bounded scroll container so they can never
                        // squeeze the bottom action buttons on small screens or landscape.
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 360.dp)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (account != null) {
                                var vipBadge by remember(currentProvider, account.userId, account.extra) { mutableStateOf<String?>(null) }
                                LaunchedEffect(currentProvider, account.userId) {
                                    vipBadge = runCatching {
                                        withContext(Dispatchers.IO) {
                                            com.milu.music.providers.account.ProviderAccountFeatures.vipBadge(currentProvider)
                                        }
                                    }.getOrNull()
                                }
                                BasicComponent(
                                    title = stringResource(R.string.settings_membership_status),
                                    summary = vipBadge ?: stringResource(R.string.settings_vip_none),
                                )
                            }
                            if (currentProvider == MusicProviderId.KUGOU) {
                                top.yukonga.miuix.kmp.preference.SwitchPreference(
                                    title = stringResource(R.string.settings_kugou_auto_claim_title),
                                    summary = stringResource(R.string.settings_kugou_auto_claim_summary),
                                    checked = kugouAutoClaimVipEnabled,
                                    onCheckedChange = onKugouAutoClaimVipChange,
                                )
                                BasicComponent(
                                    title = stringResource(R.string.settings_kugou_claim_now_title),
                                    summary = stringResource(R.string.settings_kugou_claim_now_summary),
                                    onClick = {
                                        scope.launch {
                                            val ok = runCatching {
                                                withContext(Dispatchers.IO) { ProviderLogin.claimKugouDailyVipNow() }
                                            }.getOrDefault(false)
                                            Toast.makeText(
                                                context,
                                                if (ok) R.string.settings_kugou_claim_success else R.string.settings_kugou_claim_failed,
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                        }
                                    },
                                )
                            }
                            if (supportsQrLogin(currentProvider)) {
                                BasicComponent(
                                    title = stringResource(R.string.provider_login_qr_entry),
                                    summary = stringResource(R.string.provider_login_qr_entry_summary),
                                    onClick = { openLogin(ProviderLoginPage.Qr) },
                                )
                            }
                            if (supportsWebLogin(currentProvider)) {
                                BasicComponent(
                                    title = stringResource(R.string.provider_login_web_entry),
                                    summary = stringResource(R.string.provider_login_web_entry_summary),
                                    onClick = { openLogin(ProviderLoginPage.Web) },
                                )
                            }
                            BasicComponent(
                                title = stringResource(R.string.provider_login_cookie_entry),
                                summary = stringResource(
                                    if (currentProvider == MusicProviderId.KUGOU) {
                                        R.string.provider_login_cookie_kugou_summary
                                    } else {
                                        R.string.provider_login_cookie_entry_summary
                                    },
                                ),
                                onClick = {
                                    cookieState.setTextAndPlaceCursorAtEnd("")
                                    openLogin(ProviderLoginPage.Cookie)
                                },
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (account != null) {
                                GlassDialogButton(
                                    onClick = {
                                        ProviderAccounts.clear(currentProvider)
                                        Toast.makeText(context, R.string.asmr_account_logout, Toast.LENGTH_SHORT).show()
                                        onDismiss()
                                    },
                                    modifier = Modifier.weight(1f),
                                    role = GlassDialogButtonRole.Destructive,
                                ) {
                                    Text(
                                        text = stringResource(R.string.asmr_account_logout),
                                        style = MiuixTheme.textStyles.button,
                                        maxLines = 1,
                                    )
                                }
                            }
                            GlassDialogButton(
                                onClick = dismissAction,
                                modifier = Modifier.weight(1f),
                                enabled = !busy,
                            ) {
                                Text(
                                    text = stringResource(R.string.clear_queue_confirm_cancel),
                                    style = MiuixTheme.textStyles.button,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    ProviderLoginPage.Qr -> {
                        Box(
                            modifier = Modifier.fillMaxWidth().height(212.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            val session = qrSession
                            val bitmap = remember(session?.imageBase64, session?.content) {
                                session?.let { decodeQrImageBitmap(it.imageBase64) ?: generateProviderQrBitmap(it.content) }
                            }
                            when {
                                qrLoading -> InfiniteProgressIndicator(color = MiuixTheme.colorScheme.primary)
                                bitmap != null && qrStatus != ProviderQrStatus.Expired && errorText == null -> {
                                    Image(
                                        bitmap = bitmap.asImageBitmap(),
                                        contentDescription = stringResource(R.string.provider_login_qr_entry),
                                        modifier = Modifier
                                            .size(200.dp)
                                            .background(Color.White, RoundedCornerShape(12.dp))
                                            .padding(10.dp),
                                    )
                                }
                                else -> Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = errorText ?: stringResource(R.string.provider_login_qr_expired),
                                        style = MiuixTheme.textStyles.footnote1,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    )
                                    Button(
                                        onClick = { qrRefreshToken += 1 },
                                        colors = ButtonDefaults.buttonColorsPrimary(),
                                    ) {
                                        Text(stringResource(R.string.provider_search_retry))
                                    }
                                }
                            }
                        }
                        val statusLabel = when (qrStatus) {
                            ProviderQrStatus.Waiting -> stringResource(R.string.provider_qr_status_waiting)
                            ProviderQrStatus.Scanned -> stringResource(R.string.provider_qr_status_scanned)
                            ProviderQrStatus.Expired -> stringResource(R.string.provider_login_qr_expired)
                            else -> stringResource(R.string.provider_qr_status_waiting)
                        }
                        Text(
                            text = statusLabel,
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.primary,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            onClick = { openLogin(ProviderLoginPage.Menu) },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.back), style = MiuixTheme.textStyles.button)
                        }
                    }

                    ProviderLoginPage.Cookie -> {
                        Text(
                            text = stringResource(
                                when (currentProvider) {
                                    MusicProviderId.BILIBILI -> R.string.provider_cookie_hint_bili
                                    MusicProviderId.QQ -> R.string.provider_cookie_hint_qq
                                    MusicProviderId.KUGOU -> R.string.provider_cookie_hint_kugou
                                    MusicProviderId.BODIAN -> R.string.provider_cookie_hint_bodian
                                    MusicProviderId.KUWO -> R.string.provider_cookie_hint_kuwo
                                    MusicProviderId.NETEASE -> R.string.provider_cookie_hint_qq
                                },
                            ),
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        TextField(
                            state = cookieState,
                            modifier = Modifier.fillMaxWidth(),
                            label = "Cookie",
                            useLabelAsPlaceholder = true,
                            enabled = !busy,
                        )
                        errorText?.let { err ->
                            Text(text = err, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.error)
                        }
                        OverlayDialogActions(
                            dismissText = stringResource(R.string.back),
                            confirmText = if (busy) stringResource(R.string.cloud_home_quick_loading)
                            else stringResource(R.string.clear_queue_confirm_confirm),
                            confirmEnabled = !busy && cookieState.text.isNotBlank(),
                            onDismiss = { if (!busy) openLogin(ProviderLoginPage.Menu) },
                            onConfirm = {
                                val raw = cookieState.text.toString()
                                busy = true
                                errorText = null
                                scope.launch {
                                    try {
                                        val account = withContext(Dispatchers.IO) {
                                            ProviderLogin.importCookie(currentProvider, raw)
                                        }
                                        finishLogin(account)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        errorText = invalidCredentialMsg
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                        )
                    }

                    ProviderLoginPage.Web -> {
                        val hint = stringResource(R.string.provider_login_web_hint)
                        Text(text = hint, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        AndroidView(
                            modifier = Modifier.fillMaxWidth().heightIn(max = 340.dp).height(340.dp),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    webViewHolder[0] = this
                                    settings.apply {
                                        javaScriptEnabled = true
                                        domStorageEnabled = true
                                        allowFileAccess = false
                                        allowContentAccess = false
                                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                        if (currentProvider == MusicProviderId.QQ) {
                                            userAgentString = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                                                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
                                            useWideViewPort = true
                                            loadWithOverviewMode = true
                                        }
                                    }
                                    val cookieManager = CookieManager.getInstance()
                                    cookieManager.setAcceptCookie(true)
                                    cookieManager.setAcceptThirdPartyCookies(this, true)
                                    webViewClient = WebViewClient()
                                    loadUrl(
                                        if (currentProvider == MusicProviderId.QQ) "https://y.qq.com/n/ryqq/profile"
                                        else "https://passport.bilibili.com/login",
                                    )
                                }
                            },
                        )
                        Button(
                            onClick = {
                                webViewHolder[0]?.let { runCatching { it.destroy() } }
                                webViewHolder[0] = null
                                openLogin(ProviderLoginPage.Menu)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.back), style = MiuixTheme.textStyles.button)
                        }
                    }
                }
            }
        }
    }

    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            webViewHolder[0]?.let { runCatching { it.destroy() } }
            webViewHolder[0] = null
        }
    }
}

private fun generateProviderQrBitmap(content: String, sizePx: Int = 640): Bitmap? {
    if (content.isBlank()) return null
    return runCatching {
        val matrix = QRCodeWriter().encode(
            content,
            BarcodeFormat.QR_CODE,
            sizePx,
            sizePx,
            mapOf(EncodeHintType.MARGIN to 1, EncodeHintType.CHARACTER_SET to "UTF-8"),
        )
        val width = matrix.width
        val height = matrix.height
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val offset = y * width
            for (x in 0 until width) {
                pixels[offset + x] = if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE
            }
        }
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, width, 0, 0, width, height)
        }
    }.getOrNull()
}
