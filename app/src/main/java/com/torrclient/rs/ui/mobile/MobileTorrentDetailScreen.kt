package com.torrclient.rs.ui.mobile

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.size.Precision
import coil3.size.Size
import com.torrclient.rs.ui.common.PosterImage
import com.torrclient.rs.ui.state.TorrentDetailUiState
import com.torrclient.rs.ui.state.TorrentFileUi
import com.torrclient.rs.ui.theme.CinemaColors
import com.torrclient.rs.ui.theme.tnum
import com.torrclient.rs.ui.tv.TvInfoChip

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MobileTorrentDetailScreen(
    state: TorrentDetailUiState,
    onBack: () -> Unit,
    onPlayWithPreload: (TorrentFileUi) -> Unit,
    onLaunchPlaylist: () -> Unit,
    onDropFromRam: () -> Unit,
    onSearchPosters: () -> Unit,
    onApplyPoster: (String) -> Unit,
    onDismissPosters: () -> Unit,
    onMarkWatched: (Int) -> Unit,
    onClearWatched: (Int) -> Unit,
    onRemoveTorrent: () -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {},
) {
    BackHandler(onBack = onBack)
    var showMenuSheet by remember { mutableStateOf(false) }
    val torrent = state.torrent

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(CinemaColors.BgCanvas),
    ) {
        LazyColumn(
            contentPadding = PaddingValues(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item {
                Box(modifier = Modifier.fillMaxWidth()) {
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
                            alpha = 0.25f,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(260.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .background(
                                Brush.verticalGradient(
                                    listOf(CinemaColors.BgCanvas.copy(alpha = 0.2f), CinemaColors.BgCanvas),
                                ),
                            ),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Назад", tint = CinemaColors.TextPrimary)
                            }
                            IconButton(onClick = { showMenuSheet = true }) {
                                Icon(Icons.Rounded.MoreVert, contentDescription = "Действия", tint = CinemaColors.TextPrimary)
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Bottom) {
                            PosterImage(
                                posterUrl = torrent?.posterUrl.orEmpty(),
                                hash = state.hash,
                                title = torrent?.displayTitle ?: "Торрент",
                                modifier = Modifier.width(104.dp),
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = torrent?.displayTitle ?: "Загрузка…",
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CinemaColors.TextPrimary,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (torrent != null) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        TvInfoChip(torrent.sizeFormatted)
                                        torrent.badges.take(2).forEach { TvInfoChip(it, highlighted = true) }
                                    }
                                    Text(
                                        text = torrent.rawName,
                                        fontSize = 11.sp,
                                        color = CinemaColors.TextMuted,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        val resumeFile = state.files.firstOrNull { it.id == state.resumeFileId }
                            ?: state.files.firstOrNull()
                        val ctaText = when {
                            resumeFile == null -> "Загрузка файлов…"
                            state.files.any { it.isWatched || it.timecodeSec > 0.0 } -> "Продолжить · Файл ${resumeFile.id}"
                            else -> "Смотреть"
                        }
                        Button(
                            onClick = { if (resumeFile != null) onPlayWithPreload(resumeFile) },
                            enabled = resumeFile != null,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CinemaColors.AccentPure,
                                contentColor = CinemaColors.BgCanvas,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(ctaText, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            item {
                Text(
                    text = "Файлы (${state.files.size})",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CinemaColors.TextPrimary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            if (state.files.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(CinemaColors.BgSurface)
                            .border(1.dp, CinemaColors.BorderSubtle, RoundedCornerShape(12.dp))
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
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
                            OutlinedButton(onClick = onRetry) {
                                Text("Повторить", color = CinemaColors.TextPrimary)
                            }
                        }
                    }
                }
            } else {
                state.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(CinemaColors.StatusError.copy(alpha = 0.14f))
                                .border(1.dp, CinemaColors.StatusError.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = err,
                                color = CinemaColors.TextPrimary,
                                fontSize = 12.sp,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(onClick = onRetry) {
                                Text("Повторить", fontSize = 12.sp, color = CinemaColors.TextPrimary)
                            }
                        }
                    }
                }
            }

            items(state.files, key = { it.id }) { file ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(CinemaColors.BgSurface)
                        .border(1.dp, CinemaColors.BorderSubtle, RoundedCornerShape(12.dp))
                        .clickable { onPlayWithPreload(file) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    IconButton(
                        onClick = {
                            if (file.isWatched) onClearWatched(file.id) else onMarkWatched(file.id)
                        },
                        modifier = Modifier.size(32.dp),
                    ) {
                        if (file.isWatched) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = "Просмотрено", tint = CinemaColors.StatusOnline)
                        } else {
                            Text("${file.id}", style = MaterialTheme.typography.labelMedium.tnum(), color = CinemaColors.TextMuted)
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = file.displayName,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = CinemaColors.TextPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(file.sizeFormatted, style = MaterialTheme.typography.labelMedium.tnum(), color = CinemaColors.TextSecondary)
                            if (file.timecodeFormatted.isNotEmpty()) {
                                Text(file.timecodeFormatted, style = MaterialTheme.typography.labelMedium.tnum(), color = CinemaColors.AccentBrand)
                            }
                        }
                    }
                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Смотреть", tint = CinemaColors.TextSecondary)
                }
            }
        }

        if (showMenuSheet) {
            ModalBottomSheet(
                onDismissRequest = { showMenuSheet = false },
                containerColor = CinemaColors.BgSurface,
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MobileSheetRow("Сменить постер") { showMenuSheet = false; onSearchPosters() }
                    MobileSheetRow("Открыть плейлист M3U") { showMenuSheet = false; onLaunchPlaylist() }
                    MobileSheetRow("Выгрузить из RAM") { showMenuSheet = false; onDropFromRam() }
                    MobileSheetRow("Удалить торрент", destructive = true) { showMenuSheet = false; onRemoveTorrent() }
                    Spacer(Modifier.height(10.dp))
                }
            }
        }

        if (state.isSearchingPosters || state.posterCandidates.isNotEmpty()) {
            MobilePosterSearchSheet(
                isSearching = state.isSearchingPosters,
                candidates = state.posterCandidates,
                onSelect = onApplyPoster,
                onDismiss = onDismissPosters,
            )
        }
    }
}
