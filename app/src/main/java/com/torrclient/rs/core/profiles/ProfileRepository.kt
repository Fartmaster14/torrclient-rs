package com.torrclient.rs.core.profiles

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.torrclient.rs.core.network.dto.TorrServerJson
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString

private val Context.profileDataStore: DataStore<Preferences> by preferencesDataStore(name = "server_profiles")

data class ResolvedServerProfile(
    val profile: ServerProfile,
    val plainPassword: String,
)

data class ActiveProfileSnapshot(
    val revision: Long,
    val profile: ServerProfile,
    val plainPassword: String,
    val isLoaded: Boolean,
)

interface ActiveProfileProvider {
    fun currentActive(): ResolvedServerProfile
    fun activeSnapshot(): ActiveProfileSnapshot? = null
    suspend fun awaitActive(): ResolvedServerProfile = currentActive()
}

class ProfileRepository(
    private val dataStore: DataStore<Preferences>,
    private val cipher: SecretCipher,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : ActiveProfileProvider {

    constructor(context: Context, cipher: SecretCipher = AndroidKeyStoreSecretCipher()) : this(
        dataStore = context.applicationContext.profileDataStore,
        cipher = cipher,
    )

    private val decryptedCache = ConcurrentHashMap<String, Pair<String, String>>()
    private val revisionCounter = AtomicLong(0L)
    private val snapshotMutex = Mutex()
    private val _activeProfileSnapshot = MutableStateFlow(
        ActiveProfileSnapshot(
            revision = 0L,
            profile = ServerProfile.defaultLocal(),
            plainPassword = "",
            isLoaded = false,
        ),
    )

    val profiles: Flow<List<ServerProfile>> = dataStore.data.map { prefs ->
        decodeProfiles(prefs[KEY_PROFILES])
    }

    val activeProfileSnapshot: StateFlow<ActiveProfileSnapshot> = _activeProfileSnapshot.asStateFlow()

    val activeProfile: Flow<ServerProfile> = activeProfileSnapshot
        .filter { it.isLoaded }
        .map { it.profile }
        .distinctUntilChanged()

    val activeProfileState: StateFlow<ServerProfile> = activeProfileSnapshot
        .map { it.profile }
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = ServerProfile.defaultLocal(),
        )

    init {
        scope.launch {
            dataStore.data.collect { prefs ->
                applyPreferences(prefs)
            }
        }
    }

    private suspend fun applyPreferences(prefs: Preferences): ActiveProfileSnapshot =
        snapshotMutex.withLock {
            val list = decodeProfiles(prefs[KEY_PROFILES])
            val activeId = prefs[KEY_ACTIVE_ID] ?: ServerProfile.LOCAL_ID
            val profile = list.firstOrNull { it.id == activeId } ?: list.first()
            val current = _activeProfileSnapshot.value
            if (current.isLoaded && current.profile == profile) {
                return@withLock current
            }
            val plain = withContext(ioDispatcher) { decryptPassword(profile) }
            val next = ActiveProfileSnapshot(
                revision = revisionCounter.incrementAndGet(),
                profile = profile,
                plainPassword = plain,
                isLoaded = true,
            )
            _activeProfileSnapshot.value = next
            next
        }

    override fun activeSnapshot(): ActiveProfileSnapshot = activeProfileSnapshot.value

    override fun currentActive(): ResolvedServerProfile {
        val snap = activeProfileSnapshot.value
        return ResolvedServerProfile(profile = snap.profile, plainPassword = snap.plainPassword)
    }

    suspend fun awaitLoadedSnapshot(): ActiveProfileSnapshot {
        val current = _activeProfileSnapshot.value
        if (current.isLoaded) return current
        return applyPreferences(dataStore.data.first())
    }

    override suspend fun awaitActive(): ResolvedServerProfile {
        val snap = awaitLoadedSnapshot()
        return ResolvedServerProfile(profile = snap.profile, plainPassword = snap.plainPassword)
    }

    fun decryptPassword(profile: ServerProfile): String {
        if (profile.encryptedPassword.isEmpty()) {
            decryptedCache.remove(profile.id)
            return ""
        }
        val cached = decryptedCache[profile.id]
        if (cached != null && cached.first == profile.encryptedPassword) {
            return cached.second
        }
        val plain = runCatching { cipher.decrypt(profile.encryptedPassword) }.getOrDefault("")
        decryptedCache[profile.id] = profile.encryptedPassword to plain
        return plain
    }

    suspend fun setActiveProfile(profileId: String) {
        val committed = dataStore.edit { prefs ->
            prefs[KEY_ACTIVE_ID] = profileId
        }
        applyPreferences(committed)
    }

    suspend fun upsertProfile(
        profile: ServerProfile,
        newPlainPassword: String? = null,
        activate: Boolean = false,
    ) {
        val encrypted = withContext(ioDispatcher) {
            when {
                newPlainPassword == null -> profile.encryptedPassword
                newPlainPassword.isEmpty() -> ""
                else -> cipher.encrypt(newPlainPassword)
            }
        }
        when {
            encrypted.isEmpty() -> decryptedCache.remove(profile.id)
            newPlainPassword != null -> decryptedCache[profile.id] = encrypted to newPlainPassword
        }
        val normalizedUrl = profile.url.trim().trimEnd('/')
        val updated = profile.copy(url = normalizedUrl, encryptedPassword = encrypted)

        val committed = dataStore.edit { prefs ->
            val current = decodeProfiles(prefs[KEY_PROFILES]).toMutableList()
            val idx = current.indexOfFirst { it.id == updated.id }
            if (idx >= 0) current[idx] = updated else current.add(updated)
            prefs[KEY_PROFILES] = TorrServerJson.encodeToString(current)
            if (activate) {
                prefs[KEY_ACTIVE_ID] = updated.id
            }
        }
        applyPreferences(committed)
    }

    suspend fun deleteProfile(profileId: String) {
        if (profileId == ServerProfile.LOCAL_ID) return
        decryptedCache.remove(profileId)
        val committed = dataStore.edit { prefs ->
            val current = decodeProfiles(prefs[KEY_PROFILES]).filterNot { it.id == profileId }
            prefs[KEY_PROFILES] = TorrServerJson.encodeToString(current)
            if (prefs[KEY_ACTIVE_ID] == profileId) {
                prefs[KEY_ACTIVE_ID] = ServerProfile.LOCAL_ID
            }
        }
        applyPreferences(committed)
    }

    suspend fun trustCertificatePin(profileId: String, certPinSha256: String) {
        val committed = dataStore.edit { prefs ->
            val current = decodeProfiles(prefs[KEY_PROFILES]).map { p ->
                if (p.id == profileId) p.copy(certPinSha256 = certPinSha256) else p
            }
            prefs[KEY_PROFILES] = TorrServerJson.encodeToString(current)
        }
        applyPreferences(committed)
    }

    private fun decodeProfiles(raw: String?): List<ServerProfile> {
        val parsed = if (raw.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching { TorrServerJson.decodeFromString<List<ServerProfile>>(raw) }.getOrDefault(emptyList())
        }
        return if (parsed.any { it.id == ServerProfile.LOCAL_ID }) {
            parsed
        } else {
            listOf(ServerProfile.defaultLocal()) + parsed
        }
    }

    private companion object {
        val KEY_PROFILES = stringPreferencesKey("profiles_json")
        val KEY_ACTIVE_ID = stringPreferencesKey("active_profile_id")
    }
}
