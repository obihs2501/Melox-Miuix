package com.milu.music.ui.screen.asmr

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.milu.music.MeloxApplication
import com.milu.music.R
import com.milu.music.asmr.AsmrScriptDocumentRequest
import com.milu.music.asmr.ScriptTextEncoding
import com.milu.music.asmr.alistTrackPath
import com.milu.music.asmr.asmrTrackRef
import com.milu.music.asmr.decodeSmartTextBytes
import com.milu.music.ui.component.Icon
import com.milu.music.ui.component.IconButton
import com.milu.music.ui.component.LazyColumn
import com.milu.music.ui.component.OverlayIconDropdownMenu
import com.milu.music.ui.component.PageCard
import com.milu.music.ui.component.PageScaffold
import com.milu.music.ui.component.SmallTopAppBar
import com.milu.music.ui.component.TopBarBackdrop
import com.milu.music.ui.component.adjustPadding
import com.milu.music.ui.component.navigationBackIcon
import com.milu.music.ui.component.overScrollVertical
import com.milu.music.ui.component.topBarIconSize
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Share
import top.yukonga.miuix.kmp.icon.symbol.Translate
import top.yukonga.miuix.kmp.icon.symbol.Tune
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/**
 * Zero-dependency script reader for ASMR companions:
 * - `.pdf` scripts are rendered natively via Android's built-in [PdfRenderer].
 * - `.txt` / `.md` scripts auto-score UTF-8 / Shift_JIS / GB18030 to prevent Japanese mojibake,
 *   provide a manual encoding switcher, and can be bound as estimated-timing scrolling subtitles.
 */
