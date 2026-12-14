package com.torrclient.rs.ui.state

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.torrclient.rs.core.installer.CompanionInstallBus
import com.torrclient.rs.core.installer.CompanionInstallState
import com.torrclient.rs.core.installer.CompanionServerInstaller
import com.torrclient.rs.core.installer.ServerManifestDto
import com.torrclient.rs.core.installer.reconcileInstallPermissionOnResume
import com.torrclient.rs.core.network.AuthBlockStatus
import com.torrclient.rs.core.network.AuthGuardState
import com.torrclient.rs.core.network.ProfileRequestScope
import com.torrclient.rs.core.network.SpeedTestResult
import com.torrclient.rs.core.network.StaleProfileRequestException
import com.torrclient.rs.core.network.TorrServerApiClient
import com.torrclient.rs.core.network.UntrustedServerCertificateException
import com.torrclient.rs.core.network.applyUpdate
import com.torrclient.rs.core.network.checkUpdate
import com.torrclient.rs.core.network.downloadSpeedTest
import com.torrclient.rs.core.network.dto.BTSetsDto
import com.torrclient.rs.core.network.dto.NetworkStatusDto
import com.torrclient.rs.core.network.dto.UpdateCheckDto
import com.torrclient.rs.core.network.getNetworkStatus
import com.torrclient.rs.core.network.getStat
import com.torrclient.rs.core.network.restartServerAndWaitReady
import com.torrclient.rs.core.player.CompanionServerInfo
import com.torrclient.rs.core.player.KeepAliveStatus
import com.torrclient.rs.core.player.LocalServerController
import com.torrclient.rs.core.profiles.ProfileRepository
import com.torrclient.rs.core.profiles.ServerProfile
import com.torrclient.rs.core.settings.AppPreferencesRepository
import com.torrclient.rs.di.ScopedReachability
import com.torrclient.rs.di.ServerReachability
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Immutable
data class PendingCertPinPrompt(
    val profileId: String,
    val subject: String,
    val sha256Pin: String,
)

@Immutable
data class ServerAdminUiState(
    val activeProfile: ServerProfile = ServerProfile.defaultLocal(),
    val profiles: List<ServerProfile> = listOf(ServerProfile.defaultLocal()),
    val companionInfo: CompanionServerInfo = CompanionServerInfo(),
    val installState: CompanionInstallState = CompanionInstallState.Idle,
    val manifestUrl: String = "",
    val availableCompanionUpdate: ServerManifestDto? = null,
    val authBlock: AuthBlockStatus = AuthBlockStatus.None,
    val serverEchoVersion: String = "",
    val localServerRunning: Boolean = false,
    val networkStatus: NetworkStatusDto? = null,
    val statText: String = "",
    val btSets: BTSetsDto? = null,
    val updateCheck: UpdateCheckDto? = null,
    val speedTestResult: SpeedTestResult? = null,
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val pendingCertPinPrompt: PendingCertPinPrompt? = null,
    val keepAliveStatus: KeepAliveStatus = KeepAliveStatus(),
)

private data class AdminTransient(
    val serverEchoVersion: String = "",
    val localServerRunning: Boolean = false,
    val networkStatus: NetworkStatusDto? = null,
    val statText: String = "",
    val btSets: BTSetsDto? = null,
    val updateCheck: UpdateCheckDto? = null,
    val availableCompanionUpdate: ServerManifestDto? = null,
    val speedTestResult: SpeedTestResult? = null,
    val isBusy: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val pendingCertPinPrompt: PendingCertPinPrompt? = null,
    val keepAliveStatus: KeepAliveStatus = KeepAliveStatus(),
)

