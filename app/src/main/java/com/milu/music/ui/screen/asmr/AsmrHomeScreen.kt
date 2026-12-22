package com.milu.music.ui.screen.asmr

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.milu.music.MeloxApplication
import com.milu.music.R
import com.milu.music.asmr.AlistEntry
import com.milu.music.asmr.AlistSortOption
import com.milu.music.asmr.AsmrWork
import com.milu.music.asmr.AsmrWorkOrder
import com.milu.music.asmr.formatAlistDate
import com.milu.music.asmr.sortAlistEntries
import com.milu.music.ui.component.Icon
import com.milu.music.ui.component.LazyColumn
import com.milu.music.ui.component.PageCard
import com.milu.music.ui.component.PreferenceArrow
import com.milu.music.ui.component.adjustPadding
import com.milu.music.ui.component.library.AsmrWorkArtwork
import com.milu.music.ui.component.overScrollVertical
import com.milu.music.ui.screen.home.HomeEmptyActionRow
import com.milu.music.ui.screen.home.HomeSectionTitleText
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Compass
import top.yukonga.miuix.kmp.icon.symbol.FavoritesFill
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.Music1
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.SoundWave
import top.yukonga.miuix.kmp.icon.symbol.Starred
import top.yukonga.miuix.kmp.icon.symbol.TopDownloads
import top.yukonga.miuix.kmp.icon.symbol.Translate
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

internal class AsmrHomeFeedState {
    var subtitled by mutableStateOf<List<AsmrWork>>(emptyList())
    var popular by mutableStateOf<List<AsmrWork>>(emptyList())
    var rated by mutableStateOf<List<AsmrWork>>(emptyList())
    var chineseRecentDirs by mutableStateOf<List<AlistEntry>>(emptyList())
    var loading by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var loaded by mutableStateOf(false)
}

