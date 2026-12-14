package com.torrclient.rs.core.profiles

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileRepositoryTest {

    @Test
    fun `null preserves password empty clears it and decrypt runs once per unchanged ciphertext`() = runTest {
        val dataStore = InMemoryPreferencesDataStore()
        var decryptCount = 0
        val cipher = object : SecretCipher {
            override fun encrypt(plainText: String): String = "enc:$plainText"
            override fun decrypt(cipherText: String): String {
                decryptCount++
                return cipherText.removePrefix("enc:")
            }
        }

        val initialRepo = ProfileRepository(dataStore = dataStore, cipher = cipher, scope = backgroundScope)
        val profile = ServerProfile(id = "nas", name = "NAS", url = "http://192.0.2.10:8090", username = "admin")
        initialRepo.upsertProfile(profile, newPlainPassword = "secret", activate = true)

        // Fresh repository instance forces cold read from DataStore.
        val repo = ProfileRepository(dataStore = dataStore, cipher = cipher, scope = backgroundScope)
        val firstResolved = repo.awaitActive()
        assertEquals("secret", firstResolved.plainPassword)
        assertEquals(1, decryptCount)

        // Repeated decrypts for unchanged ciphertext hit the in-memory cache.
        assertEquals("secret", repo.awaitActive().plainPassword)
        assertEquals("secret", repo.decryptPassword(firstResolved.profile))
        assertEquals(1, decryptCount)

        // Updating username with newPlainPassword = null preserves stored encryptedPassword.
        val beforeNull = repo.profiles.first().first { it.id == "nas" }
        repo.upsertProfile(beforeNull.copy(username = "root"), newPlainPassword = null, activate = true)
        val afterNull = repo.awaitActive()
        assertEquals("root", afterNull.profile.username)
        assertEquals("enc:secret", afterNull.profile.encryptedPassword)
        assertEquals("secret", afterNull.plainPassword)
        assertEquals(1, decryptCount)

        // Updating with newPlainPassword = "" clears password and evicts cache.
        repo.upsertProfile(afterNull.profile, newPlainPassword = "", activate = true)
        val afterClear = repo.awaitActive()
        assertTrue(afterClear.profile.encryptedPassword.isEmpty())
        assertEquals("", afterClear.plainPassword)
        assertEquals(1, decryptCount)
    }

    private class InMemoryPreferencesDataStore : DataStore<Preferences> {
        private val mutex = Mutex()
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            mutex.withLock {
                transform(state.value).also { state.value = it }
            }
    }
}
