package com.torrclient.rs.ui.tv

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccessibilityNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import com.torrclient.rs.core.installer.CompanionInstallReceiver
import com.torrclient.rs.core.installer.CompanionInstallState
import com.torrclient.rs.core.network.AuthBlockStatus
import com.torrclient.rs.core.player.CompanionServerInfo
import com.torrclient.rs.core.player.KeepAliveStatusHelper
import com.torrclient.rs.core.profiles.ServerProfile
import com.torrclient.rs.ui.common.BtSetsOptions
import com.torrclient.rs.ui.common.Formatters
import com.torrclient.rs.ui.state.ServerAdminUiState
import com.torrclient.rs.ui.theme.CinemaColors
import com.torrclient.rs.ui.theme.CinemaTheme
import com.torrclient.rs.ui.theme.tnum
import java.util.Locale
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.collectLatest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private enum class ServerPane {
    ROOT,
    KEEP_ALIVE,
    BTSETS,
    BTSETS_CACHE,
    BTSETS_NETWORK,
    BTSETS_MISC,
    DIAGNOSTICS,
    PROFILES,
}

private enum class BtEditField(
    val key: String,
    val title: String,
    val hint: String,
    val isPort: Boolean = false,
) {
    SAVE_PATH("TorrentsSavePath", "Путь дискового кэша", "/storage/emulated/0/..."),
    PEERS_PORT("PeersListenPort", "Порт входящих пиров", "0..65535 (0 = Авто)", isPort = true),
    TRACKERS_LIST_URL("TrackersListURL", "URL списка трекеров", "https://..."),
    DEFAULT_TRACKERS("DefaultTrackers", "Трекеры по умолчанию", "udp://..."),
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TvServerScreen(
    state: ServerAdminUiState,
    onRefresh: () -> Unit,
    onStartLocal: () -> Unit,
    onStopLocal: () -> Unit,
    onSwitchProfile: (String) -> Unit,
    onSaveProfile: (String?, String, String, String, String?) -> Unit,
    onDeleteProfile: (String) -> Unit,
    onUpdateAuth: (String, String?) -> Unit,
    onTrustCertPin: () -> Unit,
    onDismissCertPin: () -> Unit,
    onRestartServer: () -> Unit,
    onCheckUpdates: () -> Unit,
    onApplyUpdate: () -> Unit,
    onSpeedTest: () -> Unit,
    onUpdateBtSetsPatch: (JsonObject) -> Unit,
    onResetSettingsDefault: () -> Unit,
    onSetManifestUrl: (String) -> Unit = {},
    onSaveManifestUrlAndCheck: (String) -> Unit = {},
    onInstallCompanion: () -> Unit = {},
    onResetInstallState: () -> Unit = {},
    onRefreshKeepAlive: () -> Unit = {},
    onSetRootKeepAlive: (Boolean) -> Unit = {},
    onResumeCheckInstallPermission: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    onBack: () -> Unit = {},
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentRefreshKeepAlive by rememberUpdatedState(onRefreshKeepAlive)
    val currentOnResumeCheckInstallPermission by rememberUpdatedState(onResumeCheckInstallPermission)
    var pane by remember { mutableStateOf(ServerPane.ROOT) }
    var showAddProfile by remember { mutableStateOf(false) }
    var showCredentialsSheet by remember { mutableStateOf(false) }
    var showManifestDialog by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var editingBtField by remember { mutableStateOf<BtEditField?>(null) }
    var manualFallbackUrl by remember { mutableStateOf<String?>(null) }
    var keepAliveError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        onRefresh()
        onRefreshKeepAlive()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                currentRefreshKeepAlive()
                val canInstall = Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                    context.packageManager.canRequestPackageInstalls()
                currentOnResumeCheckInstallPermission(canInstall)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val serverOnline = state.localServerRunning || state.serverEchoVersion.isNotBlank()
    val panelTitle = when (pane) {
        ServerPane.ROOT -> "Сервер"
        ServerPane.KEEP_ALIVE -> "Удержание в фоне"
        ServerPane.BTSETS -> "Настройки сервера"
        ServerPane.BTSETS_CACHE -> "Кэш и буфер"
        ServerPane.BTSETS_NETWORK -> "Сеть и BitTorrent"
        ServerPane.BTSETS_MISC -> "Прочее"
        ServerPane.DIAGNOSTICS -> "Диагностика и обслуживание"
        ServerPane.PROFILES -> "Профили серверов"
    }
    val panelSubtitle = when (pane) {
        ServerPane.ROOT -> "${state.activeProfile.name} • ${if (serverOnline) "В сети" else "Недоступен"}"
        ServerPane.KEEP_ALIVE,
        ServerPane.BTSETS,
        ServerPane.BTSETS_CACHE,
        ServerPane.BTSETS_NETWORK,
        ServerPane.BTSETS_MISC,
        -> state.activeProfile.name
        ServerPane.DIAGNOSTICS -> state.serverEchoVersion.ifBlank { state.activeProfile.url }
        ServerPane.PROFILES -> "Активен: ${state.activeProfile.name}"
    }

    val hasModalOpen = state.pendingCertPinPrompt != null ||
        showCredentialsSheet ||
        showAddProfile ||
        showManifestDialog ||
        editingBtField != null ||
        showResetConfirm

    Box(modifier = modifier.fillMaxSize()) {
        TvDockedPanel(
            title = panelTitle,
            subtitle = panelSubtitle,
            trapFocus = !hasModalOpen,
            onBack = {
                pane = when (pane) {
                    ServerPane.ROOT -> {
                        onBack()
                        return@TvDockedPanel
                    }
                    ServerPane.BTSETS_CACHE,
                    ServerPane.BTSETS_NETWORK,
                    ServerPane.BTSETS_MISC,
                    -> ServerPane.BTSETS
                    ServerPane.KEEP_ALIVE,
                    ServerPane.BTSETS,
                    ServerPane.DIAGNOSTICS,
                    ServerPane.PROFILES,
                    -> ServerPane.ROOT
                }
            },
        ) {
            if (state.authBlock !is AuthBlockStatus.None) {
                item(key = "auth_guard") {
                    TvAuthGuardBanner(
                        authBlock = state.authBlock,
                        onOpenServerAuth = { showCredentialsSheet = true },
                    )
                }
            }

            if (!state.errorMessage.isNullOrBlank() || !state.statusMessage.isNullOrBlank()) {
                item(key = "status_banner") {
                    val isErr = !state.errorMessage.isNullOrBlank()
                    Text(
                        text = state.errorMessage ?: state.statusMessage.orEmpty(),
                        fontSize = 13.sp,
                        color = if (isErr) CinemaColors.StatusError else CinemaColors.StatusOnline,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(CinemaColors.BgSurfaceRaised)
                            .border(1.dp, CinemaColors.BorderSubtle, RoundedCornerShape(10.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }

            when (pane) {
                ServerPane.ROOT -> {
                    if (state.activeProfile.isLocal) {
                        item(key = "local_server") {
                            val localRunning = state.localServerRunning || state.serverEchoVersion.isNotBlank()
                            if (state.companionInfo.installed || localRunning) {
                                val title = if (state.companionInfo.installed) {
                                    "Локальный сервер v${state.companionInfo.versionName}"
                                } else {
                                    "Локальный сервер"
                                }
                                TvActionCard(
                                    title = title,
                                    subtitle = if (localRunning) "Нажмите, чтобы остановить" else "Нажмите, чтобы запустить",
                                    trailingText = if (localRunning) "Запущен" else "Остановлен",
                                    leadingIcon = Icons.Rounded.PowerSettingsNew,
                                    statusDotColor = if (localRunning) CinemaColors.StatusOnline else CinemaColors.StatusError,
                                    onClick = { if (localRunning) onStopLocal() else onStartLocal() },
                                )
                            } else {
                                val installSubtitle = formatInstallSubtitle(state.installState, manualFallbackUrl, state.manifestUrl)
                                val installTrailing = formatInstallTrailing(state.installState)
                                TvActionCard(
                                    title = "Установить локальный сервер",
                                    subtitle = installSubtitle,
                                    trailingText = installTrailing,
                                    leadingIcon = Icons.Rounded.Download,
                                    statusDotColor = CinemaColors.StatusError,
                                    onClick = {
                                        when (val ins = state.installState) {
                                            is CompanionInstallState.NeedsInstallPermission -> {
                                                if (!CompanionInstallReceiver.openUnknownSourcesSettings(context)) {
                                                    manualFallbackUrl = ins.fallbackUrl
                                                }
                                            }
                                            is CompanionInstallState.Failed -> {
                                                manualFallbackUrl = null
                                                onResetInstallState()
                                                onInstallCompanion()
                                            }
                                            else -> {
                                                manualFallbackUrl = null
                                                onInstallCompanion()
                                            }
                                        }
                                    },
                                )
                            }
                        }

                        val companionUpd = state.availableCompanionUpdate
                        if (state.companionInfo.installed && companionUpd != null && companionUpd.versionCode > state.companionInfo.versionCode) {
                            item(key = "companion_update") {
                                val isBusyInstall = state.installState !is CompanionInstallState.Idle &&
                                    state.installState !is CompanionInstallState.Installed &&
                                    state.installState !is CompanionInstallState.Failed
                                TvActionCard(
                                    title = "Обновить локальный сервер (v${companionUpd.version})",
                                    subtitle = if (isBusyInstall) {
                                        formatInstallSubtitle(state.installState, manualFallbackUrl, state.manifestUrl)
                                    } else {
                                        "Доступна новая версия companion-сервера"
                                    },
                                    trailingText = formatInstallTrailing(state.installState),
                                    leadingIcon = Icons.Rounded.SystemUpdate,
                                    selected = true,
                                    onClick = {
                                        when (val ins = state.installState) {
                                            is CompanionInstallState.NeedsInstallPermission -> {
                                                if (!CompanionInstallReceiver.openUnknownSourcesSettings(context)) {
                                                    manualFallbackUrl = ins.fallbackUrl
                                                }
                                            }
                                            else -> onInstallCompanion()
                                        }
                                    },
                                )
                            }
                        }
                        if (state.activeProfile.isLocal && state.companionInfo.installed) {
                            item(key = "nav_keep_alive") {
                                val ka = state.keepAliveStatus
                                val activeLayers = listOf(
                                    ka.batteryExempt,
                                    ka.accessibilityEnabled,
                                    ka.rootKeepAliveEnabled,
                                ).count { it }
                                TvActionCard(
                                    title = "Удержание в фоне",
                                    subtitle = "Защита companion-сервера от выгрузки (LMK / Doze)",
                                    trailingText = "$activeLayers/3 ›",
                                    leadingIcon = Icons.Rounded.Security,
                                    statusDotColor = if (activeLayers > 0) CinemaColors.StatusOnline else CinemaColors.StatusBuffering,
                                    onClick = {
                                        keepAliveError = null
                                        pane = ServerPane.KEEP_ALIVE
                                    },
                                )
                            }
                        }
                    }

                    item(key = "nav_btsets") {
                        val subtitle = state.btSets?.let { sets ->
                            val storage = if (sets.UseDisk) "Диск" else "RAM"
                            "${Formatters.formatBytes(sets.CacheSize)} • $storage"
                        } ?: "Параметры кэша и сети"
                        TvActionCard(
                            title = "Настройки сервера",
                            subtitle = subtitle,
                            trailingText = "›",
                            leadingIcon = Icons.Rounded.Tune,
                            onClick = { pane = ServerPane.BTSETS },
                        )
                    }

                    item(key = "nav_diagnostics") {
                        val subtitle = state.networkStatus?.let { net ->
                            "Пиры ${net.activePeers}/${net.totalPeers} • UPnP ${net.upnpState}"
                        } ?: "Статус, спидтест и обновления"
                        TvActionCard(
                            title = "Диагностика и обслуживание",
                            subtitle = subtitle,
                            trailingText = "›",
                            leadingIcon = Icons.Rounded.NetworkCheck,
                            onClick = { pane = ServerPane.DIAGNOSTICS },
                        )
                    }

                    item(key = "section_connection") {
                        TvSectionHeader("Подключение")
                    }

                    item(key = "nav_profiles") {
                        TvActionCard(
                            title = "Профили серверов",
                            subtitle = state.activeProfile.url,
                            trailingText = state.activeProfile.name,
                            statusDotColor = if (serverOnline) CinemaColors.StatusOnline else CinemaColors.StatusError,
                            onClick = { pane = ServerPane.PROFILES },
                        )
                    }

                    item(key = "auth_credentials") {
                        TvActionCard(
                            title = "Авторизация",
                            subtitle = if (state.activeProfile.username.isNotBlank()) {
                                "Логин: ${state.activeProfile.username}"
                            } else {
                                "Без логина и пароля"
                            },
                            trailingText = "Изменить",
                            leadingIcon = Icons.Rounded.Key,
                            onClick = { showCredentialsSheet = true },
                        )
                    }
                }

                ServerPane.KEEP_ALIVE -> {
                    val ka = state.keepAliveStatus
                    keepAliveError?.let { err ->
                        item(key = "keep_alive_err") {
                            Text(
                                text = err,
                                fontSize = 13.sp,
                                color = CinemaColors.StatusError,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(CinemaColors.BgSurfaceRaised)
                                    .border(1.dp, CinemaColors.BorderSubtle, RoundedCornerShape(10.dp))
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                            )
                        }
                    }
                    item(key = "ka_battery") {
                        TvActionCard(
                            title = "Оптимизация батареи",
                            subtitle = "Разрешить фоновую работу companion-сервера без Doze",
                            trailingText = if (ka.batteryExempt) "Отключена" else "Ограничено",
                            leadingIcon = Icons.Rounded.BatteryChargingFull,
                            statusDotColor = if (ka.batteryExempt) CinemaColors.StatusOnline else CinemaColors.StatusError,
                            onClick = {
                                keepAliveError = if (!KeepAliveStatusHelper.openBatteryExemption(context)) {
                                    "Настройки батареи недоступны на этой прошивке"
                                } else {
                                    null
                                }
                            },
                        )
                    }
                    item(key = "ka_accessibility") {
                        TvActionCard(
                            title = "Служба спецвозможностей",
                            subtitle = "Zero-CPU служба: перезапускает сервер после выгрузки LMK",
                            trailingText = if (ka.accessibilityEnabled) "Вкл" else "Выкл",
                            leadingIcon = Icons.Rounded.AccessibilityNew,
                            statusDotColor = if (ka.accessibilityEnabled) CinemaColors.StatusOnline else CinemaColors.StatusError,
                            onClick = {
                                keepAliveError = if (!KeepAliveStatusHelper.openAccessibilitySettings(context)) {
                                    "Экран спецвозможностей недоступен на этой прошивке"
                                } else {
                                    null
                                }
                            },
                        )
                    }
                    item(key = "ka_root") {
                        TvActionCard(
                            title = "Root-удержание (su)",
                            subtitle = "oom_score_adj -900, deviceidle whitelist и appops (нужен root)",
                            trailingText = if (ka.rootKeepAliveEnabled) "Вкл" else "Выкл",
                            leadingIcon = Icons.Rounded.Security,
                            statusDotColor = if (ka.rootKeepAliveEnabled) CinemaColors.StatusOnline else null,
                            onClick = { onSetRootKeepAlive(!ka.rootKeepAliveEnabled) },
                        )
                    }
                }

                ServerPane.BTSETS -> {
                    val sets = state.btSets
                    if (sets == null) {
                        item(key = "btsets_empty") {
                            TvActionCard(
                                title = "Загрузить настройки",
                                subtitle = "Нет ответа от сервера",
                                leadingIcon = Icons.Rounded.Refresh,
                                onClick = onRefresh,
                            )
                        }
                    } else {
                        item(key = "btsets_cache") {
                            val storage = if (sets.UseDisk) "Диск" else "RAM"
                            TvActionCard(
                                title = "Кэш и буфер",
                                subtitle = "${Formatters.formatBytes(sets.CacheSize)} • $storage • Предзагрузка ${sets.PreloadCache}%",
                                trailingText = "›",
                                leadingIcon = Icons.Rounded.Tune,
                                onClick = { pane = ServerPane.BTSETS_CACHE },
                            )
                        }
                        item(key = "btsets_network") {
                            val portText = if (sets.PeersListenPort == 0) "Авто" else "${sets.PeersListenPort}"
                            TvActionCard(
                                title = "Сеть и BitTorrent",
                                subtitle = "Соединений ${sets.ConnectionsLimit} • Порт $portText",
                                trailingText = "›",
                                leadingIcon = Icons.Rounded.NetworkCheck,
                                onClick = { pane = ServerPane.BTSETS_NETWORK },
                            )
                        }
                        item(key = "btsets_misc") {
                            TvActionCard(
                                title = "Прочее",
                                subtitle = "Таймкоды • Режим отклика • Отладка",
                                trailingText = "›",
                                leadingIcon = Icons.Rounded.Dns,
                                onClick = { pane = ServerPane.BTSETS_MISC },
                            )
                        }
                        item(key = "reset_default") {
                            TvActionCard(
                                title = "Сбросить по умолчанию",
                                subtitle = "Вернуть стандартные параметры сервера",
                                destructive = true,
                                onClick = { showResetConfirm = true },
                            )
                        }
                    }
                }

                ServerPane.BTSETS_CACHE -> {
                    val sets = state.btSets
                    val canEditBt = !state.isBusy
                    if (sets != null) {
                        item(key = "cache_size") {
                            val nextSize = BtSetsOptions.nextPreset(sets.CacheSize, BtSetsOptions.cacheSizePresets)
                            TvActionCard(
                                title = "Размер кэша",
                                subtitle = "Объём буфера для активных торрентов",
                                trailingText = Formatters.formatBytes(sets.CacheSize),
                                onClick = { if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("CacheSize", nextSize) }) },
                            )
                        }
                        item(key = "reader_read_ahead") {
                            val next = BtSetsOptions.nextPreset(sets.ReaderReadAHead, BtSetsOptions.readAheadPresets)
                            TvActionCard(
                                title = "Опережающее чтение (ReadAHead)",
                                subtitle = "Доля кэша под чтение вперёд",
                                trailingText = "${sets.ReaderReadAHead}%",
                                onClick = { if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("ReaderReadAHead", next) }) },
                            )
                        }
                        item(key = "preload_cache") {
                            val next = BtSetsOptions.nextPreset(sets.PreloadCache, BtSetsOptions.preloadCachePresets)
                            TvActionCard(
                                title = "Предзагрузка буфера",
                                subtitle = "Процент кэша до старта плеера",
                                trailingText = "${sets.PreloadCache}%",
                                onClick = { if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("PreloadCache", next) }) },
                            )
                        }
                        item(key = "use_disk") {
                            TvActionCard(
                                title = "Дисковый кэш",
                                subtitle = "Использовать накопитель вместо RAM",
                                trailingText = if (sets.UseDisk) "Вкл" else "Выкл",
                                onClick = { if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("UseDisk", !sets.UseDisk) }) },
                            )
                        }
                        if (sets.UseDisk) {
                            item(key = "torrents_save_path") {
                                TvActionCard(
                                    title = "Путь дискового кэша",
                                    subtitle = sets.TorrentsSavePath.ifBlank { "По умолчанию" },
                                    trailingText = "Изменить",
                                    onClick = { if (canEditBt) editingBtField = BtEditField.SAVE_PATH },
                                )
                            }
                            item(key = "remove_cache_on_drop") {
                                TvActionCard(
                                    title = "Удалять кэш при выгрузке",
                                    subtitle = "Очищать дисковый кэш после drop",
                                    trailingText = if (sets.RemoveCacheOnDrop) "Да" else "Нет",
                                    onClick = {
                                        if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("RemoveCacheOnDrop", !sets.RemoveCacheOnDrop) })
                                    },
                                )
                            }
                        }
                    }
                }

                ServerPane.BTSETS_NETWORK -> {
                    val sets = state.btSets
                    val canEditBt = !state.isBusy
                    if (sets != null) {
                        item(key = "connections_limit") {
                            val next = BtSetsOptions.nextPreset(sets.ConnectionsLimit, BtSetsOptions.connectionsPresets)
                            TvActionCard(
                                title = "Лимит соединений",
                                subtitle = "Максимум пиров на торрент",
                                trailingText = "${sets.ConnectionsLimit}",
                                onClick = { if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("ConnectionsLimit", next) }) },
                            )
                        }
                        item(key = "download_rate_limit") {
                            val next = BtSetsOptions.nextPreset(sets.DownloadRateLimit, BtSetsOptions.downloadRatePresetsKbps)
                            TvActionCard(
                                title = "Ограничение загрузки",
                                subtitle = "Макс. скорость скачивания",
                                trailingText = BtSetsOptions.rateLimitLabel(sets.DownloadRateLimit),
                                onClick = { if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("DownloadRateLimit", next) }) },
                            )
                        }
                        item(key = "upload_rate_limit") {
                            val next = BtSetsOptions.nextPreset(sets.UploadRateLimit, BtSetsOptions.uploadRatePresetsKbps)
                            TvActionCard(
                                title = "Ограничение отдачи",
                                subtitle = "Макс. скорость раздачи",
                                trailingText = BtSetsOptions.rateLimitLabel(sets.UploadRateLimit),
                                onClick = { if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("UploadRateLimit", next) }) },
                            )
                        }
                        item(key = "disconnect_timeout") {
                            val next = BtSetsOptions.nextPreset(sets.TorrentDisconnectTimeout, BtSetsOptions.disconnectTimeoutPresets)
                            TvActionCard(
                                title = "Таймаут неактивности",
                                subtitle = "Время до отключения торрента",
                                trailingText = "${sets.TorrentDisconnectTimeout} с",
                                onClick = { if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("TorrentDisconnectTimeout", next) }) },
                            )
                        }
                        item(key = "peers_listen_port") {
                            TvActionCard(
                                title = "Порт входящих пиров",
                                subtitle = "0 — выбирать автоматически",
                                trailingText = if (sets.PeersListenPort == 0) "Авто" else "${sets.PeersListenPort}",
                                onClick = { if (canEditBt) editingBtField = BtEditField.PEERS_PORT },
                            )
                        }
                        item(key = "retrackers_mode") {
                            val next = (sets.RetrackersMode + 1) % 4
                            TvActionCard(
                                title = "Ретрекеры",
                                subtitle = "Режим подмешивания трекеров",
                                trailingText = BtSetsOptions.retrackersLabel(sets.RetrackersMode),
                                onClick = { if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("RetrackersMode", next) }) },
                            )
                        }
                        item(key = "trackers_list_url") {
                            TvActionCard(
                                title = "URL списка трекеров",
                                subtitle = sets.TrackersListURL.ifBlank { "Не задан" },
                                trailingText = "Изменить",
                                onClick = { if (canEditBt) editingBtField = BtEditField.TRACKERS_LIST_URL },
                            )
                        }
                        item(key = "default_trackers") {
                            TvActionCard(
                                title = "Трекеры по умолчанию",
                                subtitle = sets.DefaultTrackers.ifBlank { "Не заданы" },
                                trailingText = "Изменить",
                                onClick = { if (canEditBt) editingBtField = BtEditField.DEFAULT_TRACKERS },
                            )
                        }
                        val netFlags = listOf(
                            Triple("DisableDHT", "Отключить DHT", "Поиск пиров без трекеров") to sets.DisableDHT,
                            Triple("DisablePEX", "Отключить PEX", "Обмен списками пиров") to sets.DisablePEX,
                            Triple("DisableUPNP", "Отключить UPnP", "Автопроброс порта на роутере") to sets.DisableUPNP,
                            Triple("DisableUpload", "Отключить отдачу", "Запретить раздачу загруженных фрагментов") to sets.DisableUpload,
                            Triple("DisableTCP", "Отключить TCP", "Использовать только uTP") to sets.DisableTCP,
                            Triple("DisableUTP", "Отключить uTP", "Использовать только TCP") to sets.DisableUTP,
                            Triple("EnableIPv6", "Включить IPv6", "Поддержка IPv6 пиров") to sets.EnableIPv6,
                            Triple("EnableLPD", "Включить LPD", "Поиск локальных пиров в LAN") to sets.EnableLPD,
                            Triple("LPDIPv6", "LPD через IPv6", "Локальный поиск пиров по IPv6") to sets.LPDIPv6,
                        )
                        items(netFlags, key = { it.first.first }) { (meta, value) ->
                            val (key, title, subtitle) = meta
                            TvActionCard(
                                title = title,
                                subtitle = subtitle,
                                trailingText = if (value) "Да" else "Нет",
                                onClick = { if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put(key, !value) }) },
                            )
                        }
                    }
                }

                ServerPane.BTSETS_MISC -> {
                    val sets = state.btSets
                    val canEditBt = !state.isBusy
                    if (sets != null) {
                        val miscFlags = listOf(
                            Triple("ResponsiveMode", "Режим отклика", "Быстрый отклик при высокой нагрузке") to sets.ResponsiveMode,
                            Triple("TrackTimecode", "Хранить таймкоды", "Сохранять позицию просмотра на сервере") to sets.TrackTimecode,
                            Triple("MergeAllM3U", "Общий M3U-плейлист", "Объединять все файлы в /playlistall") to sets.MergeAllM3U,
                            Triple("TorrServeCompat", "Совместимость /echo", "Формат ответа для сторонних клиентов") to sets.TorrServeCompat,
                            Triple("EnableDebug", "Отладочные логи", "Подробное логирование работы движка") to sets.EnableDebug,
                        )
                        items(miscFlags, key = { it.first.first }) { (meta, value) ->
                            val (key, title, subtitle) = meta
                            TvActionCard(
                                title = title,
                                subtitle = subtitle,
                                trailingText = if (value) "Вкл" else "Выкл",
                                onClick = { if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put(key, !value) }) },
                            )
                        }
                        item(key = "misc_reset_default") {
                            TvActionCard(
                                title = "Сбросить по умолчанию",
                                subtitle = "Вернуть стандартные параметры сервера",
                                destructive = true,
                                onClick = { if (canEditBt) showResetConfirm = true },
                            )
                        }
                    }
                }

                ServerPane.DIAGNOSTICS -> {
                    item(key = "diag_refresh") {
                        val netSummary = state.networkStatus?.let { net ->
                            "Порт ${net.listenPort ?: "—"} • UPnP ${net.upnpState} • Пиры ${net.activePeers}/${net.totalPeers}"
                        } ?: state.serverEchoVersion.ifBlank { "Запросить состояние сервера" }
                        TvActionCard(
                            title = "Обновить статус",
                            subtitle = netSummary,
                            trailingText = if (state.isBusy) "…" else null,
                            leadingIcon = Icons.Rounded.Refresh,
                            onClick = onRefresh,
                        )
                    }
                    item(key = "diag_speedtest") {
                        val speedSubtitle = state.speedTestResult?.let { spd ->
                            String.format(
                                Locale.US,
                                "%.1f Mbps (%s за %d ms)",
                                spd.megabitsPerSecond,
                                Formatters.formatBytes(spd.bytesDownloaded),
                                spd.elapsedMs,
                            )
                        } ?: "Замер пропускной способности канала"
                        TvActionCard(
                            title = "Спидтест (32 МБ)",
                            subtitle = speedSubtitle,
                            leadingIcon = Icons.Rounded.Speed,
                            onClick = onSpeedTest,
                        )
                    }
                    item(key = "diag_restart") {
                        TvActionCard(
                            title = "Перезапустить сервер",
                            subtitle = "Мягкий перезапуск активного профиля",
                            leadingIcon = Icons.Rounded.RestartAlt,
                            onClick = onRestartServer,
                        )
                    }
                    item(key = "diag_check_updates") {
                        val updSubtitle = state.updateCheck?.let { upd ->
                            val reason = upd.selfUpdateReason?.takeIf { !upd.canSelfUpdate }
                            val base = "Текущая: ${upd.currentVersion} • Последняя: ${upd.latestVersion}"
                            if (reason != null) "$base ($reason)" else base
                        } ?: "Проверить выход новой версии"
                        TvActionCard(
                            title = "Проверить обновления",
                            subtitle = updSubtitle,
                            leadingIcon = Icons.Rounded.SystemUpdate,
                            onClick = onCheckUpdates,
                        )
                    }
                    state.updateCheck?.takeIf { it.updateAvailable && it.canSelfUpdate }?.let { upd ->
                        item(key = "diag_apply_update") {
                            TvActionCard(
                                title = "Установить обновление",
                                subtitle = "Версия ${upd.latestVersion}",
                                selected = true,
                                leadingIcon = Icons.Rounded.SystemUpdate,
                                onClick = onApplyUpdate,
                            )
                        }
                    }
                    item(key = "diag_manifest_url") {
                        TvActionCard(
                            title = "URL манифеста сервера",
                            subtitle = state.manifestUrl.ifBlank { "Не задан (для LAN-установки)" },
                            leadingIcon = Icons.Rounded.Link,
                            onClick = { showManifestDialog = true },
                        )
                    }
                    if (state.statText.isNotBlank()) {
                        item(key = "diag_stat") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(CinemaColors.BgCanvas)
                                    .border(1.dp, CinemaColors.BorderSubtle, RoundedCornerShape(12.dp))
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "Статистика (/stat)",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = CinemaColors.TextMuted,
                                )
                                Text(
                                    text = state.statText.trim(),
                                    style = MaterialTheme.typography.bodyMedium.tnum().copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 12.sp,
                                    ),
                                    color = CinemaColors.TextSecondary,
                                )
                            }
                        }
                    }
                }

                ServerPane.PROFILES -> {
                    item(key = "add_profile") {
                        TvActionCard(
                            title = "+ Добавить профиль",
                            subtitle = "Подключиться к удалённому серверу",
                            leadingIcon = Icons.Rounded.Add,
                            onClick = { showAddProfile = true },
                        )
                    }
                    items(state.profiles, key = { it.id }) { profile ->
                        val selected = profile.id == state.activeProfile.id
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TvActionCard(
                                title = profile.name,
                                subtitle = profile.url,
                                trailingText = if (selected) "Активен" else null,
                                leadingIcon = Icons.Rounded.Dns,
                                statusDotColor = if (selected) CinemaColors.StatusOnline else null,
                                selected = selected,
                                onClick = { onSwitchProfile(profile.id) },
                                modifier = Modifier.weight(1f),
                            )
                            if (!profile.isLocal) {
                                Surface(
                                    onClick = { onDeleteProfile(profile.id) },
                                    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
                                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(12.dp)),
                                    border = ClickableSurfaceDefaults.border(
                                        border = Border(BorderStroke(1.dp, CinemaColors.BorderSubtle)),
                                        focusedBorder = Border.None,
                                        pressedBorder = Border.None,
                                    ),
                                    colors = ClickableSurfaceDefaults.colors(
                                        containerColor = CinemaColors.StatusError.copy(alpha = 0.20f),
                                        contentColor = CinemaColors.StatusError,
                                        focusedContainerColor = CinemaColors.StatusError,
                                        focusedContentColor = CinemaColors.TextPrimary,
                                    ),
                                    modifier = Modifier.size(56.dp),
                                ) {
                                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = Icons.Rounded.Delete,
                                            contentDescription = "Удалить профиль",
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        state.pendingCertPinPrompt?.let { prompt ->
            BackHandler(onBack = onDismissCertPin)
            val trustFocus = remember { FocusRequester() }
            LaunchedEffect(prompt.sha256Pin) { runCatching { trustFocus.requestFocus() } }
            TvServerModalOverlay(title = "Неизвестный TLS-сертификат") {
                Text(prompt.subject, fontSize = 13.sp, color = CinemaColors.TextSecondary)
                Text(
                    text = "SHA-256: ${prompt.sha256Pin}",
                    style = MaterialTheme.typography.bodyMedium.tnum(),
                    color = CinemaColors.AccentBrand,
                )
                TvActionCard(
                    title = "Доверять этому серверу",
                    selected = true,
                    onClick = onTrustCertPin,
                    modifier = Modifier.focusRequester(trustFocus),
                )
                TvActionCard(
                    title = "Отмена",
                    onClick = onDismissCertPin,
                )
            }
        }

        if (showCredentialsSheet) {
            BackHandler { showCredentialsSheet = false }
            val userFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { userFocus.requestFocus() } }
            var user by remember(state.activeProfile.id) { mutableStateOf(state.activeProfile.username) }
            var pass by remember { mutableStateOf("") }
            val hasSavedPassword = state.activeProfile.encryptedPassword.isNotEmpty()
            TvServerModalOverlay(title = "Авторизация (${state.activeProfile.name})") {
                TvModalTextField(
                    value = user,
                    onValueChange = { user = it },
                    label = "Логин",
                    imeAction = ImeAction.Next,
                    modifier = Modifier.focusRequester(userFocus),
                )
                TvModalTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = if (hasSavedPassword) "Пароль (пусто = оставить текущий)" else "Пароль",
                    imeAction = ImeAction.Done,
                    visualTransformation = PasswordVisualTransformation(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvDrawerButton(
                        label = "Сохранить",
                        primary = true,
                        modifier = Modifier.weight(1f),
                    ) {
                        showCredentialsSheet = false
                        onUpdateAuth(user, pass.ifEmpty { null })
                    }
                    TvDrawerButton(
                        label = "Отмена",
                        modifier = Modifier.weight(1f),
                    ) { showCredentialsSheet = false }
                }
                if (hasSavedPassword) {
                    TvDrawerButton(
                        label = "Очистить пароль",
                        destructive = true,
                    ) {
                        showCredentialsSheet = false
                        onUpdateAuth(user, "")
                    }
                }
            }
        }

        if (showAddProfile) {
            BackHandler { showAddProfile = false }
            val nameFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { nameFocus.requestFocus() } }
            var name by remember { mutableStateOf("NAS") }
            var url by remember { mutableStateOf("http://192.0.2.10:8090") }
            var user by remember { mutableStateOf("") }
            var pass by remember { mutableStateOf("") }
            var urlError by remember { mutableStateOf<String?>(null) }
            TvServerModalOverlay(title = "Новый профиль сервера") {
                TvModalTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = "Имя",
                    imeAction = ImeAction.Next,
                    modifier = Modifier.focusRequester(nameFocus),
                )
                TvModalTextField(
                    value = url,
                    onValueChange = {
                        url = it
                        urlError = null
                    },
                    label = "URL",
                    imeAction = ImeAction.Next,
                )
                urlError?.let { err ->
                    Text(err, fontSize = 12.sp, color = CinemaColors.StatusError)
                }
                TvModalTextField(
                    value = user,
                    onValueChange = { user = it },
                    label = "Логин",
                    imeAction = ImeAction.Next,
                )
                TvModalTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = "Пароль",
                    imeAction = ImeAction.Done,
                    visualTransformation = PasswordVisualTransformation(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvDrawerButton(
                        label = "Добавить",
                        primary = true,
                        modifier = Modifier.weight(1f),
                    ) {
                        val parsed = url.trim().toHttpUrlOrNull()
                        if (parsed == null) {
                            urlError = "Введите корректный http:// или https:// URL"
                        } else {
                            showAddProfile = false
                            onSaveProfile(null, name, url, user, pass.takeIf { it.isNotEmpty() })
                        }
                    }
                    TvDrawerButton(
                        label = "Отмена",
                        modifier = Modifier.weight(1f),
                    ) { showAddProfile = false }
                }
            }
        }

        if (showManifestDialog) {
            BackHandler { showManifestDialog = false }
            val urlFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { urlFocus.requestFocus() } }
            var draftUrl by remember(state.manifestUrl) { mutableStateOf(state.manifestUrl) }
            TvServerModalOverlay(title = "URL манифеста сервера") {
                TvModalTextField(
                    value = draftUrl,
                    onValueChange = { draftUrl = it },
                    label = "http://<ip>:8080/server-manifest.json",
                    imeAction = ImeAction.Done,
                    modifier = Modifier.focusRequester(urlFocus),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvDrawerButton(
                        label = "Сохранить и проверить",
                        primary = true,
                        modifier = Modifier.weight(1f),
                    ) {
                        showManifestDialog = false
                        onSaveManifestUrlAndCheck(draftUrl)
                    }
                    TvDrawerButton(
                        label = "Отмена",
                        modifier = Modifier.weight(1f),
                    ) { showManifestDialog = false }
                }
                TvDrawerButton(label = "Только сохранить") {
                    showManifestDialog = false
                    onSetManifestUrl(draftUrl)
                }
            }
        }

        editingBtField?.let { field ->
            BackHandler { editingBtField = null }
            val inputFocus = remember { FocusRequester() }
            LaunchedEffect(field) { runCatching { inputFocus.requestFocus() } }
            val currentVal = when (field) {
                BtEditField.SAVE_PATH -> state.btSets?.TorrentsSavePath.orEmpty()
                BtEditField.PEERS_PORT -> state.btSets?.PeersListenPort?.toString() ?: "0"
                BtEditField.TRACKERS_LIST_URL -> state.btSets?.TrackersListURL.orEmpty()
                BtEditField.DEFAULT_TRACKERS -> state.btSets?.DefaultTrackers.orEmpty()
            }
            var draft by remember(field, currentVal) { mutableStateOf(currentVal) }
            var validationError by remember(field) { mutableStateOf<String?>(null) }
            val isSingleLine = field != BtEditField.DEFAULT_TRACKERS
            TvServerModalOverlay(title = field.title) {
                TvModalTextField(
                    value = draft,
                    onValueChange = {
                        draft = it
                        validationError = null
                    },
                    label = field.hint,
                    singleLine = isSingleLine,
                    maxLines = if (isSingleLine) 1 else 4,
                    keyboardType = if (field.isPort) KeyboardType.Number else KeyboardType.Text,
                    imeAction = ImeAction.Done,
                    modifier = Modifier.focusRequester(inputFocus),
                )
                validationError?.let { err ->
                    Text(err, fontSize = 12.sp, color = CinemaColors.StatusError)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvDrawerButton(
                        label = "Сохранить",
                        primary = true,
                        modifier = Modifier.weight(1f),
                    ) {
                        if (field.isPort) {
                            val parsed = draft.trim().toIntOrNull()
                            if (parsed == null || parsed !in 0..65535) {
                                validationError = "Введите порт от 0 до 65535"
                            } else {
                                editingBtField = null
                                onUpdateBtSetsPatch(buildJsonObject { put(field.key, parsed) })
                            }
                        } else {
                            editingBtField = null
                            onUpdateBtSetsPatch(buildJsonObject { put(field.key, draft.trim()) })
                        }
                    }
                    TvDrawerButton(
                        label = "Отмена",
                        modifier = Modifier.weight(1f),
                    ) { editingBtField = null }
                }
            }
        }

        if (showResetConfirm) {
            BackHandler { showResetConfirm = false }
            val cancelFocus = remember { FocusRequester() }
            LaunchedEffect(Unit) { runCatching { cancelFocus.requestFocus() } }
            TvServerModalOverlay(title = "Сбросить настройки сервера?") {
                Text(
                    text = "Все параметры BTSets будут возвращены к значениям по умолчанию.",
                    fontSize = 13.sp,
                    color = CinemaColors.TextSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TvDrawerButton(
                        label = "Сбросить",
                        destructive = true,
                        modifier = Modifier.weight(1f),
                    ) {
                        showResetConfirm = false
                        onResetSettingsDefault()
                    }
                    TvDrawerButton(
                        label = "Отмена",
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(cancelFocus),
                    ) { showResetConfirm = false }
                }
            }
        }
    }
}

