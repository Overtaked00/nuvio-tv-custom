package com.nuvio.tv.ui.screens.collection

import com.nuvio.tv.iguani.es
import com.nuvio.tv.iguani.serviceRowInAppLanguage
import com.nuvio.tv.ui.theme.NuvioTheme

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.size
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import com.nuvio.tv.ui.util.contentTextDirection
import com.nuvio.tv.ui.util.dpadRepeatThrottle
import com.nuvio.tv.ui.util.dpadVerticalFastScroll
import com.nuvio.tv.ui.util.localizedContentType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.withFrameNanos
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.Card
import androidx.tv.material3.CardDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Tab
import androidx.tv.material3.TabRow
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import com.nuvio.tv.domain.model.FolderViewMode
import com.nuvio.tv.domain.model.HomeLayout
import com.nuvio.tv.ui.components.CatalogRowSection
import com.nuvio.tv.ui.components.ContentCard
import com.nuvio.tv.ui.components.GridContentCard
import com.nuvio.tv.ui.components.LoadingIndicator
import com.nuvio.tv.R
import androidx.compose.ui.res.stringResource
import com.nuvio.tv.ui.components.PosterCardDefaults
import com.nuvio.tv.ui.components.PosterCardStyle
import com.nuvio.tv.ui.components.rememberPosterCardStyle
import com.nuvio.tv.ui.components.LocalCardDepthStyle
import com.nuvio.tv.ui.components.LocalLandscapePosterMode
import com.nuvio.tv.ui.components.nuvioCardDepth
import com.nuvio.tv.domain.model.CardDepthSurface
import com.nuvio.tv.ui.screens.home.ClassicFocusArtwork
import com.nuvio.tv.ui.screens.home.ClassicFocusGradientBackdrop
import com.nuvio.tv.ui.screens.home.ClassicHomeContent
import com.nuvio.tv.ui.screens.home.toClassicFocusArtwork
import com.nuvio.tv.ui.screens.home.ContinueWatchingItem
import com.nuvio.tv.ui.screens.home.GridHomeContent
import com.nuvio.tv.ui.screens.home.HeroBackdropState
import com.nuvio.tv.ui.screens.home.HomeScreenFocusState
import com.nuvio.tv.ui.screens.home.key
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.ui.screens.home.ModernHomeContent
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@OptIn(ExperimentalTvMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun FolderDetailScreen(
    viewModel: FolderDetailViewModel = hiltViewModel(),
    onNavigateToDetail: (String, String, String) -> Unit,
    onBack: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val rowsFocusState by viewModel.rowsFocusState.collectAsStateWithLifecycle()
    val followLayoutFocusState by viewModel.followLayoutFocusState.collectAsStateWithLifecycle()
    val tabFocusStates by viewModel.tabFocusStates.collectAsStateWithLifecycle()
    val folder = uiState.folder

    if (uiState.isLoading) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            LoadingIndicator()
        }
        return
    }

    if (folder == null) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(stringResource(R.string.folder_detail_not_found), color = NuvioTheme.colors.TextSecondary)
        }
        return
    }

    val isItemWatched: (MetaPreview) -> Boolean = remember(uiState.movieWatchedStatus) {
        { item -> uiState.movieWatchedStatus[com.nuvio.tv.ui.screens.home.homeItemStatusKey(item.id, item.apiType)] == true }
    }

    // Kept as State: reading the values here would recompose the whole folder screen on every
    // enrichment update.
    val enrichingItemId = viewModel.enrichingItemId.collectAsStateWithLifecycle()
    val enrichedPreviews = viewModel.enrichedPreviews.collectAsStateWithLifecycle()
    val failedEnrichmentIds = viewModel.failedEnrichmentIds.collectAsStateWithLifecycle()
    val trailerPreviewUrls by viewModel.trailerPreviewUrls.collectAsStateWithLifecycle()
    val trailerPreviewAudioUrls by viewModel.trailerPreviewAudioUrls.collectAsStateWithLifecycle()
    val scrollToTopTrigger by viewModel.scrollToTopTrigger.collectAsStateWithLifecycle()

    if (uiState.viewMode == FolderViewMode.FOLLOW_LAYOUT) {
        FollowLayoutContent(
            uiState = uiState,
            focusState = followLayoutFocusState,
            enrichingItemId = enrichingItemId,
            enrichedPreviews = enrichedPreviews,
            failedEnrichmentIds = failedEnrichmentIds,
            onNavigateToDetail = onNavigateToDetail,
            onLoadMoreCatalog = viewModel::loadMoreForCatalog,
            onSelectTab = viewModel::selectTab,
            onLoadMoreForSelectedTab = { viewModel.loadMoreItems(viewModel.uiState.value.selectedTabIndex) },
            onSaveFocusState = { vi, vo, rk, ikm, m, ma, ri, ii ->
                viewModel.saveFollowLayoutFocusState(vi, vo, rk, ikm, m, ma, ri, ii)
            },
            onItemFocus = viewModel::onItemFocused,
            onPreloadAdjacentItem = viewModel::preloadAdjacentItem,
            onCatalogItemLongPress = { item, addonBaseUrl ->
                viewModel.posterOptions.show(item, addonBaseUrl)
            },
            trailerPreviewUrls = trailerPreviewUrls,
            trailerPreviewAudioUrls = trailerPreviewAudioUrls,
            onRequestTrailerPreview = viewModel::requestTrailerPreview,
            onFocusedRowKeyChanged = viewModel::onFocusedRowChanged,
            scrollToTopTrigger = scrollToTopTrigger
        )
    } else {
        LaunchedEffect(folder.id) { com.nuvio.tv.iguani.Iguani.recordOpen(folder.id) }
        Box(modifier = Modifier.fillMaxSize().background(serviceBackground(folder.id) ?: androidx.compose.ui.graphics.Color.Transparent)) {
        if (folder.id.startsWith("svc-")) com.nuvio.tv.iguani.IguaniServiceBackground()
        val iguaniCwFocus = remember(folder.id) { mutableStateOf<ContinueWatchingItem?>(null) }
        IguaniCwBanner(iguaniCwFocus.value)
        androidx.compose.runtime.CompositionLocalProvider(LocalIguaniCwFocus provides iguaniCwFocus) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = NuvioTheme.spacing.xl)
        ) {
            when (uiState.viewMode) {
                FolderViewMode.TABBED_GRID -> TabbedGridContent(
                    scoutAction = viewModel.scoutSliceSaved?.let { saved ->
                        {
                            val isSaved by saved.collectAsStateWithLifecycle(false)
                            com.nuvio.tv.ui.scout.ScoutPageButton(
                                label = stringResource(if (isSaved) R.string.scout_saved_row else R.string.scout_save_row),
                                onClick = viewModel::toggleScoutSlice
                            )
                        }
                    },
                    uiState = uiState,
                    folder = folder,
                    tabFocusState = tabFocusStates[uiState.selectedTabIndex] ?: FolderDetailGridFocusState(),
                    onSelectTab = viewModel::selectTab,
                    onNavigateToDetail = onNavigateToDetail,
                    isItemWatched = isItemWatched,
                    onLoadMore = { viewModel.loadMoreItems(uiState.selectedTabIndex) },
                    onSaveFocusState = { verticalIndex, verticalOffset, focusedItemKey ->
                        viewModel.saveTabFocusState(
                            tabIndex = uiState.selectedTabIndex,
                            verticalScrollIndex = verticalIndex,
                            verticalScrollOffset = verticalOffset,
                            focusedItemKey = focusedItemKey
                        )
                    },
                    onItemLongPress = { item, addonBaseUrl ->
                        viewModel.posterOptions.show(item, addonBaseUrl)
                    }
                )
                FolderViewMode.ROWS -> {
                    // iGuani: one header and one pill bar that stay on screen. Moving across the pills
                    // switches the content below after a short pause (no click needed); Down goes into it.
                    var browsing by remember(folder.id) { mutableStateOf(true) }
                    // Once a pill has been used, the rows/grid below must not pull the highlight down
                    // to a show by themselves (that made Right on a pill drop onto a poster).
                    var pillUsed by remember(folder.id) { mutableStateOf(false) }
                    FolderHeader(folder = folder)
                    IguaniPillBar(
                        uiState = uiState,
                        folder = folder,
                        browsing = browsing,
                        onShowBrowse = { pillUsed = true; browsing = true },
                        onShowTab = { index -> pillUsed = true; viewModel.selectTab(index); browsing = false }
                    )
                    if (browsing) {
                        RowsContent(
                            folder = null,
                            brandFolderId = folder.id,
                            autoFocus = !pillUsed,
                            uiState = uiState,
                            focusState = rowsFocusState,
                            onNavigateToDetail = onNavigateToDetail,
                            isItemWatched = isItemWatched,
                            onLoadMoreCatalog = viewModel::loadMoreForCatalog,
                            onSaveFocusState = { vi, vo, rk, ikm, m, ma, ri, ii ->
                                viewModel.saveRowsFocusState(vi, vo, rk, ikm, m, ma, ri, ii)
                            },
                            onItemFocus = viewModel::onItemFocused,
                            onItemLongPress = { item, addonBaseUrl ->
                                viewModel.posterOptions.show(item, addonBaseUrl)
                            }
                        )
                    } else {
                        BackHandler { browsing = true }
                        TabbedGridContent(
                            uiState = uiState,
                            folder = folder,
                            showHeader = false,
                            autoFocus = !pillUsed,
                            tabFocusState = tabFocusStates[uiState.selectedTabIndex] ?: FolderDetailGridFocusState(),
                            onSelectTab = viewModel::selectTab,
                            onNavigateToDetail = onNavigateToDetail,
                            isItemWatched = isItemWatched,
                            onLoadMore = { viewModel.loadMoreItems(uiState.selectedTabIndex) },
                            onSaveFocusState = { verticalIndex, verticalOffset, focusedItemKey ->
                                viewModel.saveTabFocusState(
                                    tabIndex = uiState.selectedTabIndex,
                                    verticalScrollIndex = verticalIndex,
                                    verticalScrollOffset = verticalOffset,
                                    focusedItemKey = focusedItemKey
                                )
                            },
                            onItemLongPress = { item, addonBaseUrl ->
                                viewModel.posterOptions.show(item, addonBaseUrl)
                            }
                        )
                    }
                }
                FolderViewMode.FOLLOW_LAYOUT -> {} // handled above
            }
        }
        }
        }
    }

    val posterOptionsState by viewModel.posterOptions.state.collectAsStateWithLifecycle()
    com.nuvio.tv.ui.components.posteroptions.PosterOptionsHost(
        state = posterOptionsState,
        controller = viewModel.posterOptions,
        onNavigateToDetail = { id, type, addonBaseUrl ->
            onNavigateToDetail(id, type, addonBaseUrl)
        }
    )
}