@Composable
internal fun AsmrScriptViewerScreen(
    request: AsmrScriptDocumentRequest,
    currentTrackContentUri: String?,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
    onSubtitleChanged: (String) -> Unit,
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as MeloxApplication }
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()

    var loading by remember(request) { mutableStateOf(true) }
    var errorMsg by remember(request) { mutableStateOf<String?>(null) }
    var rawTextBytes by remember(request) { mutableStateOf<ByteArray?>(null) }
    var encoding by remember(request) { mutableStateOf(ScriptTextEncoding.AUTO) }
    var pdfFile by remember(request) { mutableStateOf<File?>(null) }
    var pdfPages by remember(request) { mutableStateOf<List<Bitmap>>(emptyList()) }
    var retryToken by remember(request) { mutableIntStateOf(0) }

    val decodedText = remember(rawTextBytes, encoding, request.title) {
        rawTextBytes?.let { bytes ->
            decodeSmartTextBytes(bytes = bytes, hintName = request.title, forced = encoding)
        }
    }

    DisposableEffect(pdfPages) {
        onDispose {
            pdfPages.forEach { if (!it.isRecycled) it.recycle() }
        }
    }

    LaunchedEffect(request, retryToken) {
        loading = true
        errorMsg = null
        rawTextBytes = null
        pdfFile = null
        pdfPages = emptyList()
        try {
            if (request.isPdf) {
                val file = withContext(Dispatchers.IO) {
                    val bytes = when {
                        request.alistPath != null -> app.alistApi.downloadFileBytes(request.alistPath, request.alistSign)
                        request.directUrl != null -> app.asmrApi.downloadFileBytes(request.directUrl)
                        else -> throw IllegalStateException("Missing PDF source")
                    }
                    val dir = File(context.cacheDir, "asmr_scripts").apply { mkdirs() }
                    dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(12)?.forEach { it.delete() }
                    val safeName = "script_${(request.alistPath ?: request.directUrl ?: request.title).hashCode().toUInt()}.pdf"
                    File(dir, safeName).apply { writeBytes(bytes) }
                }
                val rendered = withContext(Dispatchers.IO) { renderPdfPages(file) }
                pdfFile = file
                pdfPages = rendered
            } else {
                val bytes = withContext(Dispatchers.IO) {
                    when {
                        request.alistPath != null -> app.alistApi.downloadFileBytes(
                            request.alistPath,
                            request.alistSign,
                            maxBytes = 4 * 1024 * 1024,
                        )
                        request.directUrl != null -> app.asmrApi.downloadFileBytes(
                            request.directUrl,
                            maxBytes = 4 * 1024 * 1024,
                        )
                        else -> ByteArray(0)
                    }
                }
                if (bytes.isEmpty()) {
                    errorMsg = "台本内容为空"
                } else {
                    rawTextBytes = bytes
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            errorMsg = error.message ?: error.javaClass.simpleName
        } finally {
            loading = false
        }
    }

    val backIcon = navigationBackIcon()
    val subtitleIcon = remember { MiuixIcons.Symbol.Translate.toImageVector() }
    val tuneIcon = remember { MiuixIcons.Symbol.Tune.toImageVector() }
    val externalIcon = remember { MiuixIcons.Symbol.Share.toImageVector() }
    val targetBindUri = currentTrackContentUri ?: request.bindTargetUri
    val canBindAsSubtitle = !request.isPdf && targetBindUri != null &&
        (targetBindUri.alistTrackPath() != null || targetBindUri.asmrTrackRef() != null)
    val boundFormat = stringResource(R.string.asmr_detail_subtitle_bound)
    val openExternalFailedMsg = stringResource(R.string.asmr_script_open_external_failed)
    val encodingLabels = mapOf(
        ScriptTextEncoding.AUTO to stringResource(R.string.asmr_script_encoding_auto),
        ScriptTextEncoding.UTF8 to stringResource(R.string.asmr_script_encoding_utf8),
        ScriptTextEncoding.SHIFT_JIS to stringResource(R.string.asmr_script_encoding_sjis),
        ScriptTextEncoding.GB18030 to stringResource(R.string.asmr_script_encoding_gb),
    )

    PageScaffold(
        topBar = {
            TopBarBackdrop {
                SmallTopAppBar(
                    title = request.title,
                    scrollBehavior = scrollBehavior,
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = backIcon,
                                contentDescription = stringResource(R.string.back),
                                modifier = Modifier.topBarIconSize(),
                            )
                        }
                    },
                    actions = {
                        if (!request.isPdf && rawTextBytes != null) {
                            OverlayIconDropdownMenu(
                                entries = listOf(
                                    DropdownEntry(
                                        ScriptTextEncoding.entries.map { option ->
                                            DropdownItem(
                                                text = encodingLabels.getValue(option),
                                                selected = option == encoding,
                                                onClick = { encoding = option },
                                            )
                                        },
                                    ),
                                ),
                                collapseOnSelection = true,
                            ) {
                                Icon(
                                    imageVector = tuneIcon,
                                    contentDescription = stringResource(R.string.asmr_script_encoding_title),
                                    modifier = Modifier.topBarIconSize(),
                                )
                            }
                        }
                        if (canBindAsSubtitle && targetBindUri != null) {
                            IconButton(
                                onClick = {
                                    if (targetBindUri.alistTrackPath() != null && request.alistPath != null) {
                                        app.asmrStore.updateAlistTrackSubtitle(
                                            targetBindUri,
                                            request.alistPath,
                                            request.alistSign,
                                            request.title,
                                        )
                                        onSubtitleChanged(targetBindUri)
                                        Toast.makeText(context, boundFormat.format(request.title), Toast.LENGTH_SHORT).show()
                                    } else if (targetBindUri.asmrTrackRef() != null && request.directUrl != null) {
                                        app.asmrStore.updateTrackSubtitle(targetBindUri, request.directUrl, request.title)
                                        onSubtitleChanged(targetBindUri)
                                        Toast.makeText(context, boundFormat.format(request.title), Toast.LENGTH_SHORT).show()
                                    }
                                },
                            ) {
                                Icon(
                                    imageVector = subtitleIcon,
                                    contentDescription = stringResource(R.string.asmr_script_bind_subtitle),
                                    modifier = Modifier.topBarIconSize(),
                                )
                            }
                        }
                        val cachedPdf = pdfFile
                        if (cachedPdf != null) {
                            IconButton(
                                onClick = {
                                    runCatching {
                                        val contentUri = FileProvider.getUriForFile(
                                            context,
                                            "${context.packageName}.fileprovider",
                                            cachedPdf,
                                        )
                                        val intent = Intent(Intent.ACTION_VIEW).apply {
                                            setDataAndType(contentUri, "application/pdf")
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(intent)
                                    }.onFailure {
                                        Toast.makeText(context, openExternalFailedMsg, Toast.LENGTH_SHORT).show()
                                    }
                                },
                            ) {
                                Icon(
                                    imageVector = externalIcon,
                                    contentDescription = stringResource(R.string.asmr_script_open_external),
                                    modifier = Modifier.topBarIconSize(),
                                )
                            }
                        }
                    },
                )
            }
        },
    ) { padding ->
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .scrollEndHaptic()
                .overScrollVertical(scrollBehavior = scrollBehavior)
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = padding.adjustPadding(
                top = { it + 12.dp },
                bottom = { maxOf(it, bottomContentPadding) + 20.dp },
            ),
            overscrollEffect = null,
        ) {
            when {
                loading -> item(key = "script_loading") {
                    PageCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            InfiniteProgressIndicator(color = MiuixTheme.colorScheme.onSurface)
                        }
                    }
                }

                errorMsg != null -> item(key = "script_error") {
                    PageCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp),
                    ) {
                        BasicComponent(
                            title = stringResource(R.string.asmr_load_failed),
                            summary = errorMsg,
                            onClick = { retryToken++ },
                        )
                    }
                }

                pdfPages.isNotEmpty() -> {
                    itemsIndexed(pdfPages, key = { index, _ -> "pdf_page_$index" }) { index, bitmap ->
                        val ratio = if (bitmap.height > 0) {
                            (bitmap.width.toFloat() / bitmap.height.toFloat()).coerceIn(0.35f, 3f)
                        } else {
                            0.72f
                        }
                        PageCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .padding(bottom = 12.dp),
                            insideMargin = PaddingValues(0.dp),
                        ) {
                            Image(
                                bitmap = remember(bitmap) { bitmap.asImageBitmap() },
                                contentDescription = "第 ${index + 1} 页",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(ratio),
                                contentScale = ContentScale.FillWidth,
                            )
                        }
                    }
                }

                decodedText != null -> item(key = "script_text") {
                    PageCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp),
                        insideMargin = PaddingValues(16.dp),
                    ) {
                        SelectionContainer {
                            Text(
                                text = decodedText,
                                style = MiuixTheme.textStyles.body1,
                                color = MiuixTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun renderPdfPages(file: File): List<Bitmap> {
    val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    return pfd.use { descriptor ->
        PdfRenderer(descriptor).use { renderer ->
            val count = renderer.pageCount.coerceAtMost(MAX_PDF_PAGES)
            val result = ArrayList<Bitmap>(count)
            for (i in 0 until count) {
                renderer.openPage(i).use { page ->
                    val targetWidth = 1080
                    val scale = targetWidth.toFloat() / page.width.coerceAtLeast(1)
                    val width = targetWidth
                    val height = (page.height * scale).toInt().coerceIn(200, 3200)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    Canvas(bitmap).drawColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    result.add(bitmap)
                }
            }
            result
        }
    }
}

private const val MAX_PDF_PAGES = 40