class ServerAdminViewModel(
    private val api: TorrServerApiClient,
    private val profileRepository: ProfileRepository,
    private val authGuardState: AuthGuardState,
    private val localServerController: LocalServerController,
    private val companionInstaller: CompanionServerInstaller,
    private val preferencesRepository: AppPreferencesRepository,
    private val scopedReachability: MutableStateFlow<ScopedReachability>? = null,
) : ViewModel() {

    private val transient = MutableStateFlow(AdminTransient())
    private val settingsWriteMutex = Mutex()
    private var installJob: Job? = null

    init {
        refreshKeepAliveStatus()
    }

    val uiState: StateFlow<ServerAdminUiState> = combine(
        combine(
            profileRepository.activeProfile,
            profileRepository.profiles,
            localServerController.companionInfo,
            authGuardState.status,
        ) { active, all, companion, auth ->
            Quad(active, all, companion, auth)
        },
        combine(
            CompanionInstallBus.state,
            preferencesRepository.preferences,
            scopedReachability ?: flowOf(null),
            transient,
        ) { installState, prefs, scoped, tr ->
            Quad(installState, prefs, scoped, tr)
        },
    ) { (active, all, companion, auth), (installState, prefs, scoped, tr) ->
        val matchingScoped = scoped?.takeIf { it.profileId == active.id }?.state
        val effectiveEchoVersion = when (matchingScoped) {
            is ServerReachability.Online -> matchingScoped.version
            is ServerReachability.Offline,
            is ServerReachability.Stopping -> ""
            null -> tr.serverEchoVersion
        }
        val effectiveLocalRunning = when (matchingScoped) {
            is ServerReachability.Online -> true
            is ServerReachability.Offline,
            is ServerReachability.Stopping -> false
            null -> tr.localServerRunning
        }
        ServerAdminUiState(
            activeProfile = active,
            profiles = all,
            companionInfo = companion,
            installState = installState,
            manifestUrl = prefs.serverManifestUrl,
            availableCompanionUpdate = tr.availableCompanionUpdate,
            authBlock = auth,
            serverEchoVersion = effectiveEchoVersion,
            localServerRunning = effectiveLocalRunning,
            networkStatus = tr.networkStatus,
            statText = tr.statText,
            btSets = tr.btSets,
            updateCheck = tr.updateCheck,
            speedTestResult = tr.speedTestResult,
            isBusy = tr.isBusy,
            statusMessage = tr.statusMessage,
            errorMessage = tr.errorMessage,
            pendingCertPinPrompt = tr.pendingCertPinPrompt,
            keepAliveStatus = tr.keepAliveStatus,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = ServerAdminUiState(companionInfo = localServerController.companionInfo.value),
    )

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    fun refreshDiagnostics() {
        viewModelScope.launch {
            transient.update { it.copy(isBusy = true, errorMessage = null) }
            try {
                val companion = localServerController.refreshCompanionInfo()
                val prefs = preferencesRepository.preferences.first()
                val manifestUrl = prefs.serverManifestUrl
                syncKeepAliveStatus(prefs.rootKeepAlive)
                if (companion.installed && manifestUrl.isNotBlank()) {
                    try {
                        val manifest = companionInstaller.fetchManifest(manifestUrl)
                        transient.update { it.copy(availableCompanionUpdate = manifest) }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                    }
                }
                val snap = profileRepository.awaitLoadedSnapshot()
                val profile = snap.profile
                val scope = ProfileRequestScope(profile.id, snap.revision)
                try {
                    val ver = api.echo()
                    val net = try {
                        api.getNetworkStatus()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        null
                    }
                    val stat = try {
                        api.getStat()
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        ""
                    }
                    val sets = try {
                        api.getSettings(scope)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        null
                    }
                    if (profileRepository.activeProfileSnapshot.value.revision == snap.revision) {
                        scopedReachability?.value = ScopedReachability(profile.id, ServerReachability.Online(ver))
                        transient.update {
                            it.copy(
                                serverEchoVersion = ver,
                                localServerRunning = if (profile.isLocal) true else it.localServerRunning,
                                networkStatus = net,
                                statText = stat,
                                btSets = sets,
                                pendingCertPinPrompt = null,
                            )
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: StaleProfileRequestException) {
                    // Profile changed mid-flight; discard stale results.
                } catch (err: Throwable) {
                    if (profileRepository.activeProfileSnapshot.value.revision == snap.revision) {
                        scopedReachability?.value = ScopedReachability(profile.id, ServerReachability.Offline)
                        handleNetworkError(profile.id, err, "Сервер недоступен")
                    }
                }
            } finally {
                transient.update { it.copy(isBusy = false) }
            }
        }
    }

    fun startLocalServer() {
        viewModelScope.launch {
            transient.update { it.copy(isBusy = true, errorMessage = null) }
            val active = profileRepository.awaitActive().profile
            val ready = localServerController.ensureRunningAndReady(active.url)
            val err = when {
                ready -> null
                !localServerController.companionInfo.value.installed -> "Модуль локального сервера не установлен"
                else -> "Не удалось запустить локальный сервер"
            }
            if (!ready && profileRepository.activeProfileSnapshot.value.profile.id == active.id) {
                scopedReachability?.value = ScopedReachability(active.id, ServerReachability.Offline)
            }
            transient.update { it.copy(localServerRunning = ready, isBusy = false, errorMessage = err) }
            if (ready) refreshDiagnostics()
        }
    }

    fun stopLocalServer() {
        viewModelScope.launch {
            scopedReachability?.value = ScopedReachability(ServerProfile.LOCAL_ID, ServerReachability.Stopping)
            val delivered = localServerController.stopLocalServer()
            scopedReachability?.value = ScopedReachability(ServerProfile.LOCAL_ID, ServerReachability.Offline)
            if (delivered) {
                transient.update {
                    it.copy(localServerRunning = false, serverEchoVersion = "", statusMessage = "Локальный сервер остановлен")
                }
            } else {
                transient.update {
                    it.copy(errorMessage = "Не удалось остановить локальный сервер")
                }
            }
        }
    }

    fun switchProfile(profileId: String) {
        viewModelScope.launch {
            profileRepository.setActiveProfile(profileId)
            authGuardState.clearAll()
            transient.update {
                it.copy(
                    serverEchoVersion = "",
                    networkStatus = null,
                    statText = "",
                    btSets = null,
                    updateCheck = null,
                    pendingCertPinPrompt = null,
                    errorMessage = null,
                )
            }
            refreshDiagnostics()
        }
    }

    fun saveProfile(
        existingId: String?,
        name: String,
        url: String,
        username: String,
        password: String?,
        activate: Boolean = true,
    ) {
        viewModelScope.launch {
            val id = existingId ?: UUID.randomUUID().toString()
            val prev = uiState.value.profiles.firstOrNull { it.id == id }
            val profile = ServerProfile(
                id = id,
                name = name.trim().ifBlank { url.trim() },
                url = url.trim().trimEnd('/'),
                isLocal = prev?.isLocal ?: false,
                username = username.trim(),
                encryptedPassword = prev?.encryptedPassword.orEmpty(),
                certPinSha256 = prev?.certPinSha256.orEmpty(),
            )
            profileRepository.upsertProfile(profile, newPlainPassword = password, activate = activate)
            authGuardState.clearAll()
            refreshDiagnostics()
        }
    }

    fun deleteProfile(profileId: String) {
        viewModelScope.launch {
            profileRepository.deleteProfile(profileId)
            authGuardState.clearAll()
        }
    }

    fun updateActiveCredentials(username: String, password: String?) {
        viewModelScope.launch {
            val current = profileRepository.awaitActive().profile
            profileRepository.upsertProfile(
                current.copy(username = username.trim()),
                newPlainPassword = password,
                activate = true,
            )
            authGuardState.clearIfMatches(current.id)
            refreshDiagnostics()
        }
    }

    fun trustPendingCertPin() {
        val pending = transient.value.pendingCertPinPrompt ?: return
        viewModelScope.launch {
            profileRepository.trustCertificatePin(pending.profileId, pending.sha256Pin)
            transient.update { it.copy(pendingCertPinPrompt = null, errorMessage = null) }
            refreshDiagnostics()
        }
    }

    fun dismissCertPrompt() {
        transient.update { it.copy(pendingCertPinPrompt = null) }
    }

    fun updateBtSetsPatch(patch: JsonObject) {
        viewModelScope.launch {
            settingsWriteMutex.withLock {
                val snap = profileRepository.awaitLoadedSnapshot()
                val scope = ProfileRequestScope(snap.profile.id, snap.revision)
                transient.update { it.copy(isBusy = true, errorMessage = null) }
                try {
                    api.updateSettings(patch, requestScope = scope)
                    val updated = api.getSettings(requestScope = scope)
                    if (profileRepository.activeProfileSnapshot.value.revision == snap.revision) {
                        transient.update { it.copy(btSets = updated, statusMessage = "Настройки сервера сохранены") }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: StaleProfileRequestException) {
                    // Profile changed before write/readback completed; discard stale result.
                } catch (err: Throwable) {
                    if (profileRepository.activeProfileSnapshot.value.revision == snap.revision) {
                        transient.update { it.copy(errorMessage = err.message ?: "Ошибка сохранения BTSets") }
                    }
                } finally {
                    transient.update { it.copy(isBusy = false) }
                }
            }
        }
    }

    fun updateBtSetsField(key: String, value: Boolean) =
        updateBtSetsPatch(buildJsonObject { put(key, value) })

    fun updateBtSetsField(key: String, value: Int) =
        updateBtSetsPatch(buildJsonObject { put(key, value) })

    fun updateBtSetsField(key: String, value: Long) =
        updateBtSetsPatch(buildJsonObject { put(key, value) })

    fun updateBtSetsField(key: String, value: String) =
        updateBtSetsPatch(buildJsonObject { put(key, value) })

    fun resetSettingsDefault() {
        viewModelScope.launch {
            settingsWriteMutex.withLock {
                val snap = profileRepository.awaitLoadedSnapshot()
                val scope = ProfileRequestScope(snap.profile.id, snap.revision)
                transient.update { it.copy(isBusy = true, errorMessage = null) }
                try {
                    api.resetSettingsDefault(requestScope = scope)
                    val sets = api.getSettings(requestScope = scope)
                    if (profileRepository.activeProfileSnapshot.value.revision == snap.revision) {
                        transient.update { it.copy(btSets = sets, statusMessage = "Настройки сброшены к дефолтным") }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: StaleProfileRequestException) {
                    // Profile changed mid-flight.
                } catch (err: Throwable) {
                    if (profileRepository.activeProfileSnapshot.value.revision == snap.revision) {
                        transient.update { it.copy(errorMessage = err.message) }
                    }
                } finally {
                    transient.update { it.copy(isBusy = false) }
                }
            }
        }
    }

    fun runSpeedTest(sizeMb: Int = 32) {
        viewModelScope.launch {
            transient.update { it.copy(isBusy = true, errorMessage = null, statusMessage = "Спидтест ${sizeMb} MiB…") }
            runCatching { api.downloadSpeedTest(sizeMb) }
                .onSuccess { res -> transient.update { it.copy(speedTestResult = res, statusMessage = null) } }
                .onFailure { err -> transient.update { it.copy(errorMessage = err.message, statusMessage = null) } }
            transient.update { it.copy(isBusy = false) }
        }
    }

    fun restartServer() {
        viewModelScope.launch {
            transient.update { it.copy(isBusy = true, errorMessage = null, statusMessage = "Перезапуск сервера…") }
            runCatching { api.restartServerAndWaitReady() }
                .onSuccess { ver ->
                    transient.update { it.copy(serverEchoVersion = ver, statusMessage = "Сервер перезапущен: $ver") }
                    refreshDiagnostics()
                }
                .onFailure { err ->
                    transient.update { it.copy(errorMessage = err.message, statusMessage = null) }
                }
            transient.update { it.copy(isBusy = false) }
        }
    }

    fun checkUpdates(force: Boolean = true) {
        viewModelScope.launch {
            transient.update { it.copy(isBusy = true, errorMessage = null) }
            runCatching { api.checkUpdate(force) }
                .onSuccess { upd -> transient.update { it.copy(updateCheck = upd) } }
                .onFailure { err -> transient.update { it.copy(errorMessage = err.message) } }
            transient.update { it.copy(isBusy = false) }
        }
    }

    fun applyUpdate() {
        viewModelScope.launch {
            transient.update { it.copy(isBusy = true, errorMessage = null) }
            runCatching { api.applyUpdate() }
                .onSuccess { res -> transient.update { it.copy(statusMessage = "${res.status}: ${res.version}") } }
                .onFailure { err -> transient.update { it.copy(errorMessage = err.message) } }
            transient.update { it.copy(isBusy = false) }
        }
    }

    fun clearMessages() {
        transient.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    fun setManifestUrl(url: String) {
        viewModelScope.launch {
            preferencesRepository.setServerManifestUrl(url)
            transient.update { it.copy(availableCompanionUpdate = null, statusMessage = "URL манифеста сохранён") }
        }
    }

    fun saveManifestUrlAndCheck(url: String) {
        viewModelScope.launch {
            transient.update { it.copy(isBusy = true, errorMessage = null, availableCompanionUpdate = null) }
            try {
                preferencesRepository.setServerManifestUrl(url)
                val manifest = companionInstaller.fetchManifest(url)
                transient.update {
                    it.copy(
                        availableCompanionUpdate = manifest,
                        statusMessage = "Манифест v${manifest.version} загружен",
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                transient.update { it.copy(errorMessage = err.message ?: "Ошибка проверки манифеста") }
            } finally {
                transient.update { it.copy(isBusy = false) }
            }
        }
    }

    fun checkCompanionUpdate() {
        viewModelScope.launch {
            transient.update { it.copy(isBusy = true, errorMessage = null) }
            try {
                val url = preferencesRepository.preferences.first().serverManifestUrl
                val manifest = companionInstaller.fetchManifest(url)
                transient.update {
                    it.copy(
                        availableCompanionUpdate = manifest,
                        statusMessage = "Манифест v${manifest.version} загружен",
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                transient.update { it.copy(errorMessage = err.message ?: "Ошибка проверки манифеста") }
            } finally {
                transient.update { it.copy(isBusy = false) }
            }
        }
    }

    fun onResumeCheckInstallPermission(canInstall: Boolean) {
        val current = CompanionInstallBus.state.value
        val next = reconcileInstallPermissionOnResume(current, canInstall)
        if (next != current) {
            CompanionInstallBus.emit(next)
        }
    }

    fun installOrUpdateCompanion() {
        when (CompanionInstallBus.state.value) {
            CompanionInstallState.CheckingManifest,
            is CompanionInstallState.Downloading,
            CompanionInstallState.Verifying,
            CompanionInstallState.AwaitingUserConfirmation -> return
            else -> Unit
        }
        installJob?.cancel()
        installJob = viewModelScope.launch {
            val url = preferencesRepository.preferences.first().serverManifestUrl
            companionInstaller.startInstall(url)
        }
    }

    fun resetInstallState() {
        CompanionInstallBus.emit(CompanionInstallState.Idle)
    }

    fun refreshKeepAliveStatus() {
        viewModelScope.launch {
            val prefs = preferencesRepository.preferences.first()
            syncKeepAliveStatus(prefs.rootKeepAlive)
        }
    }

    fun setRootKeepAlive(enabled: Boolean) {
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                localServerController.configureRootKeepAlive(enabled)
            }
            if (ok) {
                preferencesRepository.setRootKeepAlive(enabled)
                val status = withContext(Dispatchers.IO) {
                    localServerController.readKeepAliveStatus(enabled)
                }
                transient.update { it.copy(keepAliveStatus = status, errorMessage = null) }
            } else {
                val prefs = preferencesRepository.preferences.first()
                syncKeepAliveStatus(prefs.rootKeepAlive)
                transient.update {
                    it.copy(errorMessage = "Не удалось обновить Root-удержание в локальном сервере")
                }
            }
        }
    }

    private suspend fun syncKeepAliveStatus(fallbackRootKeepAlive: Boolean) {
        val status = withContext(Dispatchers.IO) {
            localServerController.readKeepAliveStatus(fallbackRootKeepAlive)
        }
        if (status.rootKeepAliveEnabled != fallbackRootKeepAlive) {
            preferencesRepository.setRootKeepAlive(status.rootKeepAliveEnabled)
        }
        transient.update { it.copy(keepAliveStatus = status) }
    }

    private fun handleNetworkError(profileId: String, err: Throwable, fallback: String) {
        val certEx = findCause<UntrustedServerCertificateException>(err)
        if (certEx != null) {
            transient.update {
                it.copy(
                    pendingCertPinPrompt = PendingCertPinPrompt(
                        profileId = profileId,
                        subject = certEx.subject,
                        sha256Pin = certEx.sha256Pin,
                    ),
                )
            }
        } else {
            transient.update { it.copy(errorMessage = err.message ?: fallback) }
        }
    }

    private inline fun <reified T : Throwable> findCause(t: Throwable): T? {
        var cur: Throwable? = t
        while (cur != null) {
            if (cur is T) return cur
            cur = cur.cause
        }
        return null
    }
}
