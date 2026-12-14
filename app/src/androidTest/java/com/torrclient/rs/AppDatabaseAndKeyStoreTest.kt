package com.torrclient.rs

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.torrclient.rs.core.network.dto.TorrentFileStat
import com.torrclient.rs.core.network.dto.TorrentStat
import com.torrclient.rs.core.network.dto.TorrentStatus
import com.torrclient.rs.core.profiles.AndroidKeyStoreSecretCipher
import com.torrclient.rs.data.db.AppDatabase
import com.torrclient.rs.data.db.ViewedEntity
import com.torrclient.rs.data.db.toEntity
import com.torrclient.rs.tvhome.PosterCacheManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppDatabaseAndKeyStoreTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder<AppDatabase>(context)
            .setDriver(AndroidSQLiteDriver())
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun roomPreservesLocalPosterPathAndSortsByTimestampDesc() = runBlocking {
        val dao = db.torrentDao()
        val older = TorrentStatus(
            hash = "hash_old",
            title = "Older",
            poster = "https://example.com/a.jpg",
            timestamp = 100L,
            stat = TorrentStat.IN_DB,
            fileStats = listOf(TorrentFileStat(1, "old.mkv", 1024L)),
        ).toEntity(localPosterPath = "content://com.torrclient.rs.fileprovider/tv_posters/hash_old.jpg")

        val newer = TorrentStatus(
            hash = "hash_new",
            title = "Newer",
            poster = "",
            timestamp = 200L,
            stat = TorrentStat.WORKING,
        ).toEntity()

        dao.upsertAll(listOf(older, newer))
        dao.replaceAllPreservingLocalPosters(
            listOf(
                older.copy(localPosterPath = ""),
                newer,
            ),
        )

        val snapshot = dao.getAllSnapshot()
        assertEquals(listOf("hash_new", "hash_old"), snapshot.map { it.hash })
        assertEquals(
            "content://com.torrclient.rs.fileprovider/tv_posters/hash_old.jpg",
            snapshot[1].localPosterPath,
        )

        val viewedDao = db.viewedDao()
        viewedDao.upsert(ViewedEntity("hash_old", 1, 123.5))
        viewedDao.replaceAll(listOf(ViewedEntity("hash_old", 1, 456.0)))
        val viewed = db.viewedDao().observeByHash("hash_old").first()
        assertEquals(1, viewed.size)
        assertEquals(456.0, viewed.first().timecode, 0.0)
    }

    @Test
    fun androidKeyStoreCipherRoundTripsSecret() {
        val cipher = AndroidKeyStoreSecretCipher(keyAlias = "torrclient_test_key_v1")
        val secret = "test-nas-pass"
        val encrypted = cipher.encrypt(secret)
        assertNotEquals(secret, encrypted)
        assertTrue(encrypted.isNotEmpty())
        assertEquals(secret, cipher.decrypt(encrypted))
    }

    @Test
    fun posterCacheGeneratesContentUriForMissingOrLoopbackPoster() = runBlocking {
        val manager = PosterCacheManager(context)
        val uri = manager.ensureCachedPosterUri(
            hash = "test_instr_hash",
            posterUrl = "http://127.0.0.1:8090/poster.jpg",
            title = "Test Movie",
        )
        assertTrue(uri != null && uri.scheme == "content")
        assertTrue(uri!!.toString().contains("com.torrclient.rs.posters"))
    }
}
