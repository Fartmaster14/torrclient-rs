package com.torrclient.rs.ui.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.torrclient.rs.ui.state.PreloadUiState
import com.torrclient.rs.ui.theme.CinemaColors
import com.torrclient.rs.ui.theme.CinemaTheme
import com.torrclient.rs.ui.theme.tnum

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TvPreloadOverlay(
    state: PreloadUiState,
    onLaunchNow: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!state.isVisible) return
    BackHandler(onBack = onCancel)
    val cancelFocus = remember { FocusRequester() }
    LaunchedEffect(state.isVisible) {
        runCatching { cancelFocus.requestFocus() }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(CinemaColors.BgOverlay),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(520.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(CinemaColors.BgSurface)
                .border(1.dp, CinemaColors.BorderSubtle, RoundedCornerShape(16.dp))
                .padding(28.dp)
                .focusProperties {
                    onExit = { cancelFocusChange() }
                }
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = state.title,
                fontSize = 18.sp,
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
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp)),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = state.speedFormatted,
                    style = MaterialTheme.typography.bodyMedium.tnum(),
                    color = CinemaColors.TextPrimary,
                )
                Text(
                    text = state.bufferFormatted,
                    style = MaterialTheme.typography.bodyMedium.tnum(),
                    color = CinemaColors.TextSecondary,
                )
                Text(
                    text = "Пиры ${state.activePeers}/${state.totalPeers} (сиды ${state.connectedSeeders})",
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
                        .height(6.dp)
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
            Spacer(modifier = Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TvDrawerButton(
                    label = "Запустить",
                    primary = true,
                    modifier = Modifier
                        .weight(1f)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = FocusRequester.Cancel
                            left = FocusRequester.Cancel
                        },
                    onClick = onLaunchNow,
                )
                TvDrawerButton(
                    label = "Отмена",
                    modifier = Modifier
                        .weight(1f)
                        .focusProperties {
                            up = FocusRequester.Cancel
                            down = FocusRequester.Cancel
                            right = FocusRequester.Cancel
                        }
                        .focusRequester(cancelFocus),
                    onClick = onCancel,
                )
            }
        }
    }
}

@Preview(widthDp = 960, heightDp = 540)
@Composable
private fun TvPreloadOverlayPreview() {
    CinemaTheme {
        TvPreloadOverlay(
            state = PreloadUiState(
                isVisible = true,
                title = "Dune: Part Two (2024)",
                statString = "Torrent preload",
                progressFraction = 0.62f,
                loadedBytes = 41_943_040L,
                preloadTargetBytes = 67_108_864L,
                downloadSpeedBytesPerSec = 14_500_000.0,
                activePeers = 16,
                totalPeers = 38,
                connectedSeeders = 12,
                cachePieceFlags = List(24) { it < 15 },
            ),
            onLaunchNow = {},
            onCancel = {},
        )
    }
}