private fun formatInstallSubtitle(
    state: CompanionInstallState,
    manualFallbackUrl: String?,
    manifestUrl: String,
): String = when (state) {
    CompanionInstallState.Idle -> if (manifestUrl.isBlank()) {
        "Задайте URL манифеста в Диагностике"
    } else {
        "Скачать и установить локальный сервер"
    }
    CompanionInstallState.CheckingManifest -> "Проверка манифеста…"
    is CompanionInstallState.Downloading -> {
        val pct = (state.progress * 100).toInt()
        val total = if (state.totalBytes > 0L) " / ${Formatters.formatBytes(state.totalBytes)}" else ""
        "Загрузка $pct% (${Formatters.formatBytes(state.bytesRead)}$total)"
    }
    CompanionInstallState.Verifying -> "Проверка SHA-256…"
    CompanionInstallState.AwaitingUserConfirmation -> "Подтвердите установку в системном диалоге"
    is CompanionInstallState.NeedsInstallPermission -> {
        val url = manualFallbackUrl ?: state.fallbackUrl
        if (manualFallbackUrl != null) {
            "Откройте настройки вручную или установите APK: $url"
        } else {
            "Нажмите, чтобы разрешить установку APK"
        }
    }
    CompanionInstallState.Installed -> "Установлен"
    is CompanionInstallState.Failed -> if (!state.fallbackUrl.isNullOrBlank()) {
        "${state.message} • ${state.fallbackUrl}"
    } else {
        state.message
    }
}