@Composable
internal fun AsmrHomeScreen(
    listState: LazyListState,
    scrollBehavior: ScrollBehavior,
    subtitleOnlyDefault: Boolean,
    onWorkClick: (AsmrWork) -> Unit,
    onSelectDiscoverCategory: (AsmrDiscoverCategory) -> Unit,
    onOpenAlistDiscover: (String) -> Unit,
    onOpenAlistDir: (String) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as MeloxApplication }
    val feed = remember { AsmrHomeFeedState() }
    val scope = rememberCoroutineScope()
    var randomSeed by remember { mutableIntStateOf(Random.nextInt(1, 9999)) }
    var randomLoading by remember { mutableStateOf(false) }

    fun loadHome() {
        scope.launch {
            feed.loading = true
            feed.failed = false
            try {
                coroutineScope {
                    val subJob = async {
                        runCatching {
                            app.asmrApi.fetchWorks(
                                order = AsmrWorkOrder.CREATE_DATE,
                                page = 1,
                                pageSize = 12,
                                subtitleOnly = true,
                            ).works
                        }.getOrDefault(emptyList())
                    }
                    val popJob = async {
                        runCatching {
                            app.asmrApi.fetchWorks(
                                order = AsmrWorkOrder.DL_COUNT,
                                page = 1,
                                pageSize = 12,
                                subtitleOnly = subtitleOnlyDefault,
                            ).works
                        }.getOrDefault(emptyList())
                    }
                    val rateJob = async {
                        runCatching {
                            app.asmrApi.fetchWorks(
                                order = AsmrWorkOrder.RATING,
                                page = 1,
                                pageSize = 12,
                                subtitleOnly = subtitleOnlyDefault,
                            ).works
                        }.getOrDefault(emptyList())
                    }
                    val chineseJob = async {
                        runCatching {
                            val page = app.alistApi.listDir("/asmr/中文音声", page = 1, perPage = 100)
                            sortAlistEntries(page.entries.filter { it.isDir }, AlistSortOption.MODIFIED_DESC)
                                .take(8)
                        }.getOrDefault(emptyList())
                    }
                    val sub = subJob.await()
                    val pop = popJob.await()
                    val rate = rateJob.await()
                    val cn = chineseJob.await()
                    feed.subtitled = sub
                    feed.popular = pop
                    feed.rated = rate
                    feed.chineseRecentDirs = cn
                    if (sub.isEmpty() && pop.isEmpty() && rate.isEmpty() && cn.isEmpty()) {
                        feed.failed = true
                    } else {
                        feed.loaded = true
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                feed.failed = true
            } finally {
                feed.loading = false
            }
        }
    }

    LaunchedEffect(subtitleOnlyDefault) {
        if (!feed.loaded && !feed.loading) loadHome()
    }

    val subtitleIcon = remember { MiuixIcons.Symbol.Translate.toImageVector() }
    val roamIcon = remember { MiuixIcons.Symbol.SoundWave.toImageVector() }
    val latestIcon = remember { MiuixIcons.Symbol.Compass.toImageVector() }
    val popularIcon = remember { MiuixIcons.Symbol.TopDownloads.toImageVector() }
    val ratedIcon = remember { MiuixIcons.Symbol.Starred.toImageVector() }
    val heartIcon = remember { MiuixIcons.Symbol.FavoritesFill.toImageVector() }
    val folderIcon = remember { MiuixIcons.Symbol.Folder.toImageVector() }
    val refreshIcon = remember { MiuixIcons.Symbol.Refresh.toImageVector() }

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .scrollEndHaptic()
            .overScrollVertical(scrollBehavior = scrollBehavior)
            .nestedScroll(scrollBehavior.nestedScrollConnection),
        contentPadding = contentPadding.adjustPadding(
            top = { it + 8.dp },
            bottom = { it + 24.dp },
        ),
        overscrollEffect = null,
    ) {
        item(key = "asmr_hero", contentType = "hero") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AsmrHeroCard(
                    title = stringResource(R.string.asmr_home_hero_subtitled),
                    subtitle = stringResource(R.string.asmr_home_hero_subtitled_summary),
                    symbol = subtitleIcon,
                    loading = false,
                    onClick = { onSelectDiscoverCategory(AsmrDiscoverCategory.SUBTITLED) },
                    modifier = Modifier.weight(1f),
                )
                AsmrHeroCard(
                    title = stringResource(R.string.asmr_home_hero_chinese),
                    subtitle = stringResource(R.string.asmr_home_hero_chinese_summary),
                    symbol = folderIcon,
                    loading = false,
                    onClick = { onOpenAlistDiscover("/asmr/中文音声") },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        item(key = "asmr_quick_row", contentType = "quick") {
            val actions = listOf(
                Triple(stringResource(R.string.asmr_cat_chinese_gay), folderIcon) {
                    onOpenAlistDiscover("/asmr/中文音声")
                },
                Triple(stringResource(R.string.asmr_home_hero_random), roamIcon) {
                    if (!randomLoading) {
                        randomLoading = true
                        randomSeed = Random.nextInt(1, 99_999)
                        scope.launch {
                            try {
                                val pick = app.asmrApi.fetchWorks(
                                    order = AsmrWorkOrder.RANDOM,
                                    page = 1,
                                    pageSize = 6,
                                    subtitleOnly = subtitleOnlyDefault,
                                    seed = randomSeed,
                                ).works.firstOrNull()
                                if (pick != null) onWorkClick(pick)
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                            } finally {
                                randomLoading = false
                            }
                        }
                    }
                },
                Triple(stringResource(R.string.asmr_home_quick_latest), latestIcon) {
                    onSelectDiscoverCategory(AsmrDiscoverCategory.LATEST)
                },
                Triple(stringResource(R.string.asmr_home_quick_popular), popularIcon) {
                    onSelectDiscoverCategory(AsmrDiscoverCategory.POPULAR)
                },
                Triple(stringResource(R.string.asmr_home_quick_rated), ratedIcon) {
                    onSelectDiscoverCategory(AsmrDiscoverCategory.RATED)
                },
                Triple(stringResource(R.string.asmr_cat_sleep), heartIcon) {
                    onSelectDiscoverCategory(AsmrDiscoverCategory.SLEEP)
                },
                Triple(stringResource(R.string.asmr_home_quick_refresh), refreshIcon) {
                    loadHome()
                },
            )
            PageCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .padding(bottom = 14.dp),
                cornerRadius = CardDefaults.CornerRadius,
                insideMargin = PaddingValues(vertical = 12.dp),
            ) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(actions, key = { it.first }) { (label, icon, action) ->
                        val interactionSource = remember { MutableInteractionSource() }
                        Column(
                            modifier = Modifier
                                .width(68.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = null,
                                    onClick = action,
                                )
                                .padding(vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MiuixTheme.colorScheme.secondaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(22.dp),
                                    tint = MiuixTheme.colorScheme.primary,
                                )
                            }
                            Text(
                                text = label,
                                modifier = Modifier.padding(top = 6.dp),
                                style = MiuixTheme.textStyles.footnote1,
                                color = MiuixTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        when {
            feed.loading && !feed.loaded -> {
                item(key = "asmr_loading") {
                    PageCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 14.dp),
                        cornerRadius = CardDefaults.CornerRadius,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(88.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            InfiniteProgressIndicator(color = MiuixTheme.colorScheme.onSurface)
                        }
                    }
                }
            }

            feed.failed && !feed.loaded -> {
                item(key = "asmr_error") {
                    PageCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .padding(bottom = 14.dp),
                        cornerRadius = CardDefaults.CornerRadius,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 20.dp, vertical = 16.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.asmr_load_failed),
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            )
                        }
                        HomeEmptyActionRow(
                            label = stringResource(R.string.cloud_home_retry),
                            onClick = { loadHome() },
                        )
                    }
                }
            }

            else -> {
                if (feed.chineseRecentDirs.isNotEmpty()) {
                    item(key = "asmr_sec_cn_title") {
                        HomeSectionTitleText(
                            title = stringResource(R.string.asmr_home_section_chinese_recent),
                            trailingText = stringResource(R.string.cloud_home_view_all),
                            onTrailingClick = { onOpenAlistDiscover("/asmr/中文音声") },
                        )
                    }
                    item(key = "asmr_sec_cn_card") {
                        PageCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp)
                                .padding(bottom = 16.dp),
                        ) {
                            feed.chineseRecentDirs.forEach { dir ->
                                val date = formatAlistDate(dir.modified)
                                ArrowPreference(
                                    title = dir.name,
                                    summary = date.takeIf { it.isNotEmpty() }?.let { "更新于 $it" },
                                    startAction = {
                                        Icon(
                                            imageVector = folderIcon,
                                            contentDescription = null,
                                            modifier = Modifier.size(22.dp),
                                            tint = MiuixTheme.colorScheme.primary,
                                        )
                                    },
                                    onClick = { onOpenAlistDir(dir.path) },
                                )
                            }
                        }
                    }
                }
                if (feed.subtitled.isNotEmpty()) {
                    item(key = "asmr_sec_sub_title") {
                        HomeSectionTitleText(
                            title = stringResource(R.string.asmr_home_section_subtitled),
                            trailingText = stringResource(R.string.cloud_home_view_all),
                            onTrailingClick = { onSelectDiscoverCategory(AsmrDiscoverCategory.SUBTITLED) },
                        )
                    }
                    item(key = "asmr_sec_sub_row") {
                        AsmrWorkHorizontalRow(works = feed.subtitled, onWorkClick = onWorkClick)
                    }
                }
                if (feed.popular.isNotEmpty()) {
                    item(key = "asmr_sec_pop_title") {
                        HomeSectionTitleText(
                            title = stringResource(R.string.asmr_home_section_popular),
                            trailingText = stringResource(R.string.cloud_home_view_all),
                            onTrailingClick = { onSelectDiscoverCategory(AsmrDiscoverCategory.POPULAR) },
                        )
                    }
                    item(key = "asmr_sec_pop_row") {
                        AsmrWorkHorizontalRow(works = feed.popular, onWorkClick = onWorkClick)
                    }
                }
                if (feed.rated.isNotEmpty()) {
                    item(key = "asmr_sec_rate_title") {
                        HomeSectionTitleText(
                            title = stringResource(R.string.asmr_home_section_rated),
                            trailingText = stringResource(R.string.cloud_home_view_all),
                            onTrailingClick = { onSelectDiscoverCategory(AsmrDiscoverCategory.RATED) },
                        )
                    }
                    item(key = "asmr_sec_rate_row") {
                        AsmrWorkHorizontalRow(works = feed.rated, onWorkClick = onWorkClick)
                    }
                }
            }
        }
    }
}

