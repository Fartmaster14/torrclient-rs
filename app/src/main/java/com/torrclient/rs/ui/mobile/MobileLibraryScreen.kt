package com.torrclient.rs.ui.mobile

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.torrclient.rs.ui.common.PosterImage
import com.torrclient.rs.ui.state.HomeUiState
import com.torrclient.rs.ui.state.TorrentCardUi
import com.torrclient.rs.ui.theme.CinemaColors
import com.torrclient.rs.ui.theme.tnum

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun MobileLibraryScreen(
    state: HomeUiState,
    onRefresh: () -> Unit,
    onOpenDetail: (TorrentCardUi) -> Unit,
    onAddMagnet: (String) -> Unit,
    onPickTorrentFile: () -> Unit,
    onDropTorrent: (String) -> Unit,
    onRemoveTorrent: (String) -> Unit,
    onSearchPosters: (String, String) -> Unit,
    onApplyPoster: (String, String) -> Unit,
    onDismissPosterSearch: () -> Unit,
    onOpenServerAuth: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var compactListMode by remember { mutableStateOf(false) }
    var showAddSheet by remember { mutableStateOf(false) }
    var actionTarget by remember { mutableStateOf<TorrentCardUi?>(null) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(CinemaColors.BgCanvas),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            MobileAuthGuardBanner(
                authBlock = state.authBlock,
                onUpdateCredentials = onOpenServerAuth,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
            state.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                Text(
                    text = err,
                    color = CinemaColors.StatusError,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(CinemaColors.BgSurface)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Библиотека (${state.torrents.size})",
                    style = MaterialTheme.typography.titleMedium.tnum(),
                    color = CinemaColors.TextSecondary,
                )
                IconButton(onClick = { compactListMode = !compactListMode }) {
                    Icon(
                        imageVector = if (compactListMode) Icons.Rounded.GridView else Icons.AutoMirrored.Rounded.ViewList,
                        contentDescription = "Переключить вид",
                        tint = CinemaColors.TextSecondary,
                    )
                }
            }

            PullToRefreshBox(
                isRefreshing = state.isRefreshing,
                onRefresh = onRefresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                if (state.torrents.isEmpty()) {
                    Box(
                        modifier = Modifier.fillMaxSize().padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "Нажмите +, чтобы добавить magnet или .torrent",
                            color = CinemaColors.TextSecondary,
                            fontSize = 15.sp,
                        )
                    }
                } else if (compactListMode) {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 92.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(state.torrents, key = { it.hash }) { card ->
                            MobileCompactRow(
                                torrent = card,
                                onClick = { onOpenDetail(card) },
                                onLongClick = { actionTarget = card },
                            )
                        }
                    }
                } else {
                    LazyVerticalGrid(
                        columns = GridCells.Adaptive(minSize = 150.dp),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 92.dp),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(state.torrents, key = { it.hash }) { card ->
                            MobilePosterCard(
                                torrent = card,
                                onClick = { onOpenDetail(card) },
                                onLongClick = { actionTarget = card },
                            )
                        }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = { showAddSheet = true },
            containerColor = CinemaColors.AccentPure,
            contentColor = CinemaColors.BgCanvas,
            shape = CircleShape,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(18.dp),
        ) {
            Icon(Icons.Rounded.Add, contentDescription = "Добавить торрент")
        }

        if (showAddSheet) {
            MobileAddTorrentSheet(
                onDismiss = { showAddSheet = false },
                onAddMagnet = onAddMagnet,
                onPickTorrentFile = onPickTorrentFile,
            )
        }

        actionTarget?.let { target ->
            ModalBottomSheet(
                onDismissRequest = { actionTarget = null },
                containerColor = CinemaColors.BgSurface,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(target.displayTitle, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = CinemaColors.TextPrimary)
                    MobileSheetRow("Открыть") { actionTarget = null; onOpenDetail(target) }
                    MobileSheetRow("Сменить постер") { actionTarget = null; onSearchPosters(target.hash, target.displayTitle) }
                    MobileSheetRow("Выгрузить из RAM") { actionTarget = null; onDropTorrent(target.hash) }
                    MobileSheetRow("Удалить", destructive = true) { actionTarget = null; onRemoveTorrent(target.hash) }
                    Spacer(Modifier.height(10.dp))
                }
            }
        }

        state.posterSearchTargetHash?.let { hash ->
            MobilePosterSearchSheet(
                isSearching = state.isSearchingPosters,
                candidates = state.posterSearchResults,
                onSelect = { url -> onApplyPoster(hash, url) },
                onDismiss = onDismissPosterSearch,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MobilePosterCard(
    torrent: TorrentCardUi,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, CinemaColors.BorderSubtle, RoundedCornerShape(12.dp)),
        ) {
            PosterImage(
                posterUrl = torrent.posterUrl,
                hash = torrent.hash,
                title = torrent.displayTitle,
                modifier = Modifier.fillMaxSize(),
            )
            when {
                torrent.primaryBadge != null -> Text(
                    text = torrent.primaryBadge,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CinemaColors.TextPrimary,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(CinemaColors.BgOverlay)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
                torrent.isActive -> Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(CinemaColors.StatusOnline),
                )
            }
            if (torrent.watchedProgressFraction > 0f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(CinemaColors.BgOverlay),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(torrent.watchedProgressFraction)
                            .background(CinemaColors.AccentBrand),
                    )
                }
            }
        }
        Text(
            text = torrent.displayTitle,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = CinemaColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MobileCompactRow(
    torrent: TorrentCardUi,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CinemaColors.BgSurface)
            .border(1.dp, CinemaColors.BorderSubtle, RoundedCornerShape(12.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PosterImage(
            posterUrl = torrent.posterUrl,
            hash = torrent.hash,
            title = torrent.displayTitle,
            modifier = Modifier.width(52.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = torrent.displayTitle,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = CinemaColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${torrent.sizeFormatted} • ${torrent.fileCount} файл(ов)",
                style = MaterialTheme.typography.labelMedium.tnum(),
                color = CinemaColors.TextSecondary,
            )
        }
    }
}

@Composable
internal fun MobileSheetRow(
    label: String,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CinemaColors.BgSurfaceRaised)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(
            text = label,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = if (destructive) CinemaColors.StatusError else CinemaColors.TextPrimary,
        )
    }
}
