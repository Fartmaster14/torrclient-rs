package com.torrclient.rs.ui.tv

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.torrclient.rs.core.intent.IncomingLinkHandler
import com.torrclient.rs.core.settings.PosterScale
import com.torrclient.rs.ui.common.PosterImage
import com.torrclient.rs.ui.state.HomeUiState
import com.torrclient.rs.ui.state.TorrentCardUi
import com.torrclient.rs.ui.theme.CinemaColors
import com.torrclient.rs.ui.theme.CinemaTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest

@OptIn(ExperimentalComposeUiApi::class, ExperimentalFoundationApi::class)
@Composable
fun TvLibraryScreen(
    state: HomeUiState,
    onOpenDetail: (TorrentCardUi) -> Unit,
    onAddMagnet: (String) -> Unit,
    onDropTorrent: (String) -> Unit,
    onRemoveTorrent: (String) -> Unit,
    onSearchPosters: (String, String) -> Unit,
    onApplyPoster: (String, String) -> Unit,
    onDismissPosterSearch: () -> Unit,
    onOpenServerAuth: () -> Unit,
    modifier: Modifier = Modifier,
    gridState: LazyGridState = rememberLazyGridState(),
    posterScale: PosterScale = PosterScale.MEDIUM,
    lastFocusedHash: String? = null,
    onFocusedHashChanged: (String) -> Unit = {},
    restoreFocusTrigger: Int = 0,
    onOpenServer: () -> Unit = onOpenServerAuth,
) {
    val focusedHashFlow = remember { MutableStateFlow<String?>(lastFocusedHash) }
    var quickActionTarget by remember { mutableStateOf<TorrentCardUi?>(null) }
    var displayedTorrents by remember { mutableStateOf(state.torrents) }
    val currentTorrentsState = rememberUpdatedState(state.torrents)
    LaunchedEffect(gridState) {
        snapshotFlow { currentTorrentsState.value to gridState.isScrollInProgress }
            .collect { (torrents, isScrolling) ->
                if (!isScrolling || displayedTorrents.isEmpty()) {
                    displayedTorrents = torrents
                }
            }
    }
    var lastFocusedIndex by rememberSaveable { mutableIntStateOf(0) }
    val restoreFocusRequester = remember { FocusRequester() }
    val currentOnFocusedHashChanged by rememberUpdatedState(onFocusedHashChanged)
    val restoreTargetHash = remember(restoreFocusTrigger, lastFocusedHash, displayedTorrents) {
        if (restoreFocusTrigger <= 0 || displayedTorrents.isEmpty()) {
            null
        } else {
            val match = displayedTorrents.firstOrNull { it.hash == lastFocusedHash }
            match?.hash ?: displayedTorrents[lastFocusedIndex.coerceIn(0, displayedTorrents.lastIndex)].hash
        }
    }
    LaunchedEffect(restoreFocusTrigger, restoreTargetHash != null) {
        if (restoreFocusTrigger > 0 && restoreTargetHash != null) {
            val idx = displayedTorrents.indexOfFirst { it.hash == restoreTargetHash }
            if (idx >= 0) {
                val visible = gridState.layoutInfo.visibleItemsInfo.any { it.index == idx }
                if (!visible) {
                    gridState.scrollToItem(idx)
                }
                runCatching { restoreFocusRequester.requestFocus() }
            }
        }
    }
    val currentDisplayedState = rememberUpdatedState(displayedTorrents)
    val currentOnOpenDetail by rememberUpdatedState(onOpenDetail)
    val onCardFocused = remember {
        { hash: String ->
            focusedHashFlow.value = hash
            val idx = currentDisplayedState.value.indexOfFirst { it.hash == hash }
            if (idx >= 0) {
                lastFocusedIndex = idx
            }
            currentOnFocusedHashChanged(hash)
        }
    }
    val onCardClick = remember { { card: TorrentCardUi -> currentOnOpenDetail(card) } }
    val onCardLongAction = remember { { card: TorrentCardUi -> quickActionTarget = card } }
    val textMeasurer = rememberTextMeasurer()
    val badgeTextStyle = remember {
        TextStyle(
            color = CinemaColors.TextPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
    val titleTextStyle = remember(posterScale) {
        TextStyle(
            fontSize = posterScale.titleFontSp.coerceAtLeast(12).sp,
            fontWeight = FontWeight.Medium,
        )
    }

    Box(modifier = modifier.fillMaxSize().background(CinemaColors.BgCanvas)) {
        Column(modifier = Modifier.fillMaxSize()) {
            TvAuthGuardBanner(
                authBlock = state.authBlock,
                onOpenServerAuth = onOpenServerAuth,
                modifier = Modifier.padding(horizontal = 48.dp, vertical = 8.dp),
            )
            state.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                Text(
                    text = err,
                    color = CinemaColors.StatusError,
                    fontSize = 13.sp,
                    modifier = Modifier
                        .padding(horizontal = 48.dp, vertical = 4.dp)
                        .background(CinemaColors.BgSurface, RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }

            if (state.torrents.isNotEmpty()) {
                TvHeroSection(
                    torrents = displayedTorrents,
                    focusedHashFlow = focusedHashFlow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(88.dp),
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
                if (state.torrents.isEmpty()) {
                    TvEmptyLibraryState(
                        serverUrl = state.activeProfile.url,
                        onAddMagnet = onAddMagnet,
                        onOpenServer = onOpenServer,
                    )
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(posterScale.columns),
                        state = gridState,
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                        contentPadding = PaddingValues(start = 48.dp, end = 48.dp, top = 8.dp, bottom = 28.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .focusRestorer(),
                    ) {
                        items(
                            items = displayedTorrents,
                            key = { it.hash },
                            contentType = { "poster_card" },
                        ) { card ->
                            TvPosterCard(
                                torrent = card,
                                textMeasurer = textMeasurer,
                                badgeTextStyle = badgeTextStyle,
                                titleTextStyle = titleTextStyle,
                                onFocused = onCardFocused,
                                onClick = onCardClick,
                                onLongAction = onCardLongAction,
                                cardModifier = if (card.hash == restoreTargetHash) {
                                    Modifier.focusRequester(restoreFocusRequester)
                                } else {
                                    Modifier
                                },
                            )
                        }
                    }
                }
            }
        }

        quickActionTarget?.let { target ->
            TvQuickActionsDrawer(
                torrent = target,
                onDismiss = { quickActionTarget = null },
                onOpenDetail = { onOpenDetail(target) },
                onChangePoster = { onSearchPosters(target.hash, target.displayTitle) },
                onDropFromRam = { onDropTorrent(target.hash) },
                onRemove = { onRemoveTorrent(target.hash) },
            )
        }

        state.posterSearchTargetHash?.let { targetHash ->
            TvPosterPickerOverlay(
                isSearching = state.isSearchingPosters,
                candidates = state.posterSearchResults,
                onSelectPoster = { url -> onApplyPoster(targetHash, url) },
                onDismiss = onDismissPosterSearch,
            )
        }
    }
}

@Composable
private fun TvHeroSection(
    torrents: List<TorrentCardUi>,
    focusedHashFlow: StateFlow<String?>,
    modifier: Modifier = Modifier,
) {
    var heroHash by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(focusedHashFlow) {
        focusedHashFlow.collectLatest { h ->
            if (heroHash != null) delay(120L)
            heroHash = h
        }
    }
    val torrent = remember(heroHash, torrents) {
        torrents.firstOrNull { it.hash == heroHash } ?: torrents.firstOrNull()
    }

    Box(
        modifier = modifier.background(CinemaColors.BgCanvas),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(start = 48.dp, end = 48.dp, top = 8.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (torrent == null) {
                Text(
                    text = "TorrClient",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CinemaColors.TextPrimary,
                )
            } else {
                Text(
                    text = torrent.displayTitle,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CinemaColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TvInfoChip(torrent.sizeFormatted)
                    torrent.badges.take(3).forEach { badge ->
                        TvInfoChip(badge, highlighted = true)
                    }
                    if (torrent.fileCount > 1) {
                        TvInfoChip("${torrent.fileCount} файлов")
                    }
                    TvInfoChip(torrent.statLabel)
                    Spacer(modifier = Modifier.weight(1f))
                    Text(
                        text = "OK — Открыть • Удержать — Действия",
                        fontSize = 12.sp,
                        color = CinemaColors.TextMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvPosterCard(
    torrent: TorrentCardUi,
    textMeasurer: TextMeasurer,
    badgeTextStyle: TextStyle,
    titleTextStyle: TextStyle,
    onFocused: (String) -> Unit,
    onClick: (TorrentCardUi) -> Unit,
    onLongAction: (TorrentCardUi) -> Unit,
    cardModifier: Modifier = Modifier,
) {
    val isFocused = remember { mutableStateOf(false) }
    val primaryBadge = torrent.primaryBadge
    val isFullyWatched = torrent.isFullyWatched
    val watchedCount = torrent.watchedCount
    val fileCount = torrent.fileCount
    val isActive = torrent.isActive
    val watchedProgress = torrent.watchedProgressFraction

    val posterOverlayModifier = remember(
        torrent.hash,
        primaryBadge,
        isFullyWatched,
        watchedCount,
        fileCount,
        isActive,
        watchedProgress,
        textMeasurer,
        badgeTextStyle,
    ) {
        Modifier.drawWithCache {
            val insetPx = 3.dp.toPx()
            val innerCornerPx = 11.dp.toPx()
            val maskStrokePx = 5.5.dp.toPx()
            val halfMaskPx = maskStrokePx / 2f
            val maskOffsetPx = insetPx - halfMaskPx
            val maskTopLeft = Offset(maskOffsetPx, maskOffsetPx)
            val maskSize = Size(
                (size.width - maskOffsetPx * 2f).coerceAtLeast(0f),
                (size.height - maskOffsetPx * 2f).coerceAtLeast(0f),
            )
            val maskCorner = CornerRadius(innerCornerPx + halfMaskPx, innerCornerPx + halfMaskPx)
            val maskStroke = Stroke(width = maskStrokePx)

            val badgeInsetPx = insetPx + 8.dp.toPx()
            val badgeCorner = CornerRadius(6.dp.toPx(), 6.dp.toPx())
            val badgePadH = 6.dp.toPx()
            val badgePadV = 2.dp.toPx()

            val checkDiameterPx = 22.dp.toPx()
            val checkRadiusPx = checkDiameterPx / 2f
            val checkCenter = Offset(badgeInsetPx + checkRadiusPx, badgeInsetPx + checkRadiusPx)
            val checkStrokePx = 2.dp.toPx()
            val checkP1 = Offset(checkCenter.x - 4.5.dp.toPx(), checkCenter.y + 0.5.dp.toPx())
            val checkP2 = Offset(checkCenter.x - 1.dp.toPx(), checkCenter.y + 4.dp.toPx())
            val checkP3 = Offset(checkCenter.x + 5.dp.toPx(), checkCenter.y - 3.5.dp.toPx())

            val watchedTextLayout = if (!isFullyWatched && watchedCount > 0 && fileCount > 1) {
                textMeasurer.measure(
                    text = "$watchedCount/$fileCount",
                    style = badgeTextStyle,
                )
            } else {
                null
            }

            val primaryBadgeLayout = if (!primaryBadge.isNullOrBlank()) {
                textMeasurer.measure(
                    text = primaryBadge,
                    style = badgeTextStyle,
                )
            } else {
                null
            }

            val activeDotRadius = 4.5.dp.toPx()
            val activeDotCenter = Offset(
                size.width - badgeInsetPx - activeDotRadius,
                badgeInsetPx + activeDotRadius,
            )

            val progressFraction = watchedProgress.coerceIn(0f, 1f)
            val progressPadH = 6.dp.toPx()
            val progressPadB = 3.dp.toPx()
            val progressHeight = 3.dp.toPx()
            val progressCorner = CornerRadius(2.dp.toPx(), 2.dp.toPx())
            val progressLeft = insetPx + progressPadH
            val progressTrackWidth = (size.width - insetPx - progressPadH - progressLeft).coerceAtLeast(0f)
            val progressTop = size.height - insetPx - progressPadB - progressHeight

            val strokePx = 2.dp.toPx()
            val halfStroke = strokePx / 2f
            val focusRadiusPx = 14.dp.toPx()
            val focusCorner = CornerRadius(focusRadiusPx, focusRadiusPx)
            val focusStroke = Stroke(width = strokePx)

            onDrawWithContent {
                drawContent()
                drawRoundRect(
                    color = CinemaColors.BgCanvas,
                    topLeft = maskTopLeft,
                    size = maskSize,
                    cornerRadius = maskCorner,
                    style = maskStroke,
                )

                if (isFullyWatched) {
                    drawCircle(
                        color = CinemaColors.BgOverlay,
                        radius = checkRadiusPx,
                        center = checkCenter,
                    )
                    drawLine(
                        color = CinemaColors.StatusOnline,
                        start = checkP1,
                        end = checkP2,
                        strokeWidth = checkStrokePx,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = CinemaColors.StatusOnline,
                        start = checkP2,
                        end = checkP3,
                        strokeWidth = checkStrokePx,
                        cap = StrokeCap.Round,
                    )
                } else if (watchedTextLayout != null) {
                    val bgW = watchedTextLayout.size.width + badgePadH * 2f
                    val bgH = watchedTextLayout.size.height + badgePadV * 2f
                    drawRoundRect(
                        color = CinemaColors.BgOverlay,
                        topLeft = Offset(badgeInsetPx, badgeInsetPx),
                        size = Size(bgW, bgH),
                        cornerRadius = badgeCorner,
                    )
                    drawText(
                        textLayoutResult = watchedTextLayout,
                        topLeft = Offset(badgeInsetPx + badgePadH, badgeInsetPx + badgePadV),
                    )
                }

                if (primaryBadgeLayout != null) {
                    val bgW = primaryBadgeLayout.size.width + badgePadH * 2f
                    val bgH = primaryBadgeLayout.size.height + badgePadV * 2f
                    val bgLeft = size.width - badgeInsetPx - bgW
                    drawRoundRect(
                        color = CinemaColors.BgOverlay,
                        topLeft = Offset(bgLeft, badgeInsetPx),
                        size = Size(bgW, bgH),
                        cornerRadius = badgeCorner,
                    )
                    drawText(
                        textLayoutResult = primaryBadgeLayout,
                        topLeft = Offset(bgLeft + badgePadH, badgeInsetPx + badgePadV),
                    )
                } else if (isActive) {
                    drawCircle(
                        color = CinemaColors.StatusOnline,
                        radius = activeDotRadius,
                        center = activeDotCenter,
                    )
                }

                if (progressFraction > 0f && progressTrackWidth > 0f) {
                    drawRoundRect(
                        color = CinemaColors.BgOverlay,
                        topLeft = Offset(progressLeft, progressTop),
                        size = Size(progressTrackWidth, progressHeight),
                        cornerRadius = progressCorner,
                    )
                    drawRoundRect(
                        color = CinemaColors.AccentBrand,
                        topLeft = Offset(progressLeft, progressTop),
                        size = Size(progressTrackWidth * progressFraction, progressHeight),
                        cornerRadius = progressCorner,
                    )
                }

                if (isFocused.value) {
                    drawRoundRect(
                        color = CinemaColors.BorderFocus,
                        topLeft = Offset(halfStroke, halfStroke),
                        size = Size(size.width - strokePx, size.height - strokePx),
                        cornerRadius = focusCorner,
                        style = focusStroke,
                    )
                }
            }
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = cardModifier
            .fillMaxWidth()
            .onFocusChanged {
                isFocused.value = it.isFocused
                if (it.isFocused) onFocused(torrent.hash)
            }
            .onPreviewKeyEvent { event ->
                if (event.type == KeyEventType.KeyUp && event.key == Key.Menu) {
                    onLongAction(torrent)
                    true
                } else {
                    false
                }
            }
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { onClick(torrent) },
                onLongClick = { onLongAction(torrent) },
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .then(posterOverlayModifier),
        ) {
            PosterImage(
                posterUrl = torrent.posterUrl,
                hash = torrent.hash,
                title = torrent.displayTitle,
                badge = null,
                applyAspectRatio = false,
                cornerRadius = 0.dp,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(3.dp),
            )
        }
        BasicText(
            text = torrent.displayTitle,
            style = titleTextStyle,
            color = { if (isFocused.value) CinemaColors.TextPrimary else CinemaColors.TextSecondary },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

@Composable
internal fun TvInfoChip(
    text: String,
    highlighted: Boolean = false,
) {
    Text(
        text = text,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = if (highlighted) CinemaColors.AccentBrand else CinemaColors.TextSecondary,
        modifier = Modifier
            .background(
                if (highlighted) CinemaColors.AccentBrandSoft else CinemaColors.BgSurfaceRaised,
                RoundedCornerShape(8.dp),
            )
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
private fun TvEmptyLibraryState(
    serverUrl: String,
    onAddMagnet: (String) -> Unit,
    onOpenServer: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 48.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start,
    ) {
        Text(
            text = "Библиотека пуста",
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
            color = CinemaColors.TextPrimary,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Отправляйте ссылки через WebUI / Lampa на $serverUrl",
            fontSize = 14.sp,
            color = CinemaColors.TextSecondary,
        )
        Spacer(modifier = Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvDrawerButton(
                label = "Вставить из буфера",
                primary = true,
                modifier = Modifier.width(240.dp),
                onClick = {
                    val clip = clipboard.getText()?.text
                    val magnet = IncomingLinkHandler.extractMagnetFromText(clip) ?: clip
                    if (!magnet.isNullOrBlank()) {
                        onAddMagnet(magnet)
                    }
                },
            )
            TvDrawerButton(
                label = "Открыть настройки сервера",
                modifier = Modifier.width(260.dp),
                onClick = onOpenServer,
            )
        }
    }
}

@Preview(widthDp = 960, heightDp = 540)
@Composable
private fun TvLibraryScreenPreview() {
    CinemaTheme {
        TvLibraryScreen(
            state = HomeUiState(
                torrents = listOf(
                    TorrentCardUi(
                        hash = "1",
                        displayTitle = "Dune: Part Two (2024)",
                        rawName = "Dune.Part.Two.2024.2160p",
                        category = "movies",
                        posterUrl = "",
                        localPosterPath = "",
                        stat = 3,
                        statLabel = "Активен",
                        isActive = true,
                        sizeBytes = 18_450_000_000L,
                        sizeFormatted = "17.2 GB",
                        fileCount = 1,
                        badges = listOf("4K", "HDR", "HEVC"),
                        primaryBadge = "4K",
                        watchedProgressFraction = 0f,
                        timestamp = 1L,
                    ),
                    TorrentCardUi(
                        hash = "2",
                        displayTitle = "Severance (Season 1)",
                        rawName = "Severance.S01.1080p",
                        category = "series",
                        posterUrl = "",
                        localPosterPath = "",
                        stat = 5,
                        statLabel = "В базе",
                        isActive = false,
                        sizeBytes = 24_000_000_000L,
                        sizeFormatted = "22.4 GB",
                        fileCount = 10,
                        badges = listOf("1080p"),
                        primaryBadge = "1080p",
                        watchedProgressFraction = 0.4f,
                        timestamp = 2L,
                    ),
                ),
            ),
            onOpenDetail = {},
            onAddMagnet = {},
            onDropTorrent = {},
            onRemoveTorrent = {},
            onSearchPosters = { _, _ -> },
            onApplyPoster = { _, _ -> },
            onDismissPosterSearch = {},
            onOpenServerAuth = {},
        )
    }
}
