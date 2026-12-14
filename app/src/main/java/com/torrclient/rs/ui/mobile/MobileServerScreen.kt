package com.torrclient.rs.ui.mobile

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.torrclient.rs.core.installer.CompanionInstallReceiver
import com.torrclient.rs.core.installer.CompanionInstallState
import com.torrclient.rs.core.network.AuthBlockStatus
import com.torrclient.rs.core.player.KeepAliveStatusHelper
import com.torrclient.rs.ui.common.BtSetsOptions
import com.torrclient.rs.ui.common.Formatters
import com.torrclient.rs.ui.state.ServerAdminUiState
import com.torrclient.rs.ui.theme.CinemaColors
import com.torrclient.rs.ui.theme.tnum
import java.util.Locale
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private enum class MobileBtEditField(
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MobileServerScreen(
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
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentRefreshKeepAlive by rememberUpdatedState(onRefreshKeepAlive)
    val currentOnResumeCheckInstallPermission by rememberUpdatedState(onResumeCheckInstallPermission)
    var showAddProfile by remember { mutableStateOf(false) }
    var showAuthSheet by remember { mutableStateOf(false) }
    var showManifestSheet by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var editingBtField by remember { mutableStateOf<MobileBtEditField?>(null) }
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

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .background(CinemaColors.BgCanvas),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.authBlock !is AuthBlockStatus.None) {
            item {
                MobileAuthGuardBanner(
                    authBlock = state.authBlock,
                    onUpdateCredentials = { showAuthSheet = true },
                )
            }
        }

        if (!state.statusMessage.isNullOrBlank() || !state.errorMessage.isNullOrBlank()) {
            item {
                val isErr = !state.errorMessage.isNullOrBlank()
                Text(
                    text = state.errorMessage ?: state.statusMessage.orEmpty(),
                    fontSize = 13.sp,
                    color = if (isErr) CinemaColors.StatusError else CinemaColors.StatusOnline,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(CinemaColors.BgSurface)
                        .padding(12.dp),
                )
            }
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(CinemaColors.BgSurface)
                    .border(1.dp, CinemaColors.BorderSubtle, RoundedCornerShape(16.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = state.activeProfile.name,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = CinemaColors.TextPrimary,
                )
                Text(state.activeProfile.url, fontSize = 13.sp, color = CinemaColors.TextSecondary)
                Text(
                    text = "/echo: ${state.serverEchoVersion.ifBlank { "нет ответа" }}",
                    style = MaterialTheme.typography.bodyMedium.tnum(),
                    color = if (state.serverEchoVersion.isNotBlank()) CinemaColors.StatusOnline else CinemaColors.StatusError,
                )
                Text(
                    text = if (state.companionInfo.installed) {
                        "Локальный сервер v${state.companionInfo.versionName}"
                    } else {
                        "Локальный сервер: Не установлен"
                    },
                    style = MaterialTheme.typography.labelMedium.tnum(),
                    color = CinemaColors.TextMuted,
                )
                state.networkStatus?.let { net ->
                    Text(
                        text = "Порт ${net.listenPort ?: "—"} • UPnP ${net.upnpState} • Пиры ${net.activePeers}/${net.totalPeers}",
                        style = MaterialTheme.typography.labelMedium.tnum(),
                        color = CinemaColors.TextSecondary,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.activeProfile.isLocal) {
                        if (state.companionInfo.installed || state.localServerRunning) {
                            Button(
                                onClick = { if (state.localServerRunning) onStopLocal() else onStartLocal() },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (state.localServerRunning) CinemaColors.StatusError else CinemaColors.AccentPure,
                                    contentColor = if (state.localServerRunning) CinemaColors.TextPrimary else CinemaColors.BgCanvas,
                                ),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(if (state.localServerRunning) "Остановить" else "Запустить")
                            }
                        } else {
                            Button(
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
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = CinemaColors.AccentPure,
                                    contentColor = CinemaColors.BgCanvas,
                                ),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Установить локальный сервер", maxLines = 1)
                            }
                        }
                    }
                    OutlinedButton(onClick = { showAuthSheet = true }, modifier = Modifier.weight(1f)) {
                        Text("Логин/пароль", color = CinemaColors.TextPrimary)
                    }
                }
                if (state.activeProfile.isLocal) {
                    val ins = state.installState
                    if (ins !is CompanionInstallState.Idle && ins !is CompanionInstallState.Installed) {
                        if (ins is CompanionInstallState.Downloading) {
                            LinearProgressIndicator(
                                progress = { ins.progress },
                                color = CinemaColors.AccentBrand,
                                trackColor = CinemaColors.BgSurfaceRaised,
                                modifier = Modifier.fillMaxWidth().height(4.dp),
                            )
                        }
                        val statusText = when (ins) {
                            CompanionInstallState.CheckingManifest -> "Проверка манифеста…"
                            is CompanionInstallState.Downloading -> {
                                val pct = (ins.progress * 100).toInt()
                                "Загрузка $pct% (${Formatters.formatBytes(ins.bytesRead)})"
                            }
                            CompanionInstallState.Verifying -> "Проверка SHA-256…"
                            CompanionInstallState.AwaitingUserConfirmation -> "Подтвердите установку в системе…"
                            is CompanionInstallState.NeedsInstallPermission -> {
                                val url = manualFallbackUrl ?: ins.fallbackUrl
                                if (manualFallbackUrl != null) "Установите вручную: $url" else "Разрешите установку из этого источника"
                            }
                            is CompanionInstallState.Failed -> if (!ins.fallbackUrl.isNullOrBlank()) {
                                "${ins.message} (${ins.fallbackUrl})"
                            } else {
                                ins.message
                            }
                            CompanionInstallState.Idle, CompanionInstallState.Installed -> ""
                        }
                        if (statusText.isNotEmpty()) {
                            Text(
                                text = statusText,
                                fontSize = 12.sp,
                                color = if (ins is CompanionInstallState.Failed) CinemaColors.StatusError else CinemaColors.AccentBrand,
                            )
                        }
                    }
                    val companionUpd = state.availableCompanionUpdate
                    if (state.companionInfo.installed && companionUpd != null && companionUpd.versionCode > state.companionInfo.versionCode) {
                        Button(
                            onClick = {
                                when (val updIns = state.installState) {
                                    is CompanionInstallState.NeedsInstallPermission -> {
                                        if (!CompanionInstallReceiver.openUnknownSourcesSettings(context)) {
                                            manualFallbackUrl = updIns.fallbackUrl
                                        }
                                    }
                                    else -> onInstallCompanion()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = CinemaColors.AccentBrand,
                                contentColor = CinemaColors.TextPrimary,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text("Обновить локальный сервер (v${companionUpd.version})")
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(CinemaColors.BgSurface)
                    .border(1.dp, CinemaColors.BorderSubtle, RoundedCornerShape(12.dp))
                    .clickable { showManifestSheet = true }
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("URL манифеста сервера", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = CinemaColors.TextPrimary)
                    Text(
                        text = state.manifestUrl.ifBlank { "Не задан (для LAN-установки)" },
                        fontSize = 12.sp,
                        color = CinemaColors.TextSecondary,
                    )
                }
                Text("Изменить", fontSize = 12.sp, color = CinemaColors.AccentBrand)
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onRefresh, modifier = Modifier.weight(1f)) { Text("Обновить", maxLines = 1) }
                OutlinedButton(onClick = onSpeedTest, modifier = Modifier.weight(1f)) { Text("Спидтест", maxLines = 1) }
                OutlinedButton(onClick = onRestartServer, modifier = Modifier.weight(1f)) { Text("Рестарт", maxLines = 1) }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(onClick = onCheckUpdates, modifier = Modifier.weight(1f)) {
                    Text("Проверить обновления")
                }
                state.updateCheck?.takeIf { it.updateAvailable && it.canSelfUpdate }?.let {
                    Button(
                        onClick = onApplyUpdate,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CinemaColors.AccentBrand,
                            contentColor = CinemaColors.TextPrimary,
                        ),
                    ) { Text("Обновить") }
                }
            }
        }

        state.speedTestResult?.let { spd ->
            item {
                Text(
                    text = String.format(Locale.US, "Спидтест: %.1f Mbps", spd.megabitsPerSecond),
                    style = MaterialTheme.typography.bodyMedium.tnum(),
                    color = CinemaColors.AccentBrand,
                )
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Профили", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = CinemaColors.TextPrimary)
                OutlinedButton(onClick = { showAddProfile = true }) { Text("+ Добавить") }
            }
        }

        items(state.profiles, key = { it.id }) { profile ->
            val selected = profile.id == state.activeProfile.id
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
                    .clickable { onSwitchProfile(profile.id) }
                    .padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(profile.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = CinemaColors.TextPrimary)
                    Text(profile.url, fontSize = 12.sp, color = CinemaColors.TextSecondary)
                }
                if (!profile.isLocal) {
                    OutlinedButton(onClick = { onDeleteProfile(profile.id) }) {
                        Text("Удалить", color = CinemaColors.StatusError, fontSize = 12.sp)
                    }
                }
            }
        }

        if (state.activeProfile.isLocal && state.companionInfo.installed) {
            item {
                Text("Удержание в фоне", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = CinemaColors.TextPrimary)
            }
            keepAliveError?.let { err ->
                item {
                    Text(
                        text = err,
                        fontSize = 13.sp,
                        color = CinemaColors.StatusError,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(CinemaColors.BgSurface)
                            .padding(12.dp),
                    )
                }
            }
            val ka = state.keepAliveStatus
            item {
                MobileBtSetValueRow(
                    title = "Оптимизация батареи",
                    subtitle = "Разрешить фоновую работу без ограничений Doze",
                    value = if (ka.batteryExempt) "Отключена" else "Ограничено",
                    onClick = {
                        keepAliveError = if (!KeepAliveStatusHelper.openBatteryExemption(context)) {
                            "Настройки батареи недоступны на этой прошивке"
                        } else {
                            null
                        }
                    },
                )
            }
            item {
                MobileBtSetValueRow(
                    title = "Служба спецвозможностей",
                    subtitle = "Zero-CPU служба: перезапускает сервер после выгрузки LMK",
                    value = if (ka.accessibilityEnabled) "Вкл" else "Выкл",
                    onClick = {
                        keepAliveError = if (!KeepAliveStatusHelper.openAccessibilitySettings(context)) {
                            "Экран спецвозможностей недоступен на этой прошивке"
                        } else {
                            null
                        }
                    },
                )
            }
            item {
                MobileSwitchRow("Root-удержание (su)", ka.rootKeepAliveEnabled) {
                    onSetRootKeepAlive(it)
                }
            }
        }

        state.btSets?.let { sets ->
            val canEditBt = !state.isBusy
            item {
                Text("Кэш и буфер", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = CinemaColors.TextPrimary)
            }
            item {
                val nextSize = BtSetsOptions.nextPreset(sets.CacheSize, BtSetsOptions.cacheSizePresets)
                MobileBtSetValueRow(
                    title = "Размер кэша",
                    value = Formatters.formatBytes(sets.CacheSize),
                    onClick = { if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("CacheSize", nextSize) }) },
                )
            }
            item {
                val next = BtSetsOptions.nextPreset(sets.ReaderReadAHead, BtSetsOptions.readAheadPresets)
                MobileBtSetValueRow(
                    title = "Опережающее чтение (ReadAHead)",
                    value = "${sets.ReaderReadAHead}%",
                    onClick = { if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("ReaderReadAHead", next) }) },
                )
            }
            item {
                val next = BtSetsOptions.nextPreset(sets.PreloadCache, BtSetsOptions.preloadCachePresets)
                MobileBtSetValueRow(
                    title = "Предзагрузка буфера",
                    value = "${sets.PreloadCache}%",
                    onClick = { if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("PreloadCache", next) }) },
                )
            }
            item {
                MobileSwitchRow("Дисковый кэш (UseDisk)", sets.UseDisk) {
                    if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("UseDisk", it) })
                }
            }
            if (sets.UseDisk) {
                item {
                    MobileBtSetValueRow(
                        title = "Путь дискового кэша",
                        subtitle = sets.TorrentsSavePath.ifBlank { "По умолчанию" },
                        value = "Изменить",
                        onClick = { if (canEditBt) editingBtField = MobileBtEditField.SAVE_PATH },
                    )
                }
                item {
                    MobileSwitchRow("Удалять кэш при выгрузке", sets.RemoveCacheOnDrop) {
                        if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("RemoveCacheOnDrop", it) })
                    }
                }
            }

            item {
                Text("Сеть и BitTorrent", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = CinemaColors.TextPrimary)
            }
            item {
                val next = BtSetsOptions.nextPreset(sets.ConnectionsLimit, BtSetsOptions.connectionsPresets)
                MobileBtSetValueRow(
                    title = "Лимит соединений",
                    value = "${sets.ConnectionsLimit}",
                    onClick = { if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("ConnectionsLimit", next) }) },
                )
            }
            item {
                val next = BtSetsOptions.nextPreset(sets.DownloadRateLimit, BtSetsOptions.downloadRatePresetsKbps)
                MobileBtSetValueRow(
                    title = "Ограничение загрузки",
                    value = BtSetsOptions.rateLimitLabel(sets.DownloadRateLimit),
                    onClick = { if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("DownloadRateLimit", next) }) },
                )
            }
            item {
                val next = BtSetsOptions.nextPreset(sets.UploadRateLimit, BtSetsOptions.uploadRatePresetsKbps)
                MobileBtSetValueRow(
                    title = "Ограничение отдачи",
                    value = BtSetsOptions.rateLimitLabel(sets.UploadRateLimit),
                    onClick = { if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("UploadRateLimit", next) }) },
                )
            }
            item {
                val next = BtSetsOptions.nextPreset(sets.TorrentDisconnectTimeout, BtSetsOptions.disconnectTimeoutPresets)
                MobileBtSetValueRow(
                    title = "Таймаут неактивности",
                    value = "${sets.TorrentDisconnectTimeout} с",
                    onClick = { if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("TorrentDisconnectTimeout", next) }) },
                )
            }
            item {
                MobileBtSetValueRow(
                    title = "Порт входящих пиров",
                    value = if (sets.PeersListenPort == 0) "Авто" else "${sets.PeersListenPort}",
                    onClick = { if (canEditBt) editingBtField = MobileBtEditField.PEERS_PORT },
                )
            }
            item {
                val next = (sets.RetrackersMode + 1) % 4
                MobileBtSetValueRow(
                    title = "Ретрекеры",
                    value = BtSetsOptions.retrackersLabel(sets.RetrackersMode),
                    onClick = { if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put("RetrackersMode", next) }) },
                )
            }
            item {
                MobileBtSetValueRow(
                    title = "URL списка трекеров",
                    subtitle = sets.TrackersListURL.ifBlank { "Не задан" },
                    value = "Изменить",
                    onClick = { if (canEditBt) editingBtField = MobileBtEditField.TRACKERS_LIST_URL },
                )
            }
            item {
                MobileBtSetValueRow(
                    title = "Трекеры по умолчанию",
                    subtitle = sets.DefaultTrackers.ifBlank { "Не заданы" },
                    value = "Изменить",
                    onClick = { if (canEditBt) editingBtField = MobileBtEditField.DEFAULT_TRACKERS },
                )
            }
            val netFlags = listOf(
                ("DisableDHT" to "Отключить DHT") to sets.DisableDHT,
                ("DisablePEX" to "Отключить PEX") to sets.DisablePEX,
                ("DisableUPNP" to "Отключить UPnP") to sets.DisableUPNP,
                ("DisableUpload" to "Отключить отдачу") to sets.DisableUpload,
                ("DisableTCP" to "Отключить TCP") to sets.DisableTCP,
                ("DisableUTP" to "Отключить uTP") to sets.DisableUTP,
                ("EnableIPv6" to "Включить IPv6") to sets.EnableIPv6,
                ("EnableLPD" to "Включить LPD") to sets.EnableLPD,
                ("LPDIPv6" to "LPD через IPv6") to sets.LPDIPv6,
            )
            items(netFlags, key = { it.first.first }) { (meta, checked) ->
                MobileSwitchRow(meta.second, checked) {
                    if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put(meta.first, it) })
                }
            }

            item {
                Text("Прочее", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = CinemaColors.TextPrimary)
            }
            val miscFlags = listOf(
                ("ResponsiveMode" to "Режим отклика (ResponsiveMode)") to sets.ResponsiveMode,
                ("TrackTimecode" to "Хранить таймкоды (TrackTimecode)") to sets.TrackTimecode,
                ("MergeAllM3U" to "Общий M3U-плейлист (MergeAllM3U)") to sets.MergeAllM3U,
                ("TorrServeCompat" to "Совместимость MatriX /echo") to sets.TorrServeCompat,
                ("EnableDebug" to "Отладочные логи (EnableDebug)") to sets.EnableDebug,
            )
            items(miscFlags, key = { it.first.first }) { (meta, checked) ->
                MobileSwitchRow(meta.second, checked) {
                    if (canEditBt) onUpdateBtSetsPatch(buildJsonObject { put(meta.first, it) })
                }
            }
            item {
                OutlinedButton(
                    onClick = { if (canEditBt) showResetConfirm = true },
                    enabled = canEditBt,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Сбросить по умолчанию", color = CinemaColors.StatusError)
                }
            }
        }
    }

    if (showAddProfile) {
        var name by remember { mutableStateOf("NAS") }
        var url by remember { mutableStateOf("http://192.0.2.10:8090") }
        var user by remember { mutableStateOf("") }
        var pass by remember { mutableStateOf("") }
        var urlError by remember { mutableStateOf<String?>(null) }
        ModalBottomSheet(
            onDismissRequest = { showAddProfile = false },
            containerColor = CinemaColors.BgSurface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Новый профиль", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = CinemaColors.TextPrimary)
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Название") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = url,
                    onValueChange = {
                        url = it
                        urlError = null
                    },
                    label = { Text("URL") },
                    modifier = Modifier.fillMaxWidth(),
                )
                urlError?.let { err ->
                    Text(err, fontSize = 12.sp, color = CinemaColors.StatusError)
                }
                OutlinedTextField(value = user, onValueChange = { user = it }, label = { Text("Логин") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = { Text("Пароль") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        if (url.trim().toHttpUrlOrNull() == null) {
                            urlError = "Введите корректный http:// или https:// URL"
                        } else {
                            showAddProfile = false
                            onSaveProfile(null, name, url, user, pass.takeIf { it.isNotEmpty() })
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CinemaColors.AccentPure, contentColor = CinemaColors.BgCanvas),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("Сохранить") }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    if (showAuthSheet) {
        var user by remember(state.activeProfile.id) { mutableStateOf(state.activeProfile.username) }
        var pass by remember { mutableStateOf("") }
        val hasSavedPassword = state.activeProfile.encryptedPassword.isNotEmpty()
        ModalBottomSheet(
            onDismissRequest = { showAuthSheet = false },
            containerColor = CinemaColors.BgSurface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Basic Auth (${state.activeProfile.name})", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = CinemaColors.TextPrimary)
                OutlinedTextField(value = user, onValueChange = { user = it }, label = { Text("Логин") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = pass,
                    onValueChange = { pass = it },
                    label = {
                        Text(if (hasSavedPassword) "Пароль (пусто = оставить текущий)" else "Пароль")
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        showAuthSheet = false
                        onUpdateAuth(user, pass.ifEmpty { null })
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CinemaColors.AccentPure, contentColor = CinemaColors.BgCanvas),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("Применить") }
                if (hasSavedPassword) {
                    OutlinedButton(
                        onClick = {
                            showAuthSheet = false
                            onUpdateAuth(user, "")
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                    ) { Text("Очистить пароль", color = CinemaColors.StatusError) }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    state.pendingCertPinPrompt?.let { prompt ->
        ModalBottomSheet(
            onDismissRequest = onDismissCertPin,
            containerColor = CinemaColors.BgSurface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Неизвестный TLS-сертификат", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = CinemaColors.TextPrimary)
                Text(prompt.subject, fontSize = 13.sp, color = CinemaColors.TextSecondary)
                Text("SHA-256: ${prompt.sha256Pin}", style = MaterialTheme.typography.bodyMedium.tnum(), color = CinemaColors.AccentBrand)
                Button(
                    onClick = onTrustCertPin,
                    colors = ButtonDefaults.buttonColors(containerColor = CinemaColors.AccentPure, contentColor = CinemaColors.BgCanvas),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("Доверять этому серверу") }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    if (showManifestSheet) {
        var draftUrl by remember(state.manifestUrl) { mutableStateOf(state.manifestUrl) }
        ModalBottomSheet(
            onDismissRequest = { showManifestSheet = false },
            containerColor = CinemaColors.BgSurface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("URL манифеста сервера", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = CinemaColors.TextPrimary)
                OutlinedTextField(
                    value = draftUrl,
                    onValueChange = { draftUrl = it },
                    label = { Text("http://<ip>:8080/server-manifest.json") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    onClick = {
                        showManifestSheet = false
                        onSaveManifestUrlAndCheck(draftUrl)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CinemaColors.AccentPure, contentColor = CinemaColors.BgCanvas),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("Сохранить и проверить") }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    editingBtField?.let { field ->
        val currentVal = when (field) {
            MobileBtEditField.SAVE_PATH -> state.btSets?.TorrentsSavePath.orEmpty()
            MobileBtEditField.PEERS_PORT -> state.btSets?.PeersListenPort?.toString() ?: "0"
            MobileBtEditField.TRACKERS_LIST_URL -> state.btSets?.TrackersListURL.orEmpty()
            MobileBtEditField.DEFAULT_TRACKERS -> state.btSets?.DefaultTrackers.orEmpty()
        }
        var draft by remember(field, currentVal) { mutableStateOf(currentVal) }
        var validationError by remember(field) { mutableStateOf<String?>(null) }
        ModalBottomSheet(
            onDismissRequest = { editingBtField = null },
            containerColor = CinemaColors.BgSurface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(field.title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = CinemaColors.TextPrimary)
                OutlinedTextField(
                    value = draft,
                    onValueChange = {
                        draft = it
                        validationError = null
                    },
                    label = { Text(field.hint) },
                    singleLine = field != MobileBtEditField.DEFAULT_TRACKERS,
                    maxLines = if (field == MobileBtEditField.DEFAULT_TRACKERS) 4 else 1,
                    keyboardOptions = if (field.isPort) {
                        KeyboardOptions(keyboardType = KeyboardType.Number)
                    } else {
                        KeyboardOptions.Default
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                validationError?.let { err ->
                    Text(err, fontSize = 12.sp, color = CinemaColors.StatusError)
                }
                Button(
                    onClick = {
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
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CinemaColors.AccentPure, contentColor = CinemaColors.BgCanvas),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("Сохранить") }
                Spacer(Modifier.height(12.dp))
            }
        }
    }

    if (showResetConfirm) {
        ModalBottomSheet(
            onDismissRequest = { showResetConfirm = false },
            containerColor = CinemaColors.BgSurface,
            shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Сбросить настройки сервера?", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = CinemaColors.TextPrimary)
                Text(
                    "Все параметры BTSets будут возвращены к значениям по умолчанию.",
                    fontSize = 13.sp,
                    color = CinemaColors.TextSecondary,
                )
                Button(
                    onClick = {
                        showResetConfirm = false
                        onResetSettingsDefault()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CinemaColors.StatusError, contentColor = CinemaColors.TextPrimary),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("Сбросить по умолчанию") }
                OutlinedButton(
                    onClick = { showResetConfirm = false },
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) { Text("Отмена", color = CinemaColors.TextPrimary) }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun MobileBtSetValueRow(
    title: String,
    value: String,
    subtitle: String? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CinemaColors.BgSurface)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, color = CinemaColors.TextPrimary)
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, fontSize = 12.sp, color = CinemaColors.TextSecondary)
            }
        }
        Text(value, style = MaterialTheme.typography.bodyMedium.tnum(), color = CinemaColors.AccentBrand)
    }
}

@Composable
internal fun MobileSwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(CinemaColors.BgSurface)
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, fontSize = 14.sp, color = CinemaColors.TextPrimary, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
