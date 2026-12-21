package com.milu.music.ui.screen.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.milu.music.R
import com.milu.music.cloud.CloudPlaybackPreferences
import com.milu.music.lx.LxHealthStatus
import com.milu.music.lx.LxImportResult
import com.milu.music.lx.LxSourceEntry
import com.milu.music.lx.LxSourceHealth
import com.milu.music.lx.LxSourceStore
import com.milu.music.ui.component.Icon
import com.milu.music.ui.component.IconButton
import com.milu.music.ui.component.OverlayDialog
import com.milu.music.ui.component.OverlayDialogActions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.*
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun LxSourcesScreen(
    store: LxSourceStore,
    testSource: suspend (LxSourceEntry) -> LxSourceHealth,
    bottomContentPadding: Dp,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sources by store.sources.collectAsStateWithLifecycle()
    val health by store.health.collectAsStateWithLifecycle()
    var testingIds by remember { mutableStateOf(emptySet<String>()) }
    var confirmClear by remember { mutableStateOf(false) }
    val preferences = remember(context) { CloudPlaybackPreferences(context) }
    var autoSwitch by remember { mutableStateOf(preferences.autoSwitch) }
    val importedMessage = stringResource(R.string.lx_sources_imported)
    val failedMessage = stringResource(R.string.lx_sources_import_failed)
    val healthUnknown = stringResource(R.string.lx_sources_health_unknown)
    val healthTesting = stringResource(R.string.lx_sources_health_testing)
    val healthOkFormat = stringResource(R.string.lx_sources_health_ok)
    val healthFailedFormat = stringResource(R.string.lx_sources_health_failed)
    val healthCountsFormat = stringResource(R.string.lx_sources_health_counts)
    val enabledLabel = stringResource(R.string.lx_sources_entry_enabled)
    val disabledLabel = stringResource(R.string.lx_sources_entry_disabled)

    fun testOne(entry: LxSourceEntry) {
        if (entry.id in testingIds) return
        testingIds = testingIds + entry.id
        store.setHealth(entry.id, LxSourceHealth(status = LxHealthStatus.Testing))
        scope.launch {
            val result = runCatching { testSource(entry) }.getOrElse { error ->
                LxSourceHealth(
                    status = LxHealthStatus.Failed,
                    detail = error.message ?: error.javaClass.simpleName,
                    checkedAt = System.currentTimeMillis(),
                )
            }
            if (store.sources.value.any { it.id == entry.id }) {
                store.setHealth(entry.id, result)
            }
            testingIds = testingIds - entry.id
        }
    }

    fun testAll() {
        val targets = store.sources.value.filter { it.id !in testingIds }
        targets.forEach(::testOne)
    }

    val okCount = sources.count { health[it.id]?.status == LxHealthStatus.Ok }
    val failedCount = sources.count { health[it.id]?.status == LxHealthStatus.Failed }
    val unknownCount = sources.size - okCount - failedCount

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            val imported = withContext(Dispatchers.IO) {
                var total = 0
                for (uri in uris) {
                    val result = importFromUri(context, store, uri)
                    if (result is LxImportResult.Imported) total += result.count
                }
                total
            }
            val message = if (imported > 0) importedMessage.format(imported) else failedMessage
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
        }
    }
    LyricsSettingsPage(
        R.string.lx_sources_title,
        bottomContentPadding,
        rememberLazyListState(),
        MiuixScrollBehavior(),
        onBack,
    ) {
        item { SmallTitle(text = stringResource(R.string.lx_sources_section_import)) }
        item {
            SettingsCard {
                ArrowPreference(
                    title = stringResource(R.string.lx_sources_import),
                    summary = stringResource(R.string.lx_sources_import_summary),
                    onClick = { picker.launch(arrayOf("*/*")) },
                )
                BasicComponent(
                    title = stringResource(R.string.lx_sources_count, sources.size),
                    summary = if (sources.isEmpty()) stringResource(R.string.lx_sources_empty_summary) else null,
                )
                if (sources.isNotEmpty()) {
                    ArrowPreference(
                        title = stringResource(R.string.lx_sources_clear),
                        onClick = { confirmClear = true },
                    )
                }
            }
        }
        item { SmallTitle(text = stringResource(R.string.lx_sources_section_installed)) }
        if (sources.isEmpty()) {
            item {
                SettingsCard {
                    BasicComponent(
                        title = stringResource(R.string.lx_sources_empty),
                        summary = stringResource(R.string.lx_sources_empty_summary),
                    )
                }
            }
        } else {
            item { SmallTitle(text = stringResource(R.string.lx_sources_section_health)) }
            item {
                SettingsCard {
                    ArrowPreference(
                        title = stringResource(R.string.lx_sources_health_test_all),
                        summary = healthCountsFormat.format(okCount, failedCount, unknownCount),
                        onClick = { testAll() },
                    )
                }
            }
            sources.forEach { entry ->
                item(key = "lx_source_${entry.id}") {
                    val testing = entry.id in testingIds || health[entry.id]?.status == LxHealthStatus.Testing
                    val entryHealth = health[entry.id]
                    val healthText = when {
                        testing -> healthTesting
                        entryHealth == null || entryHealth.status == LxHealthStatus.Unknown -> healthUnknown
                        entryHealth.status == LxHealthStatus.Ok -> healthOkFormat.format(entryHealth.detail)
                        else -> healthFailedFormat.format(entryHealth.detail)
                    }
                    val enabledText = if (entry.enabled) enabledLabel else disabledLabel
                    SettingsCard {
                        SwitchPreference(
                            title = entry.name,
                            summary = "$enabledText · $healthText",
                            checked = entry.enabled,
                            onCheckedChange = { store.setEnabled(entry.id, it) },
                            endActions = {
                                IconButton(
                                    onClick = { testOne(entry) },
                                    glassEnabled = false,
                                    enabled = !testing,
                                ) {
                                    Icon(
                                        imageVector = MiuixIcons.Symbol.Reset.toImageVector(),
                                        contentDescription = stringResource(R.string.lx_sources_health_test),
                                        tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                                    )
                                }
                                IconButton(
                                    onClick = { store.remove(entry.id) },
                                    glassEnabled = false,
                                ) {
                                    Icon(
                                        imageVector = MiuixIcons.Symbol.Delete.toImageVector(),
                                        contentDescription = stringResource(R.string.lx_sources_delete),
                                        tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
        item { SmallTitle(text = stringResource(R.string.lx_sources_section_playback)) }
        item {
            SettingsCard {
                SwitchPreference(
                    title = stringResource(R.string.cloud_auto_switch),
                    summary = stringResource(R.string.cloud_auto_hint),
                    checked = autoSwitch,
                    onCheckedChange = {
                        autoSwitch = it
                        preferences.autoSwitch = it
                    },
                )
            }
        }
    }
    OverlayDialog(
        show = confirmClear,
        title = stringResource(R.string.lx_sources_clear_title),
        summary = stringResource(R.string.lx_sources_clear_summary),
        enableWindowDim = true,
        onDismissRequest = { confirmClear = false },
    ) {
        OverlayDialogActions(
            dismissText = stringResource(R.string.clear_queue_confirm_cancel),
            confirmText = stringResource(R.string.clear_queue_confirm_confirm),
            onDismiss = { confirmClear = false },
            onConfirm = {
                confirmClear = false
                store.clear()
            },
        )
    }
}

private fun importFromUri(context: Context, store: LxSourceStore, uri: Uri): LxImportResult {
    return try {
        val name = queryDisplayName(context, uri) ?: uri.lastPathSegment ?: "lx_source.js"
        val text = context.contentResolver.openInputStream(uri)
            ?.bufferedReader(Charsets.UTF_8)
            ?.use { it.readText() }
            ?: return LxImportResult.Invalid
        store.importText(name, text)
    } catch (_: Exception) {
        LxImportResult.Invalid
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }
}.getOrNull()