/** Nuvio Custom: one fixed-size pill tab. Selected = filled with the service colour, focused = white ring. */
@Composable
private fun PillTabLabel(label: String, selected: Boolean, focused: Boolean, brand: androidx.compose.ui.graphics.Color?) {
    val accent = brand ?: NuvioTheme.colors.FocusRing
    val shape = RoundedCornerShape(50)
    Box(
        modifier = Modifier
            .width(190.dp)
            .height(46.dp)
            .clip(shape)
            .background(if (selected) accent else androidx.compose.ui.graphics.Color.Transparent)
            .border(
                width = 2.dp,
                color = when {
                    focused -> androidx.compose.ui.graphics.Color.White
                    selected -> accent
                    else -> androidx.compose.ui.graphics.Color.White.copy(alpha = 0.22f)
                },
                shape = shape
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected && accent.luminance() > 0.5f) androidx.compose.ui.graphics.Color.Black else androidx.compose.ui.graphics.Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 14.dp)
        )
    }
}

/** Nuvio Custom: page background per streaming service (Netflix near-black, Crunchyroll black, ...). */
private fun serviceBackground(folderId: String?): androidx.compose.ui.graphics.Color? = when (folderId) {
    "svc-netflix" -> androidx.compose.ui.graphics.Color(0xFF141414)
    "svc-crunchyroll", "svc-max", "svc-apple", "svc-peacock" -> androidx.compose.ui.graphics.Color(0xFF000000)
    "svc-disney" -> androidx.compose.ui.graphics.Color(0xFF1A1D29)
    "svc-prime" -> androidx.compose.ui.graphics.Color(0xFF0F171E)
    "svc-hulu" -> androidx.compose.ui.graphics.Color(0xFF0B0C0F)
    "svc-paramount" -> androidx.compose.ui.graphics.Color(0xFF0C1A3A)
    else -> null
}

private fun isContinueWatchingTab(label: String) = label.startsWith("Continue Watching", ignoreCase = true)

/** iGuani: Top 10 rows get big rank numbers and are never pills. */
internal fun isTopTenTab(label: String) = label.startsWith("Top 10", ignoreCase = true)

/**
 * iGuani: each row's own id. Several rows can come from ONE list filtered by genre (Kitsu Action /
 * Fantasy / Romance / Comedy); keyed by the list alone they shared one scroll position and focus memory,
 * so moving in one row moved the others too.
 */
private fun iguaniRowKey(row: com.nuvio.tv.domain.model.CatalogRow, tab: FolderTab): String = row.key() + "|" + tab.label

/** iGuani: a Top 10 row, recognised by its list id too (works even before the addon's names load). */
private fun FolderTab.isTopTen(): Boolean = isTopTenTab(label) ||
    ((source as? com.nuvio.tv.domain.model.AddonCatalogCollectionSource)?.catalogId?.contains("top10", ignoreCase = true) == true)

/** iGuani: at most this many category pills per service (the first category rows of the folder). */
private const val MAX_PILLS = 5

/** Nuvio Custom: brand colour for streaming-service pages (folder ids from the Streaming Services collection). */
private fun serviceBrandColor(folderId: String?): androidx.compose.ui.graphics.Color? = when (folderId) {
    "svc-netflix" -> androidx.compose.ui.graphics.Color(0xFFE50914)
    "svc-hulu" -> androidx.compose.ui.graphics.Color(0xFF1CE783)
    "svc-disney" -> androidx.compose.ui.graphics.Color(0xFF2F8BFF)
    "svc-max" -> androidx.compose.ui.graphics.Color(0xFF6E5BFF)
    "svc-prime" -> androidx.compose.ui.graphics.Color(0xFF1FA2FF)
    "svc-apple" -> androidx.compose.ui.graphics.Color(0xFFF5F5F7)
    "svc-paramount" -> androidx.compose.ui.graphics.Color(0xFF3D7BFF)
    "svc-crunchyroll" -> androidx.compose.ui.graphics.Color(0xFFF47521)
    "svc-peacock" -> androidx.compose.ui.graphics.Color(0xFFFFFFFF)
    else -> null
}

/** Nuvio Custom: short tab names ("Continue Watching · Netflix" -> "Continue Watching"). */
private fun customTabLabel(label: String): String = when {
    label.startsWith("Continue Watching", ignoreCase = true) -> "Continue Watching"
    label.startsWith("Current Season", ignoreCase = true) -> "This Season"
    label.startsWith("Upcoming Season", ignoreCase = true) -> "Next Season"
    label.contains(" · ") -> label.substringAfterLast(" · ").trim()       // "Popular Anime · Action" -> "Action"
    else -> label.substringBefore(" - ").trim().ifEmpty { label }
}