@Composable
private fun AsmrHeroCard(
    title: String,
    subtitle: String,
    symbol: ImageVector,
    loading: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MiuixTheme.colorScheme
    PageCard(
        modifier = modifier,
        cornerRadius = CardDefaults.CornerRadius,
        insideMargin = PaddingValues(16.dp),
        colors = CardDefaults.defaultColors(color = colorScheme.surfaceContainer),
        pressFeedbackType = PressFeedbackType.Sink,
        showIndication = true,
        onClick = onClick,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (loading) {
                    InfiniteProgressIndicator(color = colorScheme.primary)
                } else {
                    Icon(
                        imageVector = symbol,
                        contentDescription = null,
                        modifier = Modifier.size(22.dp),
                        tint = colorScheme.primary,
                    )
                }
            }
            PreferenceArrow(
                contentDescription = null,
                tint = colorScheme.onSurfaceVariantSummary,
            )
        }
        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = title,
            style = MiuixTheme.textStyles.title4,
            fontWeight = FontWeight.SemiBold,
            color = colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = subtitle,
            modifier = Modifier.padding(top = 2.dp),
            style = MiuixTheme.textStyles.footnote1,
            color = colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AsmrWorkHorizontalRow(
    works: List<AsmrWork>,
    onWorkClick: (AsmrWork) -> Unit,
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(works, key = { it.id }) { work ->
            AsmrWorkCard(
                work = work,
                onClick = { onWorkClick(work) },
                modifier = Modifier.width(172.dp),
            )
        }
    }
}

