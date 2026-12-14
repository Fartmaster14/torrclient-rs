package com.torrclient.rs.ui.tv

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.torrclient.rs.core.network.AuthBlockStatus
import com.torrclient.rs.core.network.dto.PosterSearchItemDto
import com.torrclient.rs.ui.common.PosterImage
import com.torrclient.rs.ui.state.TorrentCardUi
import com.torrclient.rs.ui.theme.CinemaColors

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TvAuthGuardBanner(
    authBlock: AuthBlockStatus,
    onOpenServerAuth: () -> Unit,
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
            .background(CinemaColors.StatusError.copy(alpha = 0.18f))
            .border(1.dp, CinemaColors.StatusError.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = text,
            color = CinemaColors.TextPrimary,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(12.dp))
        Surface(
            onClick = onOpenServerAuth,
            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
            colors = ClickableSurfaceDefaults.colors(
                containerColor = CinemaColors.AccentPure,
                contentColor = CinemaColors.BgCanvas,
                focusedContainerColor = CinemaColors.AccentBrand,
                focusedContentColor = CinemaColors.TextPrimary,
            ),
        ) {
            Text(
                text = "Обновить логин/пароль",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun TvQuickActionsDrawer(
    torrent: TorrentCardUi,
    onDismiss: () -> Unit,
    onOpenDetail: () -> Unit,
    onChangePoster: () -> Unit,
    onDropFromRam: () -> Unit,
    onRemove: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val initialFocus = remember { FocusRequester() }
    LaunchedEffect(torrent.hash) { initialFocus.requestFocus() }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CinemaColors.BgOverlay),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(340.dp)
                .background(CinemaColors.BgSurface)
                .border(1.dp, CinemaColors.BorderSubtle)
                .padding(28.dp)
                .focusProperties {
                    onExit = { cancelFocusChange() }
                }
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = torrent.displayTitle,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = CinemaColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${torrent.sizeFormatted} • ${torrent.statLabel}",
                fontSize = 13.sp,
                color = CinemaColors.TextSecondary,
            )
            Spacer(modifier = Modifier.height(8.dp))

            TvDrawerButton("Открыть / Смотреть", primary = true, modifier = Modifier.focusRequester(initialFocus)) {
                onDismiss()
                onOpenDetail()
            }
            TvDrawerButton("Сменить постер") {
                onDismiss()
                onChangePoster()
            }
            TvDrawerButton("Выгрузить из RAM") {
                onDismiss()
                onDropFromRam()
            }
            TvDrawerButton("Удалить торрент", destructive = true) {
                onDismiss()
                onRemove()
            }
            Spacer(modifier = Modifier.weight(1f))
            TvDrawerButton("Закрыть", onClick = onDismiss)
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class, ExperimentalComposeUiApi::class)
@Composable
fun TvPosterPickerOverlay(
    isSearching: Boolean,
    candidates: List<PosterSearchItemDto>,
    onSelectPoster: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val closeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { closeFocus.requestFocus() } }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CinemaColors.BgOverlay)
            .padding(horizontal = 48.dp, vertical = 32.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Выбор постера",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CinemaColors.TextPrimary,
                )
                TvDrawerButton(
                    label = "Закрыть",
                    onClick = onDismiss,
                    modifier = Modifier
                        .width(140.dp)
                        .focusRequester(closeFocus),
                )
            }
            when {
                isSearching -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CinemaColors.AccentBrand)
                }
                candidates.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("Постеры не найдены", color = CinemaColors.TextSecondary, fontSize = 15.sp)
                }
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(5),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(8.dp),
                ) {
                    items(candidates, key = { "${it.poster}-${it.title}" }) { item ->
                        Surface(
                            onClick = { onSelectPoster(item.poster) },
                            scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                            shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = CinemaColors.BgSurfaceRaised,
                                contentColor = CinemaColors.TextSecondary,
                                focusedContainerColor = CinemaColors.AccentPure,
                                focusedContentColor = CinemaColors.BgCanvas,
                            ),
                            modifier = Modifier.padding(2.dp),
                        ) {
                            Column(modifier = Modifier.padding(6.dp)) {
                                PosterImage(
                                    posterUrl = item.poster,
                                    hash = item.poster,
                                    title = item.title,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(2f / 3f),
                                )
                                Text(
                                    text = item.title,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
internal fun TvDrawerButton(
    label: String,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val container = when {
        primary -> CinemaColors.AccentPure
        destructive -> CinemaColors.StatusError.copy(alpha = 0.2f)
        else -> CinemaColors.BgSurfaceRaised
    }
    val content = when {
        primary -> CinemaColors.BgCanvas
        destructive -> CinemaColors.StatusError
        else -> CinemaColors.TextPrimary
    }
    Surface(
        onClick = onClick,
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(8.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = container,
            contentColor = content,
            focusedContainerColor = if (destructive) CinemaColors.StatusError else CinemaColors.AccentPure,
            focusedContentColor = if (destructive) CinemaColors.TextPrimary else CinemaColors.BgCanvas,
        ),
        modifier = modifier.fillMaxWidth(),
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}