@Composable
private fun FolderHeader(folder: com.nuvio.tv.domain.model.CollectionFolder) {
    // iGuani: a streaming service shows only its clean logo (e.g. the red NETFLIX wordmark).
    if (!folder.titleLogoUrl.isNullOrBlank()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = NuvioTheme.spacing.xxxl, vertical = NuvioTheme.spacing.sm)
                .height(56.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            AsyncImage(
                model = folder.titleLogoUrl,
                contentDescription = folder.title,
                modifier = Modifier.height(56.dp).widthIn(max = 360.dp),
                contentScale = ContentScale.Fit,
                alignment = Alignment.CenterStart
            )
        }
        return
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = NuvioTheme.spacing.xxxl, vertical = NuvioTheme.spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
    ) {
        if (!folder.coverImageUrl.isNullOrBlank()) {
            val iconWidth: androidx.compose.ui.unit.Dp
            val iconHeight: androidx.compose.ui.unit.Dp
            when (folder.tileShape) {
                com.nuvio.tv.domain.model.PosterShape.POSTER -> { iconWidth = NuvioTheme.spacing.xxl; iconHeight = NuvioTheme.spacing.xxxl }
                com.nuvio.tv.domain.model.PosterShape.LANDSCAPE -> { iconWidth = 64.dp; iconHeight = 36.dp }
                com.nuvio.tv.domain.model.PosterShape.SQUARE -> { iconWidth = NuvioTheme.spacing.xxxl; iconHeight = NuvioTheme.spacing.xxxl }
            }
            AsyncImage(
                model = folder.coverImageUrl,
                contentDescription = null,
                modifier = Modifier
                    .width(iconWidth)
                    .height(iconHeight)
                    .clip(RoundedCornerShape(NuvioTheme.radii.sm)),
                contentScale = ContentScale.FillBounds
            )
        } else if (!folder.coverEmoji.isNullOrBlank()) {
            Text(
                text = folder.coverEmoji,
                style = MaterialTheme.typography.headlineLarge
            )
        }
        Text(
            text = folder.title,
            style = MaterialTheme.typography.headlineMedium.copy(
                textDirection = folder.title.contentTextDirection()
            ),
            color = NuvioTheme.colors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalTvMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun TabbedGridContent(
    uiState: FolderDetailUiState,
    folder: com.nuvio.tv.domain.model.CollectionFolder,
    tabFocusState: FolderDetailGridFocusState,
    onSelectTab: (Int) -> Unit,
    onNavigateToDetail: (String, String, String) -> Unit,
    onSaveFocusState: (Int, Int, String?) -> Unit,
    onLoadMore: () -> Unit = {},
    isItemWatched: (MetaPreview) -> Boolean = { false },
    onItemLongPress: (MetaPreview, String) -> Unit = { _, _ -> },
    scoutAction: (@Composable () -> Unit)? = null,
    onBrowse: (() -> Unit)? = null,
    showHeader: Boolean = true,
    autoFocus: Boolean = true
) {
    val tabFocusRequesters = remember(uiState.tabs.size) { uiState.tabs.indices.map { FocusRequester() } }
    val browseOffset = if (onBrowse != null) 1 else 0
    val brand = serviceBrandColor(folder.id)
    var gridHasFocus by remember { mutableStateOf(false) }
    var gridScrollToTopTrigger by remember { mutableIntStateOf(0) }

    // Grid Back: focus on grid -> move focus to active tab (grid stays scrolled).
    BackHandler(enabled = showHeader && gridHasFocus && uiState.tabs.size > 1) {
        tabFocusRequesters.getOrNull(uiState.selectedTabIndex)?.let { runCatching { it.requestFocus() } }
    }

    if (showHeader) {
    FolderHeader(folder = folder)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = NuvioTheme.spacing.xxxl, vertical = NuvioTheme.spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        scoutAction?.invoke()

        if (uiState.tabs.size > 1 || onBrowse != null) {
            TabRow(
                selectedTabIndex = uiState.selectedTabIndex + browseOffset,
                indicator = { _, _ -> },
                modifier = Modifier
                    .focusRestorer {
                        tabFocusRequesters.getOrNull(uiState.selectedTabIndex) ?: FocusRequester.Default
                    }
            ) {
                if (onBrowse != null) {
                    var browseFocused by remember { mutableStateOf(false) }
                    Tab(
                        selected = false, onFocus = {}, onClick = { onBrowse() },
                        modifier = Modifier.onFocusChanged { browseFocused = it.isFocused }.padding(end = 10.dp)
                    ) { PillTabLabel(es("Browse", "Explorar"), selected = false, focused = browseFocused, brand = brand) }
                }
                val pillIndexes = uiState.tabs.withIndex()
                    .filter { (_, t) -> t.isAllTab || (!isContinueWatchingTab(t.label) && !t.isTopTen()) }
                    .map { it.index }.let { if (onBrowse != null) it.take(MAX_PILLS) else it }.toSet()
                uiState.tabs.forEachIndexed { index, tab ->
                    if (index !in pillIndexes) return@forEachIndexed
                    var pillFocused by remember { mutableStateOf(false) }
                    Tab(
                        selected = index == uiState.selectedTabIndex,
                        onFocus = { onSelectTab(index) },
                        onClick = {
                            onSelectTab(index)
                            gridScrollToTopTrigger++
                        },
                        modifier = (if (index < tabFocusRequesters.size) {
                            Modifier.focusRequester(tabFocusRequesters[index])
                        } else Modifier).onFocusChanged { pillFocused = it.isFocused }.padding(end = 10.dp)
                    ) {
                        PillTabLabel(
                            label = if (tab.isAllTab) stringResource(R.string.collections_tab_all) else customTabLabel(tab.label).serviceRowInAppLanguage(),
                            selected = index == uiState.selectedTabIndex,
                            focused = pillFocused,
                            brand = brand
                        )
                    }
                }
            }
        }
    }

    }

    val currentTab = uiState.tabs.getOrNull(uiState.selectedTabIndex)
    if (currentTab == null) return

    when {
        currentTab.isLoading -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingIndicator()
            }
        }
        currentTab.error != null -> {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = currentTab.error,
                    color = NuvioTheme.colors.TextSecondary
                )
            }
        }
        currentTab.catalogRow != null -> {
            val items = currentTab.catalogRow.items
            val posterCardStyle = rememberPosterCardStyle(uiState.posterCardWidthDp, uiState.posterCardCornerRadiusDp)
            val itemFocusRequesters = remember(uiState.selectedTabIndex) { mutableMapOf<String, FocusRequester>() }
            var lastFocusedItemKey by remember(
                uiState.selectedTabIndex,
                tabFocusState.focusedItemKey
            ) {
                mutableStateOf(tabFocusState.focusedItemKey)
            }
            val gridState = rememberLazyGridState(
                initialFirstVisibleItemIndex = tabFocusState.verticalScrollIndex,
                initialFirstVisibleItemScrollOffset = tabFocusState.verticalScrollOffset
            )

            // Scroll grid to top when OK is pressed on a tab or tab changes
            LaunchedEffect(gridScrollToTopTrigger, uiState.selectedTabIndex) {
                if (gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0) {
                    gridState.scrollToItem(0, 0)
                }
            }

            DisposableEffect(Unit) {
                onDispose {
                    onSaveFocusState(
                        gridState.firstVisibleItemIndex,
                        gridState.firstVisibleItemScrollOffset,
                        lastFocusedItemKey
                    )
                }
            }

            LaunchedEffect(tabFocusState.verticalScrollIndex, tabFocusState.verticalScrollOffset) {
                val targetIndex = tabFocusState.verticalScrollIndex
                val targetOffset = tabFocusState.verticalScrollOffset
                if (gridState.firstVisibleItemIndex == targetIndex &&
                    gridState.firstVisibleItemScrollOffset == targetOffset
                ) {
                    return@LaunchedEffect
                }
                if (targetIndex > 0 || targetOffset > 0) {
                    gridState.scrollToItem(targetIndex, targetOffset)
                }
            }

            LaunchedEffect(items, tabFocusState.hasSavedFocus, tabFocusState.focusedItemKey) {
                if (!autoFocus) return@LaunchedEffect
                val targetKey = tabFocusState.focusedItemKey ?: return@LaunchedEffect
                if (!tabFocusState.hasSavedFocus) return@LaunchedEffect
                val requester = itemFocusRequesters[targetKey] ?: return@LaunchedEffect
                repeat(2) { withFrameNanos { } }
                if (runCatching { requester.requestFocus() }.isSuccess) {
                    lastFocusedItemKey = targetKey
                }
            }

            val catalogRow = currentTab.catalogRow
            LaunchedEffect(gridState, items.size) {
                snapshotFlow {
                    val lastVisible = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                    val total = gridState.layoutInfo.totalItemsCount
                    lastVisible to total
                }
                    .distinctUntilChanged()
                    .collect { (lastVisible, total) ->
                        if (total > 0 && lastVisible >= total - 10) {
                            if (catalogRow != null && catalogRow.hasMore && !catalogRow.isLoading) {
                                onLoadMore()
                            }
                        }
                    }
            }

            val globalLandscape = LocalLandscapePosterMode.current
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = if (globalLandscape) posterCardStyle.height else posterCardStyle.width),
                modifier = Modifier
                    .fillMaxSize()
                    .onFocusChanged { gridHasFocus = it.hasFocus }
                    .focusRestorer {
                        lastFocusedItemKey?.let { itemFocusRequesters[it] } ?: FocusRequester.Default
                    }
                    .dpadRepeatThrottle(),
                contentPadding = PaddingValues(
                    start = NuvioTheme.spacing.xxxl,
                    end = NuvioTheme.spacing.xxxl,
                    top = NuvioTheme.spacing.lg,
                    bottom = NuvioTheme.spacing.xxxl
                ),
                horizontalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg),
                verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.lg)
            ) {
                itemsIndexed(
                    items = items,
                    key = { index, item -> "${item.id}_$index" }
                ) { index, item ->
                    val itemKey = "${item.id}_$index"
                    val focusReq = itemFocusRequesters.getOrPut(itemKey) { FocusRequester() }
                    GridContentCard(
                        item = item,
                        posterCardStyle = posterCardStyle,
                        focusRequester = focusReq,
                        isWatched = isItemWatched(item),
                        showReleaseInfo = true,
                        onFocused = { lastFocusedItemKey = itemKey },
                        onClick = {
                            HeroBackdropState.update(item.backdropUrl)
                            onNavigateToDetail(
                                item.id,
                                item.apiType,
                                currentTab.catalogRow.addonBaseUrl
                            )
                        },
                        onLongPress = {
                            lastFocusedItemKey = itemKey
                            onItemLongPress(item, currentTab.catalogRow.addonBaseUrl)
                        }
                    )
                }
                if (catalogRow != null && catalogRow.isLoading) {
                    item(
                        key = "loading_more"
                    ) {
                        val cardShape = RoundedCornerShape(posterCardStyle.cornerRadius)
                        val cardDepthStyle = LocalCardDepthStyle.current
                        val globalLandscape = LocalLandscapePosterMode.current
                        val loadingCardHeight = if (globalLandscape) {
                            posterCardStyle.width / com.nuvio.tv.domain.model.PosterShape.LANDSCAPE.aspectRatio()
                        } else {
                            posterCardStyle.width * 1.5f
                        }
                        Column(
                            modifier = Modifier.width(posterCardStyle.width)
                        ) {
                            Card(
                                onClick = {},
                                modifier = Modifier
                                    .width(posterCardStyle.width)
                                    .height(loadingCardHeight)
                                    .clearAndSetSemantics {}
                                    .focusProperties { canFocus = false },
                                shape = CardDefaults.shape(shape = cardShape),
                                colors = CardDefaults.colors(
                                    containerColor = NuvioTheme.colors.BackgroundCard,
                                    focusedContainerColor = NuvioTheme.colors.BackgroundCard
                                )
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(cardShape)
                                        .nuvioCardDepth(
                                            shape = cardShape,
                                            surface = CardDepthSurface.POSTERS,
                                            style = cardDepthStyle
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    LoadingIndicator()
                                }
                            }
                            // Reserve space for title + release date to match ContentCard height
                            Spacer(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = NuvioTheme.spacing.sm)
                                    .height(
                                        MaterialTheme.typography.titleMedium.lineHeight.value.dp +
                                            MaterialTheme.typography.labelMedium.lineHeight.value.dp
                                    )
                            )
                        }
                    }
                }
            }
        }
    }
}