@Composable
internal fun AsmrWorkCard(
    work: AsmrWork,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 14.dp,
) {
    val placeholderIcon = remember { MiuixIcons.Symbol.Music1.toImageVector() }
    PageCard(
        modifier = modifier,
        cornerRadius = CardDefaults.CornerRadius,
        insideMargin = PaddingValues(8.dp),
        pressFeedbackType = PressFeedbackType.Sink,
        onClick = onClick,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 3f)
                .clip(RoundedCornerShape(cornerRadius))
                .background(MiuixTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = placeholderIcon,
                contentDescription = null,
                modifier = Modifier.size(36.dp),
                tint = MiuixTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.3f),
            )
            AsmrWorkArtwork(
                workId = work.id,
                coverUrl = work.coverUrl,
                modifier = Modifier.fillMaxSize(),
                cornerRadius = cornerRadius,
            )
            if (work.hasSubtitle) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MiuixTheme.colorScheme.primary)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.asmr_subtitle_badge),
                        style = MiuixTheme.textStyles.footnote2,
                        color = MiuixTheme.colorScheme.onPrimary,
                        maxLines = 1,
                    )
                }
            }
        }
        Text(
            text = work.title,
            modifier = Modifier.padding(top = 8.dp),
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "${work.rjCode} · ${work.artistSummary.ifBlank { work.release }}",
            modifier = Modifier.padding(top = 3.dp),
            style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
