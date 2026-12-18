package com.melox.player.ui.screen.settings

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.melox.cloud.api.CloudAuthRepository
import com.melox.cloud.api.CloudError
import com.melox.cloud.api.CloudException
import com.melox.cloud.api.QrChallenge
import com.melox.cloud.api.QrStatus
import com.melox.player.R
import com.melox.player.ui.component.PageCard as Card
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
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val QR_POLL_INTERVAL_MS = 2_000L
private const val QR_TIMEOUT_MS = 120_000L
private const val QR_BITMAP_SIZE_PX = 640
private const val QR_ALBUM_DIR = "Melox"

@Composable
internal fun CloudQrScreen(
    auth: CloudAuthRepository,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()

    // Ephemeral login challenge: kept only in memory, never in saved instance state.
    var challenge by remember { mutableStateOf<QrChallenge?>(null) }
    var status by remember { mutableStateOf<QrStatus?>(null) }
    var error by remember { mutableStateOf<CloudError?>(null) }
    var loading by remember { mutableStateOf(true) }
    var timedOut by remember { mutableStateOf(false) }
    var elapsedMs by remember { mutableLongStateOf(0L) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(refreshKey) {
        loading = true
        challenge = null
        status = null
        error = null
        timedOut = false
        elapsedMs = 0L
        try {
            val created = auth.createQr()
            challenge = created
            status = QrStatus.WaitingForScan
        } catch (e: CancellationException) {
            throw e
        } catch (e: CloudException) {
            error = e.error
        } catch (_: Exception) {
            error = null
        }
        loading = false
    }

    val activeChallenge = challenge
    LaunchedEffect(activeChallenge, lifecycleState, refreshKey) {
        if (activeChallenge == null || lifecycleState != Lifecycle.State.RESUMED) return@LaunchedEffect
        if (error != null || timedOut || status == QrStatus.Expired || status == QrStatus.Success) {
            return@LaunchedEffect
        }
        var currentStatus = status ?: QrStatus.WaitingForScan
        val startedAt = SystemClock.elapsedRealtime() - elapsedMs
        while (isActive) {
            if (SystemClock.elapsedRealtime() - startedAt >= QR_TIMEOUT_MS) {
                timedOut = true
                status = QrStatus.Expired
                challenge = null
                break
            }
            try {
                when (auth.pollQr(activeChallenge)) {
                    QrStatus.WaitingForScan -> {
                        currentStatus = QrStatus.WaitingForScan
                        status = currentStatus
                    }
                    QrStatus.WaitingForConfirmation -> {
                        currentStatus = QrStatus.WaitingForConfirmation
                        status = currentStatus
                    }
                    QrStatus.Expired -> {
                        status = QrStatus.Expired
                        challenge = null
                        break
                    }
                    QrStatus.Success -> {
                        status = QrStatus.Success
                        challenge = null
                        break
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudException) {
                error = e.error
                status = null
                challenge = null
                break
            } catch (_: Exception) {
                error = null
                status = null
                challenge = null
                break
            }
            elapsedMs = (SystemClock.elapsedRealtime() - startedAt).coerceAtMost(QR_TIMEOUT_MS)
            delay(QR_POLL_INTERVAL_MS)
        }
    }

    LaunchedEffect(status) {
        if (status == QrStatus.Success) {
            challenge = null
            onBack()
        }
    }

    val qrUrl = challenge?.url
    val qrBitmap by produceState<Bitmap?>(initialValue = null, qrUrl) {
        value = null
        if (qrUrl == null) return@produceState
        value = withContext(Dispatchers.Default) { generateQrBitmap(qrUrl) }
    }
    val qrImage = remember(qrBitmap) { qrBitmap?.asImageBitmap() }

    val currentBitmap by rememberUpdatedState(qrBitmap)
    val saveCurrentQr: () -> Unit = {
        val bitmap = currentBitmap
        if (bitmap != null && !saving) {
            saving = true
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    saveQrBitmapToGallery(context.applicationContext, bitmap)
                }
                saving = false
                Toast.makeText(
                    context,
                    if (saved) R.string.cloud_qr_saved else R.string.cloud_qr_save_failed,
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }
    val storagePermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            saveCurrentQr()
        } else {
            Toast.makeText(
                context,
                R.string.cloud_qr_save_permission_denied,
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
    val onSaveClick: () -> Unit = {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            saveCurrentQr()
        }
    }

    val expired = status == QrStatus.Expired
    val confirming = status == QrStatus.WaitingForConfirmation
    val canSave = qrBitmap != null && !loading && error == null && !expired && !saving
    val statusText = when {
        loading -> stringResource(R.string.cloud_qr_loading)
        error != null -> stringResource(cloudQrErrorMessage(error))
        timedOut -> stringResource(R.string.cloud_qr_timed_out_hint)
        expired -> stringResource(R.string.cloud_qr_expired_hint)
        confirming -> stringResource(R.string.cloud_qr_confirm_hint)
        else -> stringResource(R.string.cloud_qr_scan_hint)
    }

    CloudSettingsPage(
        titleRes = R.string.cloud_qr_title,
        bottomContentPadding = bottomContentPadding,
        onBack = onBack,
    ) {
        item(key = "cloud_qr") {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .size(240.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (qrImage != null) {
                            Image(
                                bitmap = qrImage,
                                contentDescription = stringResource(R.string.cloud_qr_image_description),
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(12.dp),
                                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                                filterQuality = FilterQuality.None,
                            )
                        }
                        when {
                            loading -> QrOverlay {
                                InfiniteProgressIndicator(color = MiuixTheme.colorScheme.primary)
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    text = stringResource(R.string.cloud_qr_loading),
                                    style = MiuixTheme.textStyles.body2,
                                    color = MiuixTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center,
                                )
                            }
                            error != null -> QrOverlay {
                                Text(
                                    text = stringResource(cloudQrErrorMessage(error)),
                                    style = MiuixTheme.textStyles.body2,
                                    color = MiuixTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(Modifier.height(12.dp))
                                Button(
                                    onClick = { refreshKey++ },
                                    colors = ButtonDefaults.buttonColorsPrimary(),
                                ) {
                                    Text(text = stringResource(R.string.cloud_qr_retry))
                                }
                            }
                            expired -> QrOverlay {
                                Text(
                                    text = stringResource(
                                        if (timedOut) R.string.cloud_qr_timed_out
                                        else R.string.cloud_qr_expired,
                                    ),
                                    style = MiuixTheme.textStyles.body1,
                                    color = MiuixTheme.colorScheme.onSurface,
                                    textAlign = TextAlign.Center,
                                )
                                Spacer(Modifier.height(12.dp))
                                Button(
                                    onClick = { refreshKey++ },
                                    colors = ButtonDefaults.buttonColorsPrimary(),
                                ) {
                                    Text(text = stringResource(R.string.cloud_qr_refresh))
                                }
                            }
                            confirming -> Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(Color.Black.copy(alpha = 0.72f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Column(
                                    modifier = Modifier.padding(16.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    InfiniteProgressIndicator(color = Color.White)
                                    Spacer(Modifier.height(12.dp))
                                    Text(
                                        text = stringResource(R.string.cloud_qr_confirming),
                                        style = MiuixTheme.textStyles.body2,
                                        color = Color.White,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                            else -> Unit
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = statusText,
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                    ) {
                        Button(
                            onClick = onSaveClick,
                            enabled = canSave,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColorsPrimary(),
                        ) {
                            Text(
                                text = stringResource(R.string.cloud_qr_save),
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center,
                            )
                        }
                        Button(
                            onClick = { refreshKey++ },
                            enabled = !loading && !saving,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = stringResource(R.string.cloud_qr_refresh),
                                modifier = Modifier.fillMaxWidth(),
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QrOverlay(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MiuixTheme.colorScheme.surface.copy(alpha = 0.94f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            content()
        }
    }
}

private fun cloudQrErrorMessage(error: CloudError?): Int = when (error) {
    CloudError.NetworkError -> R.string.cloud_qr_error_network
    CloudError.RateLimited -> R.string.cloud_qr_error_rate_limited
    CloudError.Unavailable -> R.string.cloud_qr_error_unavailable
    CloudError.LoginExpired, CloudError.StaleSession -> R.string.cloud_qr_error_session
    else -> R.string.cloud_qr_error_generic
}

private fun generateQrBitmap(content: String, sizePx: Int = QR_BITMAP_SIZE_PX): Bitmap? {
    return try {
        val matrix = QRCodeWriter().encode(
            content,
            BarcodeFormat.QR_CODE,
            sizePx,
            sizePx,
            mapOf(
                EncodeHintType.MARGIN to 1,
                EncodeHintType.CHARACTER_SET to "UTF-8",
            ),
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
    } catch (_: Exception) {
        null
    }
}

private suspend fun saveQrBitmapToGallery(context: Context, bitmap: Bitmap): Boolean =
    withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, "melox_cloud_qr_${System.currentTimeMillis()}.png")
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$QR_ALBUM_DIR")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = runCatching {
                resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            }.getOrNull() ?: return@withContext false
            try {
                val output = resolver.openOutputStream(uri) ?: error("Unable to open QR output stream")
                output.use { stream ->
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
                }
                val published = resolver.update(
                    uri,
                    ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) },
                    null,
                    null,
                )
                check(published > 0)
                true
            } catch (e: CancellationException) {
                runCatching { resolver.delete(uri, null, null) }
                throw e
            } catch (_: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                false
            }
        } else {
            saveQrBitmapToLegacyGallery(context, bitmap)
        }
    }

@Suppress("DEPRECATION")
private fun saveQrBitmapToLegacyGallery(context: Context, bitmap: Bitmap): Boolean {
    var target: java.io.File? = null
    return try {
        val directory = java.io.File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
            QR_ALBUM_DIR,
        )
        check(directory.isDirectory || directory.mkdirs())
        val timestamp = System.currentTimeMillis()
        var file = java.io.File(directory, "melox_cloud_qr_$timestamp.png")
        var suffix = 1
        while (file.exists()) {
            file = java.io.File(directory, "melox_cloud_qr_${timestamp}_${suffix++}.png")
        }
        target = file
        file.outputStream().use { stream ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
        }
        MediaScannerConnection.scanFile(
            context,
            arrayOf(file.absolutePath),
            arrayOf("image/png"),
            null,
        )
        true
    } catch (_: Exception) {
        runCatching { target?.delete() }
        false
    }
}
