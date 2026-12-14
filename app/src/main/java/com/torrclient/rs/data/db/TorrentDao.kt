package com.torrclient.rs.data.db

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TorrentDao {
    @Query("SELECT * FROM torrents ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<TorrentEntity>>

    @Query("SELECT * FROM torrents WHERE hash = :hash LIMIT 1")
    fun observeByHash(hash: String): Flow<TorrentEntity?>

    @Query("SELECT * FROM torrents ORDER BY timestamp DESC")
    suspend fun getAllSnapshot(): List<TorrentEntity>

    @Query("SELECT * FROM torrents WHERE hash = :hash LIMIT 1")
    suspend fun getByHash(hash: String): TorrentEntity?

    @Upsert
    suspend fun upsert(entity: TorrentEntity)

    @Upsert
    suspend fun upsertAll(entities: List<TorrentEntity>)

    @Query("UPDATE torrents SET localPosterPath = :localPath WHERE hash = :hash")
    suspend fun updateLocalPosterPath(hash: String, localPath: String)

    @Query("UPDATE torrents SET localPosterPath = :localPath WHERE hash = :hash AND poster = :expectedPoster")
    suspend fun updateLocalPosterPathIfSourceMatches(
        hash: String,
        expectedPoster: String,
        localPath: String,
    )

    @Transaction
    suspend fun updateLocalPosterPaths(updates: Map<String, Pair<String, String>>) {
        for ((hash, pair) in updates) {
            updateLocalPosterPathIfSourceMatches(
                hash = hash,
                expectedPoster = pair.first,
                localPath = pair.second,
            )
        }
    }

    @Query("DELETE FROM torrents WHERE hash = :hash")
    suspend fun deleteByHash(hash: String)

    @Query("DELETE FROM torrents WHERE hash IN (:hashes)")
    suspend fun deleteByHashes(hashes: List<String>)

    @Query("DELETE FROM torrents")
    suspend fun clearAll()

    @Transaction
    suspend fun upsertPreservingMetadata(item: TorrentEntity) {
        val prev = getByHash(item.hash)
        val merged = mergeTorrentEntity(prev, item)
        if (prev == null || !isEquivalentTorrentEntity(prev, merged)) {
            upsert(merged)
        }
    }

    @Transaction
    suspend fun upsertAllPreservingMetadata(items: List<TorrentEntity>) {
        if (items.isEmpty()) return
        val existingByHash = getAllSnapshot().associateBy { it.hash }
        val toUpsert = ArrayList<TorrentEntity>(items.size)
        for (item in items) {
            val prev = existingByHash[item.hash]
            val merged = mergeTorrentEntity(prev, item)
            if (prev == null || !isEquivalentTorrentEntity(prev, merged)) {
                toUpsert.add(merged)
            }
        }
        if (toUpsert.isNotEmpty()) {
            upsertAll(toUpsert)
        }
    }

    @Transaction
    suspend fun replaceAllPreservingLocalPosters(fresh: List<TorrentEntity>) {
        val existingByHash = getAllSnapshot().associateBy { it.hash }
        val merged = fresh.map { item -> mergeTorrentEntity(existingByHash[item.hash], item) }
        val freshHashes = merged.mapTo(HashSet(merged.size)) { it.hash }
        val removedHashes = existingByHash.keys.filterNot { it in freshHashes }
        if (removedHashes.isNotEmpty()) {
            removedHashes.chunked(500).forEach { chunk ->
                deleteByHashes(chunk)
            }
        }
        val toUpsert = merged.filter { item ->
            val prev = existingByHash[item.hash]
            prev == null || !isEquivalentTorrentEntity(prev, item)
        }
        if (toUpsert.isNotEmpty()) {
            upsertAll(toUpsert)
        }
    }
}

internal fun mergeTorrentEntity(existing: TorrentEntity?, fresh: TorrentEntity): TorrentEntity {
    if (existing == null) return fresh
    val keepPoster = if (fresh.localPosterPath.isEmpty() && existing.localPosterPath.isNotEmpty() && existing.poster == fresh.poster) {
        existing.localPosterPath
    } else {
        fresh.localPosterPath
    }
    val keepFileStats = if (fresh.fileStatsJson.isBlank() && existing.fileStatsJson.isNotBlank()) {
        existing.fileStatsJson
    } else {
        fresh.fileStatsJson
    }
    return if (keepPoster != fresh.localPosterPath || keepFileStats != fresh.fileStatsJson) {
        fresh.copy(localPosterPath = keepPoster, fileStatsJson = keepFileStats)
    } else {
        fresh
    }
}

internal fun isEquivalentTorrentEntity(a: TorrentEntity, b: TorrentEntity): Boolean =
    a.copy(updatedAtMs = 0L) == b.copy(updatedAtMs = 0L)
