package com.torrclient.rs.ui.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.torrclient.rs.core.player.PlayerTarget
import com.torrclient.rs.core.settings.PosterScale
import com.torrclient.rs.core.settings.UiModeOverride
import com.torrclient.rs.ui.state.SettingsUiState
import com.torrclient.rs.ui.theme.CinemaColors

@Composable
fun MobileSettingsScreen(
    state: SettingsUiState,
    onSelectPlayer: (PlayerTarget) -> Unit,
    onSetUsePlayShortcut: (Boolean) -> Unit,
    onSetAutoStartOnBoot: (Boolean) -> Unit,
    onSetUiModeOverride: (UiModeOverride) -> Unit,
    modifier: Modifier = Modifier,
    onSetPosterScale: (PosterScale) -> Unit = {},
    onSetKodiPlaylistEnabled: (Boolean) -> Unit = {},
) {
    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(CinemaColors.BgCanvas),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Text(
                text = "Внешний плеер",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = CinemaColors.TextPrimary,
            )
        }
        items(PlayerTarget.entries, key = { it.name }) { target ->
            val selected = target == state.selectedPlayer
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) CinemaColors.BgSurfaceRaised else CinemaColors.BgSurface)
                    .border(
                        1.dp,
                        if (selected) CinemaColors.AccentBrand else CinemaColors.BorderSubtle,
                        RoundedCornerShape(12.dp),
                    )
                    .clickable { onSelectPlayer(target) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(target.displayName, fontSize = 14.sp, color = CinemaColors.TextPrimary)
                Text(
                    text = if (selected) "Выбран" else target.packageName ?: "Chooser",
                    fontSize = 12.sp,
                    color = if (selected) CinemaColors.AccentBrand else CinemaColors.TextMuted,
                )
            }
        }

        item {
            Text(
                text = "Воспроизведение и интерфейс",
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                color = CinemaColors.TextPrimary,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        item {
            MobileSwitchRow(
                title = "Использовать короткий путь /play/{hash}/{id}",
                checked = state.usePlayShortcutPath,
                onCheckedChange = onSetUsePlayShortcut,
            )
        }
        item {
            MobileSwitchRow(
                title = "Плейлисты для Kodi 22+",
                checked = state.kodiPlaylistEnabled,
                onCheckedChange = onSetKodiPlaylistEnabled,
            )
        }
        item {
            MobileSwitchRow(
                title = "Автозапуск :server при загрузке устройства",
                checked = state.autoStartOnBoot,
                onCheckedChange = onSetAutoStartOnBoot,
            )
        }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CinemaColors.BgSurface)
                    .border(1.dp, CinemaColors.BorderSubtle, RoundedCornerShape(12.dp))
                    .clickable {
                        val values = PosterScale.entries
                        val next = values[(values.indexOf(state.posterScale) + 1) % values.size]
                        onSetPosterScale(next)
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Масштаб постеров", fontSize = 14.sp, color = CinemaColors.TextPrimary)
                Text(
                    text = "${state.posterScale.label} (${state.posterScale.columns})",
                    fontSize = 12.sp,
                    color = CinemaColors.AccentBrand,
                )
            }
        }
        item {
            Text(
                text = "Отладка: режим интерфейса",
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = CinemaColors.TextSecondary,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        items(UiModeOverride.entries, key = { it.name }) { mode ->
            val selected = mode == state.uiModeOverride
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) CinemaColors.BgSurfaceRaised else CinemaColors.BgSurface)
                    .border(
                        1.dp,
                        if (selected) CinemaColors.AccentBrand else CinemaColors.BorderSubtle,
                        RoundedCornerShape(12.dp),
                    )
                    .clickable { onSetUiModeOverride(mode) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(mode.label, fontSize = 14.sp, color = CinemaColors.TextPrimary)
                if (selected) Text("Активно", fontSize = 12.sp, color = CinemaColors.AccentBrand)
            }
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            ) {
                Text(
                    text = if (state.companionInfo.installed) {
                        "Локальный сервер v${state.companionInfo.versionName}"
                    } else {
                        "Локальный сервер: Не установлен"
                    },
                    fontSize = 12.sp,
                    color = CinemaColors.TextMuted,
                )
            }
        }
    }
}
