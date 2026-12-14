package com.torrclient.rs.ui.tv

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import com.torrclient.rs.core.player.CompanionServerInfo
import com.torrclient.rs.core.player.PlayerTarget
import com.torrclient.rs.core.settings.PosterScale
import com.torrclient.rs.core.settings.UiModeOverride
import com.torrclient.rs.ui.state.SettingsUiState
import com.torrclient.rs.ui.theme.CinemaColors
import com.torrclient.rs.ui.theme.CinemaTheme

private enum class SettingsPane {
    ROOT,
    PLAYER,
}

@Composable
fun TvSettingsScreen(
    state: SettingsUiState,
    onSelectPlayer: (PlayerTarget) -> Unit,
    onSetUsePlayShortcut: (Boolean) -> Unit,
    onSetAutoStartOnBoot: (Boolean) -> Unit,
    onSetUiModeOverride: (UiModeOverride) -> Unit,
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
    onSetPosterScale: (PosterScale) -> Unit = {},
    onSetKodiPlaylistEnabled: (Boolean) -> Unit = {},
) {
    var pane by remember { mutableStateOf(SettingsPane.ROOT) }

    val panelTitle = when (pane) {
        SettingsPane.ROOT -> "Настройки"
        SettingsPane.PLAYER -> "Внешний плеер"
    }
    val panelSubtitle = when (pane) {
        SettingsPane.ROOT -> null
        SettingsPane.PLAYER -> "Выбор приложения для видео"
    }

    TvDockedPanel(
        title = panelTitle,
        subtitle = panelSubtitle,
        onBack = {
            if (pane == SettingsPane.ROOT) {
                onBack()
            } else {
                pane = SettingsPane.ROOT
            }
        },
        modifier = modifier,
    ) {
        when (pane) {
            SettingsPane.ROOT -> {
                item(key = "section_playback") {
                    TvSectionHeader("Воспроизведение")
                }
                item(key = "external_player") {
                    TvActionCard(
                        title = "Внешний плеер",
                        subtitle = "Приложение для запуска потоков",
                        trailingText = state.selectedPlayer.displayName,
                        leadingIcon = Icons.Rounded.PlayCircle,
                        onClick = { pane = SettingsPane.PLAYER },
                    )
                }
                item(key = "stream_format") {
                    TvActionCard(
                        title = "Формат ссылки потока",
                        subtitle = if (state.usePlayShortcutPath) {
                            "Короткий путь /play/{hash}/{id}"
                        } else {
                            "Полный путь /stream/{имя}?link=..."
                        },
                        trailingText = if (state.usePlayShortcutPath) "/play/..." else "/stream/...",
                        leadingIcon = Icons.Rounded.Link,
                        onClick = { onSetUsePlayShortcut(!state.usePlayShortcutPath) },
                    )
                }
                item(key = "kodi_playlist") {
                    TvActionCard(
                        title = "Плейлисты для Kodi 22+",
                        subtitle = if (state.kodiPlaylistEnabled) {
                            "M3U при нескольких файлах или внешних субтитрах"
                        } else {
                            "Всегда прямая ссылка потока"
                        },
                        trailingText = if (state.kodiPlaylistEnabled) "Вкл" else "Выкл",
                        leadingIcon = Icons.AutoMirrored.Rounded.PlaylistPlay,
                        onClick = { onSetKodiPlaylistEnabled(!state.kodiPlaylistEnabled) },
                    )
                }

                item(key = "section_app") {
                    TvSectionHeader("Приложение")
                }
                item(key = "autostart_boot") {
                    TvActionCard(
                        title = "Автозапуск локального сервера",
                        subtitle = "Запускать при включении устройства",
                        trailingText = if (state.autoStartOnBoot) "Вкл" else "Выкл",
                        leadingIcon = Icons.Rounded.PowerSettingsNew,
                        onClick = { onSetAutoStartOnBoot(!state.autoStartOnBoot) },
                    )
                }
                item(key = "poster_scale") {
                    TvActionCard(
                        title = "Масштаб постеров",
                        subtitle = "Колонок в библиотеке: ${state.posterScale.columns}",
                        trailingText = state.posterScale.label,
                        leadingIcon = Icons.Rounded.GridView,
                        onClick = {
                            val values = PosterScale.entries
                            val next = values[(values.indexOf(state.posterScale) + 1) % values.size]
                            onSetPosterScale(next)
                        },
                    )
                }
                item(key = "ui_mode") {
                    TvActionCard(
                        title = "Режим интерфейса",
                        subtitle = "Переключение раскладки TV / Смартфон",
                        trailingText = state.uiModeOverride.label,
                        leadingIcon = Icons.Rounded.Devices,
                        onClick = {
                            val values = UiModeOverride.entries
                            val next = values[(values.indexOf(state.uiModeOverride) + 1) % values.size]
                            onSetUiModeOverride(next)
                        },
                    )
                }

                item(key = "version_footer") {
                    val footer = if (state.companionInfo.installed) {
                        "Локальный сервер v${state.companionInfo.versionName}"
                    } else {
                        "Локальный сервер: Не установлен"
                    }
                    Text(
                        text = footer,
                        fontSize = 12.sp,
                        color = CinemaColors.TextMuted,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    )
                }
            }

            SettingsPane.PLAYER -> {
                items(PlayerTarget.entries, key = { it.name }) { target ->
                    val selected = target == state.selectedPlayer
                    TvActionCard(
                        title = target.displayName,
                        subtitle = target.packageName ?: "Системный выбор приложения",
                        trailingText = if (selected) "Выбран" else null,
                        selected = selected,
                        onClick = {
                            onSelectPlayer(target)
                            pane = SettingsPane.ROOT
                        },
                    )
                }
            }
        }
    }
}

@Preview(widthDp = 960, heightDp = 540)
@Composable
private fun TvSettingsScreenPreview() {
    CinemaTheme {
        TvSettingsScreen(
            state = SettingsUiState(
                selectedPlayer = PlayerTarget.VIMU,
                companionInfo = CompanionServerInfo(installed = true, versionName = "0.1.0", versionCode = 1L),
            ),
            onSelectPlayer = {},
            onSetUsePlayShortcut = {},
            onSetAutoStartOnBoot = {},
            onSetUiModeOverride = {},
        )
    }
}
