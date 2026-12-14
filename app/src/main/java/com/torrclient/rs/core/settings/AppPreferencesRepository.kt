package com.torrclient.rs.core.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.torrclient.rs.BuildConfig
import com.torrclient.rs.core.player.PlayerTarget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.appPrefsDataStore: DataStore<Preferences> by preferencesDataStore(name = "app_preferences")

enum class UiModeOverride(val label: String) {
    AUTO("Авто (TV / Mobile)"),
    TV("Android TV"),
    MOBILE("Смартфон"),
}

enum class PosterScale(val label: String, val columns: Int, val titleFontSp: Int) {
    COMPACT("Компактный", 6, 12),
    MEDIUM("Средний", 5, 13),
    LARGE("Крупный", 4, 14),
}

data class AppPreferences(
    val selectedPlayer: PlayerTarget = PlayerTarget.SYSTEM,
    val uiModeOverride: UiModeOverride = UiModeOverride.AUTO,
    val posterScale: PosterScale = PosterScale.MEDIUM,
    val autoStartOnBoot: Boolean = false,
    val usePlayShortcutPath: Boolean = false,
    val kodiPlaylistEnabled: Boolean = true,
    val rootKeepAlive: Boolean = false,
    val serverManifestUrl: String = BuildConfig.SERVER_MANIFEST_URL,
)

class AppPreferencesRepository(
    private val dataStore: DataStore<Preferences>,
) {
    constructor(context: Context) : this(context.applicationContext.appPrefsDataStore)

    val preferences: Flow<AppPreferences> = dataStore.data.map { prefs ->
        val player = runCatching {
            PlayerTarget.valueOf(prefs[KEY_PLAYER] ?: PlayerTarget.SYSTEM.name)
        }.getOrDefault(PlayerTarget.SYSTEM)
        val uiMode = runCatching {
            UiModeOverride.valueOf(prefs[KEY_UI_MODE] ?: UiModeOverride.AUTO.name)
        }.getOrDefault(UiModeOverride.AUTO)
        val posterScale = runCatching {
            PosterScale.valueOf(prefs[KEY_POSTER_SCALE] ?: PosterScale.MEDIUM.name)
        }.getOrDefault(PosterScale.MEDIUM)
        AppPreferences(
            selectedPlayer = player,
            uiModeOverride = uiMode,
            posterScale = posterScale,
            autoStartOnBoot = prefs[KEY_AUTO_START_BOOT] ?: false,
            usePlayShortcutPath = prefs[KEY_USE_PLAY_SHORTCUT] ?: false,
            kodiPlaylistEnabled = prefs[KEY_KODI_PLAYLIST] ?: true,
            rootKeepAlive = prefs[KEY_ROOT_KEEP_ALIVE] ?: false,
            serverManifestUrl = prefs[KEY_SERVER_MANIFEST_URL] ?: BuildConfig.SERVER_MANIFEST_URL,
        )
    }

    suspend fun setSelectedPlayer(target: PlayerTarget) {
        dataStore.edit { it[KEY_PLAYER] = target.name }
    }

    suspend fun setUiModeOverride(mode: UiModeOverride) {
        dataStore.edit { it[KEY_UI_MODE] = mode.name }
    }

    suspend fun setPosterScale(scale: PosterScale) {
        dataStore.edit { it[KEY_POSTER_SCALE] = scale.name }
    }

    suspend fun setAutoStartOnBoot(enabled: Boolean) {
        dataStore.edit { it[KEY_AUTO_START_BOOT] = enabled }
    }

    suspend fun setUsePlayShortcutPath(enabled: Boolean) {
        dataStore.edit { it[KEY_USE_PLAY_SHORTCUT] = enabled }
    }

    suspend fun setKodiPlaylistEnabled(enabled: Boolean) {
        dataStore.edit { it[KEY_KODI_PLAYLIST] = enabled }
    }

    suspend fun setRootKeepAlive(enabled: Boolean) {
        dataStore.edit { it[KEY_ROOT_KEEP_ALIVE] = enabled }
    }

    suspend fun setServerManifestUrl(url: String) {
        dataStore.edit { it[KEY_SERVER_MANIFEST_URL] = url.trim() }
    }

    private companion object {
        val KEY_PLAYER = stringPreferencesKey("selected_player")
        val KEY_UI_MODE = stringPreferencesKey("ui_mode_override")
        val KEY_POSTER_SCALE = stringPreferencesKey("poster_scale")
        val KEY_AUTO_START_BOOT = booleanPreferencesKey("auto_start_boot")
        val KEY_USE_PLAY_SHORTCUT = booleanPreferencesKey("use_play_shortcut")
        val KEY_KODI_PLAYLIST = booleanPreferencesKey("kodi_playlist_enabled")
        val KEY_ROOT_KEEP_ALIVE = booleanPreferencesKey("root_keep_alive")
        val KEY_SERVER_MANIFEST_URL = stringPreferencesKey("server_manifest_url")
    }
}