private fun formatInstallTrailing(state: CompanionInstallState): String? = when (state) {
    CompanionInstallState.Idle -> null
    CompanionInstallState.CheckingManifest -> "…"
    is CompanionInstallState.Downloading -> "${(state.progress * 100).toInt()}%"
    CompanionInstallState.Verifying -> "SHA-256"
    CompanionInstallState.AwaitingUserConfirmation -> "Ожидание"
    is CompanionInstallState.NeedsInstallPermission -> "Доступ"
    CompanionInstallState.Installed -> "Готово"
    is CompanionInstallState.Failed -> "Повтор"
}

@OptIn(ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
private fun TvModalTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
    maxLines: Int = 1,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Next,
    visualTransformation: VisualTransformation = VisualTransformation.None,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val imeVisible = WindowInsets.isImeVisible
    val interactionSource = remember { MutableInteractionSource() }
    var imeActive by remember { mutableStateOf(false) }
    var imeLaunchNonce by remember { mutableIntStateOf(0) }
    var wasImeVisible by remember { mutableStateOf(false) }

    LaunchedEffect(imeVisible) {
        if (wasImeVisible && !imeVisible) {
            imeActive = false
        }
        wasImeVisible = imeVisible
    }

    LaunchedEffect(interactionSource) {
        interactionSource.interactions.collect { interaction ->
            if (interaction is PressInteraction.Release) {
                imeActive = true
                imeLaunchNonce++
                keyboardController?.show()
            }
        }
    }

    val colors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = CinemaColors.TextPrimary,
        unfocusedTextColor = CinemaColors.TextPrimary,
        focusedBorderColor = CinemaColors.AccentBrand,
        unfocusedBorderColor = CinemaColors.BorderSubtle,
        focusedLabelColor = CinemaColors.AccentBrand,
        unfocusedLabelColor = CinemaColors.TextSecondary,
    )

    InterceptPlatformTextInput(
        interceptor = { request, nextHandler ->
            snapshotFlow { if (imeActive) imeLaunchNonce else 0 }.collectLatest { nonce ->
                if (nonce > 0) {
                    nextHandler.startInputMethod(request)
                }
            }
            awaitCancellation()
        },
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label, color = CinemaColors.TextSecondary) },
            colors = colors,
            singleLine = singleLine,
            maxLines = maxLines,
            interactionSource = interactionSource,
            visualTransformation = visualTransformation,
            keyboardOptions = KeyboardOptions(
                keyboardType = keyboardType,
                imeAction = imeAction,
            ),
            keyboardActions = KeyboardActions(
                onNext = {
                    imeActive = false
                    keyboardController?.hide()
                    focusManager.moveFocus(FocusDirection.Down)
                },
                onDone = {
                    imeActive = false
                    keyboardController?.hide()
                    focusManager.moveFocus(FocusDirection.Down)
                },
            ),
            modifier = modifier
                .fillMaxWidth()
                .onFocusChanged { if (!it.isFocused) imeActive = false }
                .let { base ->
                    if (!singleLine) {
                        base
                    } else {
                        base.onPreviewKeyEvent { event ->
                            if (event.type == KeyEventType.KeyDown) {
                                when (event.key) {
                                    Key.DirectionDown -> {
                                        if (imeActive && imeVisible) {
                                            false
                                        } else {
                                            imeActive = false
                                            keyboardController?.hide()
                                            focusManager.moveFocus(FocusDirection.Down)
                                            true
                                        }
                                    }
                                    Key.DirectionUp -> {
                                        if (imeActive && imeVisible) {
                                            false
                                        } else {
                                            imeActive = false
                                            keyboardController?.hide()
                                            focusManager.moveFocus(FocusDirection.Up)
                                            true
                                        }
                                    }
                                    Key.DirectionCenter, Key.Enter, Key.NumPadEnter -> {
                                        if (!imeActive || !imeVisible) {
                                            imeActive = true
                                            imeLaunchNonce++
                                            keyboardController?.show()
                                            true
                                        } else {
                                            false
                                        }
                                    }
                                    else -> false
                                }
                            } else {
                                false
                            }
                        }
                    }
                },
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun TvServerModalOverlay(
    title: String,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CinemaColors.BgOverlay),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(460.dp)
                .heightIn(max = 480.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(CinemaColors.BgSurface)
                .border(1.dp, CinemaColors.BorderSubtle, RoundedCornerShape(16.dp))
                .padding(20.dp)
                .focusProperties {
                    onExit = { cancelFocusChange() }
                }
                .focusGroup()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = title,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = CinemaColors.TextPrimary,
            )
            content()
        }
    }
}

@Preview(widthDp = 960, heightDp = 540)
@Composable
private fun TvServerScreenPreview() {
    CinemaTheme {
        TvServerScreen(
            state = ServerAdminUiState(
                activeProfile = ServerProfile.defaultLocal(),
                companionInfo = CompanionServerInfo(installed = true, versionName = "0.1.0", versionCode = 1L),
                serverEchoVersion = "MatriX.150.rs-0.1.0",
                localServerRunning = true,
            ),
            onRefresh = {},
            onStartLocal = {},
            onStopLocal = {},
            onSwitchProfile = {},
            onSaveProfile = { _, _, _, _, _ -> },
            onDeleteProfile = {},
            onUpdateAuth = { _, _ -> },
            onTrustCertPin = {},
            onDismissCertPin = {},
            onRestartServer = {},
            onCheckUpdates = {},
            onApplyUpdate = {},
            onSpeedTest = {},
            onUpdateBtSetsPatch = {},
            onResetSettingsDefault = {},
        )
    }
}