/** iGuani: Home's Continue Watching (progress, resume) handed to service pages; their "cw-…" rows show it Home-style. */
class IguaniContinueWatching(
    val items: List<ContinueWatchingItem>,
    val onResume: (ContinueWatchingItem) -> Unit,
    val onStartOver: (ContinueWatchingItem) -> Unit = onResume,
    /** null hides the option (Home's view model not reachable). */
    val onRemove: ((ContinueWatchingItem) -> Unit)? = null,
    val onMarkWatched: ((ContinueWatchingItem) -> Unit)? = null,
)

fun ContinueWatchingItem.iguaniCwContentId(): String = when (this) {
    is ContinueWatchingItem.InProgress -> progress.contentId
    is ContinueWatchingItem.NextUp -> info.contentId
}
val LocalIguaniContinueWatching = androidx.compose.runtime.staticCompositionLocalOf<IguaniContinueWatching?> { null }

/** iGuani: the Continue Watching item highlighted on a service page (drives the big banner); null otherwise. */
val LocalIguaniCwFocus = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.runtime.MutableState<ContinueWatchingItem?>?> { null }

/** Big banner behind the top of a service page while a Continue Watching card is highlighted. */
@Composable
private fun IguaniCwBanner(item: ContinueWatchingItem?) {
    androidx.compose.animation.Crossfade(targetState = item, animationSpec = androidx.compose.animation.core.tween(350), label = "cwBanner") { it ->
        if (it == null) return@Crossfade
        val backdrop: String?; val logo: String?; val name: String; val sub: String
        when (it) {
            is ContinueWatchingItem.InProgress -> {
                val p = it.progress
                backdrop = p.backdrop; logo = p.logo; name = p.name
                val leftMin = ((p.duration - p.position).coerceAtLeast(0L) / 60_000L).toInt()
                val left = if (p.duration > 0) (if (leftMin >= 60) "${leftMin / 60}h ${leftMin % 60}m left" else "${leftMin}m left") else ""
                val ep = if (p.season != null && p.episode != null) "S${p.season} E${p.episode}" else ""
                sub = listOf(ep, left).filter { s -> s.isNotBlank() }.joinToString(" · ")
            }
            is ContinueWatchingItem.NextUp -> {
                val n = it.info
                backdrop = n.backdrop; logo = n.logo; name = n.name
                sub = "Next: S${n.season} E${n.episode}"
            }
        }
        Box(modifier = Modifier.fillMaxWidth().height(620.dp)) {
            if (backdrop != null) {
                AsyncImage(model = backdrop, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize())
            }
            // keep the service logo and pills readable on the left, and fade into the page at the bottom
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.horizontalGradient(
                0f to androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.85f), 0.45f to androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.35f),
                1f to androidx.compose.ui.graphics.Color.Transparent)))
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(
                0.55f to androidx.compose.ui.graphics.Color.Transparent, 1f to androidx.compose.ui.graphics.Color.Black)))
            Column(modifier = Modifier.align(Alignment.TopEnd).padding(top = 48.dp, end = 64.dp).width(520.dp),
                horizontalAlignment = Alignment.End) {
                if (logo != null) {
                    AsyncImage(model = logo, contentDescription = name, contentScale = ContentScale.Fit,
                        modifier = Modifier.height(110.dp).fillMaxWidth())
                } else {
                    Text(text = name, style = MaterialTheme.typography.headlineMedium, color = NuvioTheme.colors.TextPrimary)
                }
                if (sub.isNotBlank()) {
                    Text(text = sub, style = MaterialTheme.typography.titleMedium, color = NuvioTheme.colors.TextPrimary,
                        modifier = Modifier.padding(top = 10.dp))
                }
            }
        }
    }
}

