package com.torrclient.rs.ui.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Size
import com.torrclient.rs.ui.common.PosterImage
import com.torrclient.rs.ui.state.TorrentCardUi
import com.torrclient.rs.ui.state.TorrentDetailUiState
import com.torrclient.rs.ui.state.TorrentFileUi
import com.torrclient.rs.ui.theme.CinemaColors
import com.torrclient.rs.ui.theme.CinemaTheme
import com.torrclient.rs.ui.theme.tnum

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun TvTorrentDetailScreen(
    state: TorrentDetailUiState,
    onBack: () -> Unit,
    onPlayWithPreload: (TorrentFileUi) -> Unit,
    onLaunchPlaylist: () -> Unit,
    onDropFromRam: () -> Unit,
    onSearchPosters: () -> Unit,
    onApplyPoster: (String) -> Unit,
    onDismissPosters: () -> Unit,
    onRemoveTorrent: () -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {},
) {
    BackHandler(onBack = onBack)
    var confirmDelete by remember { mutableStateOf(false) }
    val primaryFocus = remember { FocusRequester() }
    LaunchedEffect(state.hash) {
        runCatching { primaryFocus.requestFocus() }
    }

    val torrent = state.torrent
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(CinemaColors.BgCanvas),
    ) {
        if (torrent != null && torrent.posterUrl.isNotBlank()) {
            val context = LocalContext.current
            val backdropModel = remember(torrent.posterUrl) {
                ImageRequest.Builder(context)
                    .data(torrent.posterUrl)
                    .size(Size(320, 180))
                    .precision(Precision.INEXACT)
                    .build()
            }
            AsyncImage(
                model = backdropModel,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                alpha = 0.18f,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            CinemaColors.BgCanvas.copy(alpha = 0.5f),
                            CinemaColors.BgCanvas,
                        ),
                    ),
                ),
        )

        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 48.dp, vertical = 32.dp),
            horizontalArrangement = Arrangement.spacedBy(32.dp),
        ) {
            // Left column (36%)
            Column(
                modifier = Modifier
                    .weight(0.36f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                PosterImage(
                    posterUrl = torrent?.posterUrl.orEmpty(),
                    hash = state.hash,
                    title = torrent?.displayTitle ?: "Торрент",
                    badge = torrent?.primaryBadge,
                    modifier = Modifier.width(180.dp),
                )
                Text(
                    text = torrent?.displayTitle ?: "Загрузка…",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CinemaColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (torrent != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvInfoChip(torrent.sizeFormatted)
                        torrent.badges.take(2).forEach { TvInfoChip(it, highlighted = true) }
                    }
                    Text(
                        text = torrent.rawName,
                        fontSize = 12.sp,
                        color = CinemaColors.TextMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                val resumeFile = state.files.firstOrNull { it.id == state.resumeFileId }
                    ?: state.files.firstOrNull()
                val ctaLabel = when {
                    resumeFile == null -> "Загрузка файлов…"
                    state.files.any { it.isWatched || it.timecodeSec > 0.0 } ->
                        "Продолжить · Файл ${resumeFile.id}"
                    else -> "Смотреть"
                }

                Surface(
                    onClick = { if (resumeFile != null) onPlayWithPreload(resumeFile) },
                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                    shape = ClickableSurfaceDefaults.shape(CircleShape),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = CinemaColors.AccentPure,
                        contentColor = CinemaColors.BgCanvas,
                        focusedContainerColor = CinemaColors.AccentBrand,
                        focusedContentColor = CinemaColors.TextPrimary,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(primaryFocus),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(ctaLabel, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TvCompactActionButton("RAM", Modifier.weight(1f), onClick = onDropFromRam)
                    TvCompactActionButton("Постер", Modifier.weight(1f), onClick = onSearchPosters)
                    TvCompactActionButton("M3U", Modifier.weight(1f), onClick = onLaunchPlaylist)
                    TvCompactActionButton(
                        label = "Удалить",
                        modifier = Modifier.weight(1f),
                        destructive = true,
                        onClick = { confirmDelete = true },
                    )
                }
            }

            // Right column (64%): files LazyColumn
            Column(
                modifier = Modifier
                    .weight(0.64f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "Файлы (${state.files.size})",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CinemaColors.TextPrimary,
                )
                if (state.files.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(12.dp))
                            .background(CinemaColors.BgSurface)
                            .border(1.dp, CinemaColors.BorderSubtle, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.padding(24.dp),
                        ) {
                            Text(
                                text = if (state.isWaking) "Пробуждение торрента…" else "Список файлов пуст",
                                color = CinemaColors.TextSecondary,
                                fontSize = 14.sp,
                            )
                            state.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                                Text(
                                    text = err,
                                    color = CinemaColors.StatusError,
                                    fontSize = 13.sp,
                                )
                            }
                            if (!state.isWaking) {
                                TvDrawerButton(
                                    label = "Повторить",
                                    primary = true,
                                    modifier = Modifier.width(220.dp),
                                    onClick = onRetry,
                                )
                            }
                        }
                    }
                } else {
                    state.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                        Text(
                            text = err,
                            color = CinemaColors.StatusError,
                            fontSize = 13.sp,
                        )
                    }
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 4.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        items(state.files, key = { it.id }) { file ->
                            TvFileRow(
                                file = file,
                                onClick = { onPlayWithPreload(file) },
                            )
                        }
                    }
                }
            }
        }

        if (confirmDelete) {
            BackHandler { confirmDelete = false }
            val cancelFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { cancelFocus.requestFocus() } }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(CinemaColors.BgOverlay),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    modifier = Modifier
                        .width(420.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(CinemaColors.BgSurface)
                        .border(1.dp, CinemaColors.BorderSubtle, RoundedCornerShape(16.dp))
                        .padding(24.dp)
                        .focusProperties {
                            onExit = { cancelFocusChange() }
                        }
                        .focusGroup(),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        text = "Удалить торрент?",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CinemaColors.TextPrimary,
                    )
                    Text(
                        text = torrent?.displayTitle.orEmpty(),
                        fontSize = 14.sp,
                        color = CinemaColors.TextSecondary,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvDrawerButton(
                            label = "Отмена",
                            modifier = Modifier
                                .weight(1f)
                                .focusProperties {
                                    up = FocusRequester.Cancel
                                    down = FocusRequester.Cancel
                                }
                                .focusRequester(cancelFocus),
                        ) { confirmDelete = false }
                        TvDrawerButton(
                            label = "Удалить",
                            destructive = true,
                            modifier = Modifier
                                .weight(1f)
                                .focusProperties {
                                    up = FocusRequester.Cancel
                                    down = FocusRequester.Cancel
                                },
                        ) {
                            confirmDelete = false
                            onRemoveTorrent()
                        }
                    }
                }
            }
        }

        if (state.isSearchingPosters || state.posterCandidates.isNotEmpty()) {
            TvPosterPickerOverlay(
                isSearching = state.isSearchingPosters,
                candidates = state.posterCandidates,
                onSelectPoster = onApplyPoster,
                onDismiss = onDismissPosters,
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun TvFileRow(
    file: TorrentFileUi,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(10.dp)),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, CinemaColors.BorderSubtle)),
            focusedBorder = Border(BorderStroke(2.dp, CinemaColors.BorderFocus)),
            pressedBorder = Border(BorderStroke(2.dp, CinemaColors.BorderFocus)),
        ),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = CinemaColors.BgSurface,
            contentColor = CinemaColors.TextPrimary,
            focusedContainerColor = CinemaColors.BgSurfaceRaised,
            focusedContentColor = CinemaColors.TextPrimary,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
            .onFocusChanged { focused = it.isFocused },
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (file.isWatched) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Просмотрено",
                    tint = CinemaColors.StatusOnline,
                    modifier = Modifier.size(18.dp),
                )
            } else {
                Text(
                    text = "${file.id}",
                    style = MaterialTheme.typography.labelMedium.tnum(),
                    color = CinemaColors.TextMuted,
                    modifier = Modifier.width(22.dp),
                )
            }
            Text(
                text = file.displayName,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = CinemaColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (file.timecodeFormatted.isNotEmpty()) {
                Text(
                    text = file.timecodeFormatted,
                    style = MaterialTheme.typography.labelMedium.tnum(),
                    color = CinemaColors.AccentBrand,
                )
            }
            Text(
                text = file.sizeFormatted,
                style = MaterialTheme.typography.labelMedium.tnum(),
                color = CinemaColors.TextSecondary,
            )
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = CinemaColors.AccentPure,
                modifier = Modifier
                    .size(20.dp)
                    .graphicsLayer { alpha = if (focused) 1f else 0f },
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
private fun TvCompactActionButton(
    label: String,
    modifier: Modifier = Modifier,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (destructive) CinemaColors.StatusError.copy(alpha = 0.16f) else CinemaColors.BgSurfaceRaised,
            contentColor = if (destructive) CinemaColors.StatusError else CinemaColors.TextPrimary,
            focusedContainerColor = if (destructive) CinemaColors.StatusError else CinemaColors.AccentPure,
            focusedContentColor = if (destructive) CinemaColors.TextPrimary else CinemaColors.BgCanvas,
        ),
        modifier = modifier,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(text = label, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

@Preview(widthDp = 960, heightDp = 540)
@Composable
private fun TvTorrentDetailPreview() {
    CinemaTheme {
        TvTorrentDetailScreen(
            state = TorrentDetailUiState(
                hash = "3c8e7f1a",
                torrent = TorrentCardUi(
                    hash = "3c8e7f1a",
                    displayTitle = "Severance (Season 1)",
                    rawName = "Severance.S01.1080p.ATVP.WEB-DL",
                    category = "series",
                    posterUrl = "",
                    localPosterPath = "",
                    stat = 3,
                    statLabel = "Активен",
                    isActive = true,
                    sizeBytes = 24_000_000_000L,
                    sizeFormatted = "22.4 GB",
                    fileCount = 4,
                    badges = listOf("1080p", "HEVC"),
                    primaryBadge = "1080p",
                    watchedProgressFraction = 0.5f,
                    timestamp = 1L,
                ),
                files = listOf(
                    TorrentFileUi(1, "S01E01.mkv", "Severance S01E01", 2_400_000_000L, "2.2 GB", true, 0.0, ""),
                    TorrentFileUi(2, "S01E02.mkv", "Severance S01E02", 2_400_000_000L, "2.2 GB", true, 1420.5, "23:40"),
                    TorrentFileUi(3, "S01E03.mkv", "Severance S01E03", 2_400_000_000L, "2.2 GB", false, 0.0, ""),
                ),
                resumeFileId = 2,
            ),
            onBack = {},
            onPlayWithPreload = {},
            onLaunchPlaylist = {},
            onDropFromRam = {},
            onSearchPosters = {},
            onApplyPoster = {},
            onDismissPosters = {},
            onRemoveTorrent = {},
        )
    }
}
