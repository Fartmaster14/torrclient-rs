package com.torrclient.rs.ui.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.torrclient.rs.core.intent.IncomingLinkHandler
import com.torrclient.rs.core.network.AuthBlockStatus
import com.torrclient.rs.core.network.dto.PosterSearchItemDto
import com.torrclient.rs.core.profiles.ServerProfile
import com.torrclient.rs.ui.common.PosterImage
import com.torrclient.rs.ui.state.PreloadUiState
import com.torrclient.rs.ui.theme.CinemaColors
import com.torrclient.rs.ui.theme.tnum

@Composable
fun MobileAuthGuardBanner(
    authBlock: AuthBlockStatus,
    onUpdateCredentials: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (authBlock is AuthBlockStatus.None) return
    val text = when (authBlock) {
        is AuthBlockStatus.Unauthorized -> authBlock.message
        is AuthBlockStatus.RateLimited -> "${authBlock.message} (${authBlock.retryAfterSec}s)"
        AuthBlockStatus.None -> ""
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CinemaColors.StatusError.copy(alpha = 0.16f))
            .border(1.dp, CinemaColors.StatusError.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, fontSize = 12.sp, color = CinemaColors.TextPrimary, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Button(
            onClick = onUpdateCredentials,
            colors = ButtonDefaults.buttonColors(
                containerColor = CinemaColors.AccentPure,
                contentColor = CinemaColors.BgCanvas,
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Text("Логин", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MobilePreloadSheet(
    state: PreloadUiState,
    onLaunchNow: () -> Unit,
    onCancel: () -> Unit,
) {
    if (!state.isVisible) return
    ModalBottomSheet(
        onDismissRequest = onCancel,
        containerColor = CinemaColors.BgSurface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = state.title,
                fontSize = 17.sp,
                fontWeight = FontWeight.SemiBold,
                color = CinemaColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = state.statString.ifBlank { "Буферизация…" },
                fontSize = 13.sp,
                color = CinemaColors.StatusBuffering,
            )
            LinearProgressIndicator(
                progress = { state.progressFraction },
                color = CinemaColors.AccentBrand,
                trackColor = CinemaColors.BgSurfaceRaised,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp)),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(state.speedFormatted, style = MaterialTheme.typography.bodyMedium.tnum(), color = CinemaColors.TextPrimary)
                Text(state.bufferFormatted, style = MaterialTheme.typography.bodyMedium.tnum(), color = CinemaColors.TextSecondary)
                Text(
                    "Пиры ${state.activePeers}/${state.totalPeers}",
                    style = MaterialTheme.typography.bodyMedium.tnum(),
                    color = CinemaColors.TextSecondary,
                )
            }
            if (state.cachePieceFlags.isNotEmpty()) {
                val flags = state.cachePieceFlags
                val filledColor = CinemaColors.AccentBrand
                val emptyColor = CinemaColors.BgSurfaceRaised
                Spacer(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .drawBehind {
                            val count = flags.size
                            val gapPx = 2.dp.toPx()
                            val cornerPx = 2.dp.toPx()
                            val cellWidth = ((size.width - gapPx * (count - 1).coerceAtLeast(0)) / count).coerceAtLeast(1f)
                            for (i in 0 until count) {
                                val x = i * (cellWidth + gapPx)
                                drawRoundRect(
                                    color = if (flags[i]) filledColor else emptyColor,
                                    topLeft = Offset(x, 0f),
                                    size = Size(cellWidth, size.height),
                                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                                )
                            }
                        },
                )
            }
            state.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                Text(
                    text = err,
                    fontSize = 12.sp,
                    color = CinemaColors.StatusError,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f).height(48.dp)) {
                    Text("Отмена", color = CinemaColors.TextPrimary)
                }
                Button(
                    onClick = onLaunchNow,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CinemaColors.AccentPure,
                        contentColor = CinemaColors.BgCanvas,
                    ),
                    modifier = Modifier.weight(1f).height(48.dp),
                ) {
                    Text("Смотреть", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MobileAddTorrentSheet(
    onDismiss: () -> Unit,
    onAddMagnet: (String) -> Unit,
    onPickTorrentFile: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    val initialMagnet = remember {
        IncomingLinkHandler.extractMagnetFromText(clipboard.getText()?.text).orEmpty()
    }
    var magnet by remember { mutableStateOf(initialMagnet) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.BgSurface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "Добавить торрент",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = CinemaColors.TextPrimary,
            )
            OutlinedTextField(
                value = magnet,
                onValueChange = { magnet = it },
                label = { Text("magnet:?xt=urn:btih:...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = {
                        onDismiss()
                        onPickTorrentFile()
                    },
                    modifier = Modifier.weight(1f).height(48.dp),
                ) {
                    Text("Файл .torrent", color = CinemaColors.TextPrimary)
                }
                Button(
                    onClick = {
                        if (magnet.isNotBlank()) {
                            onAddMagnet(magnet)
                            onDismiss()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CinemaColors.AccentPure,
                        contentColor = CinemaColors.BgCanvas,
                    ),
                    modifier = Modifier.weight(1f).height(48.dp),
                ) {
                    Text("Добавить", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MobileQuickProfileSheet(
    profiles: List<ServerProfile>,
    activeProfile: ServerProfile,
    localServerRunning: Boolean,
    onSwitchProfile: (String) -> Unit,
    onStartLocal: () -> Unit,
    onStopLocal: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.BgSurface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Сервер", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = CinemaColors.TextPrimary)
            if (activeProfile.isLocal) {
                Button(
                    onClick = {
                        if (localServerRunning) onStopLocal() else onStartLocal()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (localServerRunning) CinemaColors.StatusError else CinemaColors.AccentPure,
                        contentColor = if (localServerRunning) CinemaColors.TextPrimary else CinemaColors.BgCanvas,
                    ),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Text(if (localServerRunning) "Остановить :server" else "Запустить :server", fontWeight = FontWeight.SemiBold)
                }
            }
            profiles.forEach { profile ->
                val selected = profile.id == activeProfile.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) CinemaColors.BgSurfaceRaised else CinemaColors.BgCanvas)
                        .border(
                            1.dp,
                            if (selected) CinemaColors.AccentBrand else CinemaColors.BorderSubtle,
                            RoundedCornerShape(12.dp),
                        )
                        .clickable {
                            onSwitchProfile(profile.id)
                            onDismiss()
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (selected) CinemaColors.StatusOnline else CinemaColors.TextMuted),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(profile.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = CinemaColors.TextPrimary)
                        Text(profile.url, fontSize = 12.sp, color = CinemaColors.TextSecondary, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MobilePosterSearchSheet(
    isSearching: Boolean,
    candidates: List<PosterSearchItemDto>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = CinemaColors.BgSurface,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Выбрать постер", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = CinemaColors.TextPrimary)
            when {
                isSearching -> Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CinemaColors.AccentBrand)
                }
                candidates.isEmpty() -> Text("Постеры не найдены", color = CinemaColors.TextSecondary)
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.height(340.dp),
                ) {
                    items(candidates, key = { "${it.poster}-${it.title}" }) { item ->
                        PosterImage(
                            posterUrl = item.poster,
                            hash = item.poster,
                            title = item.title,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(2f / 3f)
                                .clickable { onSelect(item.poster) },
                        )
                    }
                }
            }
        }
    }
}