private fun ContinueWatchingItem.iguaniContentId(): String = when (this) {
    is ContinueWatchingItem.InProgress -> progress.contentId
    is ContinueWatchingItem.NextUp -> info.contentId
}

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun RowsContent(
    folder: com.nuvio.tv.domain.model.CollectionFolder? = null,
    brandFolderId: String? = folder?.id,
    autoFocus: Boolean = true,
    onOpenTab: ((Int) -> Unit)? = null,
    uiState: FolderDetailUiState,
    focusState: HomeScreenFocusState,
    onNavigateToDetail: (String, String, String) -> Unit,
    onLoadMoreCatalog: (String, String, String) -> Unit = { _, _, _ -> },
    onSaveFocusState: (Int, Int, String?, Map<String, String>, Map<String, Int>, Map<String, String>, Int, Int) -> Unit,
    isItemWatched: (MetaPreview) -> Boolean = { false },
    onItemFocus: (MetaPreview) -> Unit = {},
    onItemLongPress: (MetaPreview, String) -> Unit = { _, _ -> },
    posterCardStyle: PosterCardStyle = PosterCardDefaults.Style,
    focusedPosterBackdropExpandEnabled: Boolean = false,
    focusedPosterBackdropExpandDelaySeconds: Int = 3,
    focusedPosterBackdropTrailerEnabled: Boolean = false,
    focusedPosterBackdropTrailerMuted: Boolean = true,
    trailerPreviewUrls: Map<String, String> = emptyMap(),
    trailerPreviewAudioUrls: Map<String, String> = emptyMap()
) {
    val iguaniCw = LocalIguaniContinueWatching.current
    val sourceTabs = uiState.tabs.filter { tab ->
        if (tab.isAllTab) return@filter false
        // Hide sources that returned zero results after loading completed
        if (!tab.isLoading && tab.error == null &&
            tab.catalogRow != null && tab.catalogRow.items.isEmpty()
        ) return@filter false
        true
    }
    
    // Nested prefetch: pre-compose cards in nested LazyRows to prevent frame spikes
    val nestedPrefetchStrategy = remember { LazyListPrefetchStrategy(nestedPrefetchItemCount = 2) }
    
    val columnListState = rememberLazyListState(
        initialFirstVisibleItemIndex = focusState.verticalScrollIndex,
        initialFirstVisibleItemScrollOffset = focusState.verticalScrollOffset,
        prefetchStrategy = nestedPrefetchStrategy
    )
    val rowStates = remember { mutableMapOf<String, LazyListState>() }
    val rowFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    val rowEntryFocusRequesters = remember { mutableMapOf<String, FocusRequester>() }
    val rowFocusedItemIndex = remember { mutableMapOf<String, Int>() }
    val focusedItemByRow = remember { mutableStateMapOf<String, Int>() }
    val currentFocusedRowKey = remember { mutableStateOf(focusState.focusedRowKey) }
    val folderScope = rememberCoroutineScope()

    // Improved Back: scroll to first item in row before exiting collection
    BackHandler(enabled = run {
        val rowKey = currentFocusedRowKey.value ?: return@run false
        val itemIndex = focusedItemByRow[rowKey] ?: rowFocusedItemIndex[rowKey] ?: 0
        itemIndex > 0
    }) {
        val rowKey = currentFocusedRowKey.value ?: return@BackHandler
        val listState = rowStates[rowKey]
        rowFocusedItemIndex[rowKey] = 0
        focusedItemByRow[rowKey] = 0
        folderScope.launch {
            listState?.scrollToItem(0, 0)
            rowFocusRequesters[rowKey]?.let { runCatching { it.requestFocus() } }
        }
    }

    // Keep a stable ref to the latest sourceTabs so DisposableEffect.onDispose
    // (which captures its closure only once) can read the most recent data.
    val currentSourceTabs by rememberUpdatedState(sourceTabs)

    DisposableEffect(Unit) {
        onDispose {
            val focusedRowKey = currentFocusedRowKey.value
            val itemKeys = mutableMapOf<String, String>()
            currentSourceTabs.forEach { tab ->
                val row = tab.catalogRow
                if (row != null) {
                    val rowKey = iguaniRowKey(row, tab)
                    val focusedIdx = rowFocusedItemIndex[rowKey] ?: 0
                    val itemId = row.items.getOrNull(focusedIdx)?.id ?: ""
                    itemKeys[rowKey] = itemId
                }
            }

            onSaveFocusState(
                columnListState.firstVisibleItemIndex,
                columnListState.firstVisibleItemScrollOffset,
                focusedRowKey,
                itemKeys,
                rowStates.mapValues { it.value.firstVisibleItemIndex },
                emptyMap(), // rows here are restored by index
                -1, // rowIndex
                rowFocusedItemIndex[focusedRowKey] ?: 0 // itemIndex — positional fallback
            )
        }
    }

    LaunchedEffect(focusState.hasSavedFocus) {
        if (focusState.hasSavedFocus && focusedItemByRow.isEmpty()) {
            val savedRowKey = focusState.focusedRowKey
            if (savedRowKey != null) {
                val savedItemKey = focusState.focusedItemKeyByRow[savedRowKey]
                sourceTabs.forEach { tab ->
                    val row = tab.catalogRow
                    if (row != null) {
                        val rowKey = iguaniRowKey(row, tab)
                        if (rowKey == savedRowKey) {
                            val itemIdx = if (savedItemKey != null) {
                                row.items.indexOfFirst { it.id == savedItemKey }.coerceAtLeast(0)
                            } else 0
                            focusedItemByRow[savedRowKey] = itemIdx
                            rowFocusedItemIndex[savedRowKey] = itemIdx
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(focusState.verticalScrollIndex, focusState.verticalScrollOffset) {
        val targetIndex = focusState.verticalScrollIndex
        val targetOffset = focusState.verticalScrollOffset
        if (columnListState.firstVisibleItemIndex == targetIndex &&
            columnListState.firstVisibleItemScrollOffset == targetOffset
        ) {
            return@LaunchedEffect
        }
        if (targetIndex > 0 || targetOffset > 0) {
            columnListState.scrollToItem(targetIndex, targetOffset)
        }
    }

    val loadMoreLabel = stringResource(R.string.action_load_more)

    // Nuvio Custom: folder header with a tab bar. "Browse" (these rows) is selected; another tab
    // opens that category as a grid (onOpenTab). Without onOpenTab a tab scrolls to its row.
    if (folder != null) {
        FolderHeader(folder = folder)
        if (sourceTabs.isNotEmpty()) {
            val brand = serviceBrandColor(folder.id)
            TabRow(
                selectedTabIndex = 0,
                indicator = { _, _ -> },
                modifier = Modifier.padding(horizontal = NuvioTheme.spacing.xxxl, vertical = NuvioTheme.spacing.xs)
            ) {
                var browseFocused by remember { mutableStateOf(false) }
                Tab(
                    selected = true, onFocus = {}, onClick = {},
                    modifier = Modifier.onFocusChanged { browseFocused = it.isFocused }.padding(end = 10.dp)
                ) { PillTabLabel(es("Browse", "Explorar"), selected = true, focused = browseFocused, brand = brand) }
                val pillTabs = sourceTabs.filter { !isContinueWatchingTab(it.label) && !it.isTopTen() }.take(MAX_PILLS)
                sourceTabs.forEachIndexed { index, tab ->
                    if (tab !in pillTabs) return@forEachIndexed
                    var pillFocused by remember { mutableStateOf(false) }
                    Tab(
                        selected = false,
                        onFocus = {},
                        onClick = {
                            val open = onOpenTab
                            if (open != null) {
                                open(uiState.tabs.indexOf(tab).coerceAtLeast(0))
                            } else {
                                folderScope.launch { columnListState.animateScrollToItem(index) }
                            }
                        },
                        modifier = Modifier.onFocusChanged { pillFocused = it.isFocused }.padding(end = 10.dp)
                    ) {
                        PillTabLabel(customTabLabel(tab.label).serviceRowInAppLanguage(), selected = false, focused = pillFocused, brand = brand)
                    }
                }
            }
        }
    }

    LazyColumn(
        state = columnListState,
        modifier = Modifier
            .fillMaxSize()
            .focusRestorer()
            .dpadVerticalFastScroll(
                scrollableState = columnListState,
                resolveVerticalLanding = { sign ->
                    // Pick the item at the leading edge and map to its FocusRequester
                    val layoutInfo = columnListState.layoutInfo
                    val visibleItems = layoutInfo.visibleItemsInfo
                    val lastIdx = layoutInfo.totalItemsCount - 1
                    val viewportEnd = layoutInfo.viewportEndOffset
                    val lastItemAtBottom = lastIdx >= 0 &&
                        visibleItems.lastOrNull { it.index == lastIdx }?.let {
                            it.offset + it.size <= viewportEnd
                        } == true
                    val upwardTopItem = if (sign < 0) {
                        visibleItems.firstOrNull()?.takeIf {
                            it.offset > -it.size / 2
                        }
                    } else null
                    val target = when {
                        lastItemAtBottom -> visibleItems.lastOrNull { it.index == lastIdx }
                        upwardTopItem != null -> upwardTopItem
                        else ->
                            visibleItems.firstOrNull { it.offset >= 0 }
                                ?: visibleItems.firstOrNull()
                    }
                    fun requesterForKey(k: String?): FocusRequester? = when {
                        k == null -> null
                        rowEntryFocusRequesters.containsKey(k) -> rowEntryFocusRequesters[k]
                        else -> {
                            val baseKey = k.substringBeforeLast('_')
                            rowEntryFocusRequesters[baseKey]
                        }
                    }
                    val requester = if (target == null) null
                    else requesterForKey(target.key as? String)
                        ?: visibleItems.firstNotNullOfOrNull { requesterForKey(it.key as? String) }

                    requester?.let { req ->
                        folderScope.launch {
                            repeat(6) {
                                val ok = runCatching { req.requestFocus(); true }
                                    .getOrDefault(false)
                                if (ok) return@launch
                                withFrameNanos { }
                            }
                        }
                    }
                    null
                },
            ),
        contentPadding = PaddingValues(top = NuvioTheme.spacing.lg, bottom = NuvioTheme.spacing.xxxl),
        verticalArrangement = Arrangement.spacedBy(NuvioTheme.spacing.xxl)
    ) {
        sourceTabs.forEachIndexed { index, tab ->
            // Compute rowKey early so we can use it as item key for focus restoration
            val catalogRow = tab.catalogRow
            val rowKey = if (catalogRow != null) {
                iguaniRowKey(catalogRow, tab)
            } else {
                "row_${index}_${tab.label}"
            }
            item(key = "${rowKey}_$index") {
                val folderContext = LocalContext.current
                val localizedTypeLabel = remember(tab.rawType, folderContext) {
                    localizedContentType(folderContext, tab.rawType)
                }
                val rowTitle = remember(tab.label, localizedTypeLabel, uiState.catalogTypeSuffixEnabled) {
                    if (uiState.catalogTypeSuffixEnabled && tab.label != tab.typeLabel && localizedTypeLabel.isNotEmpty()) {
                        "${tab.label.serviceRowInAppLanguage()} - $localizedTypeLabel"
                    } else {
                        tab.label.serviceRowInAppLanguage()
                    }
                }
                val globalLandscape = LocalLandscapePosterMode.current
                val containerHeight = if (globalLandscape) {
                    posterCardStyle.width / com.nuvio.tv.domain.model.PosterShape.LANDSCAPE.aspectRatio()
                } else {
                    posterCardStyle.height
                }
                when {
                    tab.isLoading -> {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = rowTitle,
                                style = MaterialTheme.typography.headlineSmall,
                                color = NuvioTheme.colors.TextPrimary,
                                modifier = Modifier.padding(start = NuvioTheme.spacing.xxxl, end = NuvioTheme.spacing.xxxl, bottom = NuvioTheme.spacing.md)
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(containerHeight),
                                contentAlignment = Alignment.Center
                            ) {
                                LoadingIndicator()
                            }
                        }
                    }
                    tab.error != null -> {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = rowTitle,
                                style = MaterialTheme.typography.headlineSmall,
                                color = NuvioTheme.colors.TextPrimary,
                                modifier = Modifier.padding(start = NuvioTheme.spacing.xxxl, end = NuvioTheme.spacing.xxxl, bottom = NuvioTheme.spacing.md)
                            )
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(containerHeight),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(text = tab.error, color = NuvioTheme.colors.TextSecondary)
                            }
                        }
                    }
                    catalogRow != null && catalogRow.catalogId.startsWith("cw-") && iguaniCw != null -> {
                        // Same wide cards as Home (picture, progress bar, time left, one press resumes); the addon
                        // only decides which service each title belongs to.
                        val ids = catalogRow.items.map { it.id }.toSet()
                        val mine = remember(iguaniCw.items, ids) { iguaniCw.items.filter { it.iguaniContentId() in ids } }
                        val cwFocus = LocalIguaniCwFocus.current
                        // the big banner shows the highlighted card; leaving the row puts the page back as it was
                        Box(modifier = Modifier.onFocusChanged { f -> if (!f.hasFocus) cwFocus?.value = null }) {
                        com.nuvio.tv.ui.components.ContinueWatchingSection(
                            items = mine,
                            onItemFocused = { idx -> cwFocus?.value = mine.getOrNull(idx) },
                            title = es("Continue Watching", "Seguir viendo"),
                            onItemClick = iguaniCw.onResume,
                            onDetailsClick = { item ->
                                when (item) {
                                    is ContinueWatchingItem.InProgress -> onNavigateToDetail(item.progress.contentId, item.progress.contentType, "")
                                    is ContinueWatchingItem.NextUp -> onNavigateToDetail(item.info.contentId, item.info.contentType, "")
                                }
                            },
                            onRemoveItem = iguaniCw.onRemove ?: {},
                            showRemove = iguaniCw.onRemove != null,
                            onStartFromBeginning = iguaniCw.onStartOver,
                            onMarkWatched = iguaniCw.onMarkWatched,
                            entryFocusRequester = rowEntryFocusRequesters.getOrPut(rowKey) { FocusRequester() },
                        )
                        }
                    }
                    catalogRow != null && tab.isTopTen() -> {
                        TopTenRow(
                            title = when {
                                isTopTenTab(tab.label) -> tab.label
                                isTopTenTab(catalogRow.catalogName) -> catalogRow.catalogName
                                catalogRow.catalogId == "anime-top10" -> "Top 10 Trending Anime"
                                catalogRow.catalogId == "anime-top10-movies" -> "Top 10 Trending Anime Movies"
                                catalogRow.catalogId.contains("movie", ignoreCase = true) -> "Top 10 Movies"
                                else -> "Top 10 Shows"
                            }.serviceRowInAppLanguage(),
                            catalogRow = catalogRow,
                            brand = serviceBrandColor(brandFolderId) ?: NuvioTheme.colors.FocusRing,
                            entryFocusRequester = rowEntryFocusRequesters.getOrPut(rowKey) { FocusRequester() },
                            onItemFocused = { itemIndex ->
                                currentFocusedRowKey.value = rowKey
                                rowFocusedItemIndex[rowKey] = itemIndex
                            },
                            onItemClick = onNavigateToDetail,
                            onItemLongPress = onItemLongPress
                        )
                    }
                    catalogRow != null -> {
                        val listState = rowStates.getOrPut(rowKey) {
                            LazyListState(
                                firstVisibleItemIndex = focusState.catalogRowScrollStates[rowKey] ?: 0
                            )
                        }
                        val rowFocusRequester = rowFocusRequesters.getOrPut(rowKey) { FocusRequester() }
                        CatalogRowSection(
                            // iGuani: genre rows are titled by their genre ("Action"), not the list's name
                            catalogRow = (if (tab.label.contains(" · ") && !tab.label.startsWith("Current Season") &&
                                !tab.label.startsWith("Upcoming Season")) catalogRow.copy(catalogName = customTabLabel(tab.label)) else catalogRow)
                                .let { it.copy(catalogName = it.catalogName.serviceRowInAppLanguage()) },
                            onItemClick = onNavigateToDetail,
                            onItemLongPress = onItemLongPress,
                            posterCardStyle = posterCardStyle,
                            focusedPosterBackdropExpandEnabled = focusedPosterBackdropExpandEnabled,
                            focusedPosterBackdropExpandDelaySeconds = focusedPosterBackdropExpandDelaySeconds,
                            focusedPosterBackdropTrailerEnabled = focusedPosterBackdropTrailerEnabled,
                            focusedPosterBackdropTrailerMuted = focusedPosterBackdropTrailerMuted,
                            trailerPreviewUrls = trailerPreviewUrls,
                            trailerPreviewAudioUrls = trailerPreviewAudioUrls,
                            onSeeAll = {
                                onLoadMoreCatalog(
                                    catalogRow.catalogId,
                                    catalogRow.addonId,
                                    catalogRow.apiType
                                )
                            },
                            showSeeAll = catalogRow.hasMore && !catalogRow.isLoading,
                            seeAllLabel = loadMoreLabel,
                            showPosterLabels = true,
                            showAddonName = false,
                            showCatalogTypeSuffix = uiState.catalogTypeSuffixEnabled,
                            isItemWatched = isItemWatched,
                            onItemFocus = onItemFocus,
                            listState = listState,
                            rowFocusRequester = rowFocusRequester,
                            entryFocusRequester = rowEntryFocusRequesters.getOrPut(rowKey) { FocusRequester() },
                            enableRowFocusRestorer = true,
                            focusedItemIndex = when {
                                !autoFocus -> -1
                                focusState.hasSavedFocus && focusState.focusedRowKey == rowKey ->
                                    focusState.focusedItemIndex
                                !focusState.hasSavedFocus && index == 0 -> 0
                                else -> -1
                            },
                            restorerFocusedIndex = rowFocusedItemIndex[rowKey]
                                ?: if (focusState.hasSavedFocus && focusState.focusedRowKey == rowKey) focusState.focusedItemIndex else -1,
                            onItemFocused = { itemIndex ->
                                currentFocusedRowKey.value = rowKey
                                rowFocusedItemIndex[rowKey] = itemIndex
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FollowLayoutContent(
    uiState: FolderDetailUiState,
    focusState: HomeScreenFocusState,
    enrichingItemId: State<String?>,
    enrichedPreviews: State<Map<String, MetaPreview>>,
    failedEnrichmentIds: State<Set<String>>,
    onNavigateToDetail: (String, String, String) -> Unit,
    onLoadMoreCatalog: (String, String, String) -> Unit = { _, _, _ -> },
    onSelectTab: (Int) -> Unit = {},
    onLoadMoreForSelectedTab: () -> Unit = {},
    onSaveFocusState: (Int, Int, String?, Map<String, String>, Map<String, Int>, Map<String, String>, Int, Int) -> Unit,
    onItemFocus: (MetaPreview) -> Unit = {},
    onPreloadAdjacentItem: (MetaPreview) -> Unit = {},
    onCatalogItemLongPress: (MetaPreview, String) -> Unit = { _, _ -> },
    trailerPreviewUrls: Map<String, String> = emptyMap(),
    trailerPreviewAudioUrls: Map<String, String> = emptyMap(),
    onRequestTrailerPreview: (String, String, String?, String) -> Unit = { _, _, _, _ -> },
    onFocusedRowKeyChanged: (String?) -> Unit = {},
    scrollToTopTrigger: Int = 0
) {
    val homeState = uiState.followLayoutHomeState

    if (homeState == null || (homeState.isLoading && homeState.catalogRows.isEmpty())) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            LoadingIndicator()
        }
        return
    }

    val posterCardStyle = rememberPosterCardStyle(homeState.posterCardWidthDp, homeState.posterCardCornerRadiusDp)
    val noOpCwClick: (ContinueWatchingItem) -> Unit = remember { { } }
    val noOpRemoveCw: (String, Int?, Int?, Boolean) -> Unit = remember { { _, _, _, _ -> } }
    val noOpFolderDetail: (String, String) -> Unit = remember { { _, _ -> } }
    val isItemWatched: (MetaPreview) -> Boolean = remember(homeState.movieWatchedStatus) {
        { item -> homeState.movieWatchedStatus[com.nuvio.tv.ui.screens.home.homeItemStatusKey(item.id, item.apiType)] == true }
    }
    val loadMoreLabel = stringResource(R.string.action_load_more)

    when (uiState.homeLayout) {
        HomeLayout.CLASSIC -> {
            val classicPosterCardStyle = remember(posterCardStyle) {
                val scale = 1.35f // matches CLASSIC_CATALOG_POSTER_SCALE in ClassicHomeContent
                posterCardStyle.copy(
                    width = posterCardStyle.width * scale,
                    height = posterCardStyle.height * scale
                )
            }
            var focusedArtwork by remember { mutableStateOf<ClassicFocusArtwork?>(null) }
            val classicFocusGradientEnabled = homeState.classicFocusGradientEnabled
            val focusedPosterBackdropExpandEnabled = homeState.focusedPosterBackdropExpandEnabled

            LaunchedEffect(classicFocusGradientEnabled) {
                if (!classicFocusGradientEnabled) {
                    focusedArtwork = null
                }
            }

            val handleItemFocus: (MetaPreview) -> Unit = remember(classicFocusGradientEnabled, focusedPosterBackdropExpandEnabled) {
                { item ->
                    if (classicFocusGradientEnabled) {
                        focusedArtwork = item.toClassicFocusArtwork(focusedPosterBackdropExpandEnabled)
                    }
                    onItemFocus(item)
                }
            }

            Box(modifier = Modifier.fillMaxSize()) {
                ClassicFocusGradientBackdrop(
                    artworkProvider = { focusedArtwork },
                    enabled = classicFocusGradientEnabled,
                    modifier = Modifier.fillMaxSize()
                )
                RowsContent(
                    uiState = uiState,
                    focusState = focusState,
                    onNavigateToDetail = onNavigateToDetail,
                    onLoadMoreCatalog = onLoadMoreCatalog,
                    onSaveFocusState = onSaveFocusState,
                    isItemWatched = isItemWatched,
                    onItemFocus = handleItemFocus,
                    onItemLongPress = onCatalogItemLongPress,
                    posterCardStyle = classicPosterCardStyle,
                    focusedPosterBackdropExpandEnabled = focusedPosterBackdropExpandEnabled,
                    focusedPosterBackdropExpandDelaySeconds = homeState.focusedPosterBackdropExpandDelaySeconds,
                    focusedPosterBackdropTrailerEnabled = homeState.focusedPosterBackdropTrailerEnabled,
                    focusedPosterBackdropTrailerMuted = homeState.focusedPosterBackdropTrailerMuted,
                    trailerPreviewUrls = trailerPreviewUrls,
                    trailerPreviewAudioUrls = trailerPreviewAudioUrls
                )
            }
        }
        HomeLayout.GRID -> {
            Column(modifier = Modifier.fillMaxSize()) {
                TabbedGridContent(
                    uiState = uiState,
                    folder = uiState.folder ?: return,
                    tabFocusState = FolderDetailGridFocusState(),
                    onSelectTab = onSelectTab,
                    onNavigateToDetail = onNavigateToDetail,
                    isItemWatched = isItemWatched,
                    onLoadMore = onLoadMoreForSelectedTab,
                    onSaveFocusState = { _, _, _ -> },
                    onItemLongPress = onCatalogItemLongPress
                )
            }
        }
        HomeLayout.MODERN -> ModernHomeContent(
            uiState = homeState,
            modernPresentation = homeState.modernHomePresentation,
            focusState = focusState,
            enrichingItemId = { enrichingItemId.value },
            enrichedPreviews = { enrichedPreviews.value },
            failedEnrichmentIds = { failedEnrichmentIds.value },
            trailerPreviewUrls = trailerPreviewUrls,
            trailerPreviewAudioUrls = trailerPreviewAudioUrls,
            onNavigateToDetail = onNavigateToDetail,
            onContinueWatchingClick = noOpCwClick,
            onRequestTrailerPreview = onRequestTrailerPreview,
            onLoadMoreCatalog = onLoadMoreCatalog,
            onRemoveContinueWatching = noOpRemoveCw,
            isCatalogItemWatched = isItemWatched,
            onCatalogItemLongPress = onCatalogItemLongPress,
            onNavigateToFolderDetail = noOpFolderDetail,
            onItemFocus = onItemFocus,
            onPreloadAdjacentItem = onPreloadAdjacentItem,
            onSaveFocusState = onSaveFocusState,
            onFocusedRowKeyChanged = onFocusedRowKeyChanged,
            scrollToTopTrigger = scrollToTopTrigger,
            blockLeftOnFirstExpandedItem = true
        )
    }
}


/**
 * iGuani: a Top 10 row — big outlined rank numbers behind each poster, like the streaming apps.
 * The title's source note (e.g. "Disney+ official") comes from the addon's row name.
 */
@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun TopTenRow(
    title: String,
    catalogRow: com.nuvio.tv.domain.model.CatalogRow,
    brand: androidx.compose.ui.graphics.Color,
    entryFocusRequester: FocusRequester,
    onItemFocused: (Int) -> Unit,
    onItemClick: (String, String, String) -> Unit,
    onItemLongPress: (MetaPreview, String) -> Unit
) {
    val numberStroke = if (brand.luminance() > 0.7f) androidx.compose.ui.graphics.Color(0xFF8E8E93) else brand
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = NuvioTheme.colors.TextPrimary,
            modifier = Modifier.padding(start = NuvioTheme.spacing.xxxl, end = NuvioTheme.spacing.xxxl, bottom = NuvioTheme.spacing.md)
        )
        androidx.compose.foundation.lazy.LazyRow(
            contentPadding = PaddingValues(horizontal = NuvioTheme.spacing.xxxl),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            itemsIndexed(catalogRow.items.take(10), key = { i, it -> "${it.id}_$i" }) { index, item ->
                var focused by remember { mutableStateOf(false) }
                Column {
                Row(verticalAlignment = Alignment.Bottom) {
                    BigRankNumber(text = "${index + 1}", color = numberStroke, modifier = Modifier.offset(x = 16.dp))
                    val shape = RoundedCornerShape(10.dp)
                    Card(
                        onClick = { onItemClick(item.id, item.apiType, catalogRow.addonBaseUrl) },
                        onLongClick = { onItemLongPress(item, catalogRow.addonBaseUrl) },
                        modifier = Modifier
                            .width(120.dp)
                            .height(180.dp)
                            .then(if (index == 0) Modifier.focusRequester(entryFocusRequester) else Modifier)
                            .onFocusChanged {
                                focused = it.isFocused
                                if (it.isFocused) onItemFocused(index)
                            },
                        shape = CardDefaults.shape(shape = shape),
                        scale = CardDefaults.scale(focusedScale = 1.02f),
                        border = CardDefaults.border(
                            focusedBorder = androidx.tv.material3.Border(
                                border = androidx.compose.foundation.BorderStroke(2.dp, androidx.compose.ui.graphics.Color.White.copy(alpha = 0.85f)),
                                shape = shape
                            )
                        ),
                        colors = CardDefaults.colors(containerColor = NuvioTheme.colors.BackgroundCard)
                    ) {
                        AsyncImage(
                            model = item.poster,
                            contentDescription = item.name,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop
                        )
                    }
                }
                // the show's name under the poster, lined up with it (the number sits to its left)
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (focused) NuvioTheme.colors.TextPrimary else NuvioTheme.colors.TextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.End).width(120.dp).padding(top = 6.dp)
                )
                }
            }
        }
    }
}


/**
 * iGuani: an outlined rank number drawn as ONE merged shape, so digits built from overlapping
 * pieces (3, 4, 1...) show a clean outline with no lines inside.
 */
@Composable
private fun BigRankNumber(text: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val textPx = with(density) { 150.sp.toPx() }
    val strokePx = with(density) { 2.5.dp.toPx() }
    val paint = remember(textPx) {
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = textPx
            typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.NORMAL)
            letterSpacing = -0.06f
        }
    }
    val outline = remember(text, textPx) {
        val raw = android.graphics.Path()
        paint.getTextPath(text, 0, text.length, 0f, 0f, raw)
        val merged = android.graphics.Path()
        merged.op(raw, android.graphics.Path.Op.UNION)          // join overlapping pieces into one shape
        val bounds = android.graphics.RectF(); merged.computeBounds(bounds, true)
        merged.offset(-bounds.left + strokePx, -bounds.top + strokePx)
        Triple(merged, bounds.width() + strokePx * 2, bounds.height() + strokePx * 2)
    }
    val (path, w, h) = outline
    androidx.compose.foundation.Canvas(modifier = modifier.size(with(density) { w.toDp() }, with(density) { h.toDp() })) {
        drawContext.canvas.nativeCanvas.drawPath(path, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = strokePx
            strokeJoin = android.graphics.Paint.Join.ROUND
            this.color = color.toArgb()
        })
    }
}


/**
 * iGuani: the service page's pill bar (Browse + up to 5 categories). It stays on screen, so the
 * highlight never gets lost; resting on a pill for a moment shows its content below.
 */
@OptIn(ExperimentalTvMaterial3Api::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun IguaniPillBar(
    uiState: FolderDetailUiState,
    folder: com.nuvio.tv.domain.model.CollectionFolder,
    browsing: Boolean,
    onShowBrowse: () -> Unit,
    onShowTab: (Int) -> Unit
) {
    val brand = serviceBrandColor(folder.id)
    val pills = uiState.tabs.withIndex().filter { (_, t) ->
        !t.isAllTab && !isContinueWatchingTab(t.label) && !t.isTopTen() &&
            !(!t.isLoading && t.error == null && t.catalogRow != null && t.catalogRow.items.isEmpty())
    }.take(MAX_PILLS)
    var focusedPill by remember(folder.id) { mutableStateOf<Int?>(null) }   // -1 = Browse, else a tab index
    val isBrowsing by rememberUpdatedState(browsing)
    val currentTab by rememberUpdatedState(uiState.selectedTabIndex)
    LaunchedEffect(focusedPill) {
        val target = focusedPill ?: return@LaunchedEffect
        kotlinx.coroutines.delay(350)
        if (target < 0) { if (!isBrowsing) onShowBrowse() } else if (isBrowsing || target != currentTab) onShowTab(target)
    }
    val selectedPos = if (browsing) 0 else (pills.indexOfFirst { it.index == uiState.selectedTabIndex } + 1).coerceAtLeast(0)
    // A row that slides sideways: every pill stays reachable with Right/Left even when it is off screen
    // (a fixed tab row left the last pills unreachable, so Right dropped down into the shows).
    val requesters = remember(pills.size) { List(pills.size + 1) { FocusRequester() } }
    androidx.compose.foundation.layout.Row(
        modifier = Modifier
            .fillMaxWidth()
            .focusRestorer { requesters.getOrNull(selectedPos) ?: FocusRequester.Default }
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = NuvioTheme.spacing.xxxl, vertical = NuvioTheme.spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        IguaniPill(es("Browse", "Explorar"), selected = browsing, brand = brand, requester = requesters[0],
            onFocus = { focusedPill = -1 }, onClick = { focusedPill = -1; onShowBrowse() })
        pills.forEachIndexed { pos, (index, tab) ->
            IguaniPill(customTabLabel(tab.label).serviceRowInAppLanguage(), selected = !browsing && index == uiState.selectedTabIndex, brand = brand,
                requester = requesters[pos + 1], onFocus = { focusedPill = index }, onClick = { focusedPill = index; onShowTab(index) })
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun IguaniPill(
    label: String,
    selected: Boolean,
    brand: androidx.compose.ui.graphics.Color?,
    requester: FocusRequester,
    onFocus: () -> Unit,
    onClick: () -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    androidx.tv.material3.Surface(
        onClick = onClick,
        modifier = Modifier
            .focusRequester(requester)
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) onFocus() },
        shape = androidx.tv.material3.ClickableSurfaceDefaults.shape(RoundedCornerShape(50)),
        colors = androidx.tv.material3.ClickableSurfaceDefaults.colors(
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
            pressedContainerColor = androidx.compose.ui.graphics.Color.Transparent
        ),
        scale = androidx.tv.material3.ClickableSurfaceDefaults.scale(focusedScale = 1.04f)
    ) { PillTabLabel(label, selected = selected, focused = focused, brand = brand) }
}
