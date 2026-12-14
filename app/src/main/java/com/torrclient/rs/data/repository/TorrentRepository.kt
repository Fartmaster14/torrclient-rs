package com.torrclient.rs.data.repository

import com.torrclient.rs.core.network.ProfileRequestScope
import com.torrclient.rs.core.network.StaleProfileRequestException
import com.torrclient.rs.core.network.TorrServerApiClient
import com.torrclient.rs.core.network.UploadTorrentFile
import com.torrclient.rs.core.network.dto.TorrServerJson
import com.torrclient.rs.core.network.dto.TorrentStatus
import com.torrclient.rs.core.network.dto.ViewedDto
import com.torrclient.rs.core.profiles.ActiveProfileSnapshot
import com.torrclient.rs.data.db.TorrentDao
import com.torrclient.rs.data.db.TorrentEntity
import com.torrclient.rs.data.db.ViewedDao
import com.torrclient.rs.data.db.ViewedEntity
import com.torrclient.rs.data.db.mergeTorrentEntity
import com.torrclient.rs.data.db.toEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface TorrentLocalStore {
    fun observeTorrents(): Flow<List<TorrentEntity>>
    fun observeTorrent(hash: String): Flow<TorrentEntity?> = flowOf(null)
    fun observeViewed(): Flow<List<ViewedEntity>>
    fun observeViewedByHash(hash: String): Flow<List<ViewedEntity>>
    suspend fun getTorrent(hash: String): TorrentEntity?
    suspend fun replaceAllTorrents(items: List<TorrentEntity>)
    suspend fun upsertTorrent(item: TorrentEntity)
    suspend fun upsertTorrents(items: List<TorrentEntity>)
    suspend fun updateLocalPosterPath(hash: String, localPath: String)
    suspend fun deleteTorrent(hash: String)
    suspend fun clearAllTorrents()
    suspend fun replaceAllViewed(items: List<ViewedEntity>)
    suspend fun upsertViewed(item: ViewedEntity)
    suspend fun deleteViewed(hash: String, fileIndex: Int)
    suspend fun clearAllViewed()
}

class RoomTorrentLocalStore(
    private val torrentDao: TorrentDao,
    private val viewedDao: ViewedDao,
) : TorrentLocalStore {
    override fun observeTorrents(): Flow<List<TorrentEntity>> = torrentDao.observeAll()
    override fun observeTorrent(hash: String): Flow<TorrentEntity?> = torrentDao.observeByHash(hash)
    override fun observeViewed(): Flow<List<ViewedEntity>> = viewedDao.observeAll()
    override fun observeViewedByHash(hash: String): Flow<List<ViewedEntity>> = viewedDao.observeByHash(hash)
    override suspend fun getTorrent(hash: String): TorrentEntity? = torrentDao.getByHash(hash)
    override suspend fun replaceAllTorrents(items: List<TorrentEntity>) =
        torrentDao.replaceAllPreservingLocalPosters(items)
    override suspend fun upsertTorrent(item: TorrentEntity) =
        torrentDao.upsertPreservingMetadata(item)
    override suspend fun upsertTorrents(items: List<TorrentEntity>) =
        torrentDao.upsertAllPreservingMetadata(items)
    override suspend fun updateLocalPosterPath(hash: String, localPath: String) =
        torrentDao.updateLocalPosterPath(hash, localPath)
    override suspend fun deleteTorrent(hash: String) {
        torrentDao.deleteByHash(hash)
        viewedDao.deleteByHash(hash)
    }
    override suspend fun clearAllTorrents() = torrentDao.clearAll()
    override suspend fun replaceAllViewed(items: List<ViewedEntity>) = viewedDao.replaceAll(items)
    override suspend fun upsertViewed(item: ViewedEntity) = viewedDao.upsert(item)
    override suspend fun deleteViewed(hash: String, fileIndex: Int) {
        if (fileIndex == -1) viewedDao.deleteByHash(hash) else viewedDao.deleteForFile(hash, fileIndex)
    }
    override suspend fun clearAllViewed() = viewedDao.clearAll()
}

/**
 * Single Source of Truth combining Room local cache and [TorrServerApiClient].
 */
class TorrentRepository(
    private val api: TorrServerApiClient,
    private val store: TorrentLocalStore,
    private val activeSnapshots: StateFlow<ActiveProfileSnapshot>? = null,
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val stateMutex = Mutex()
    private var cacheOwnerProfileId: String? = null
    private var mutationRevision: Long = 0L
    private var lastListCache: Triple<String, String, List<TorrentStatus>>? = null
    private var inFlightRefresh: Triple<String, Long, CompletableDeferred<List<TorrentStatus>>>? = null

    val torrents: Flow<List<TorrentEntity>> = store.observeTorrents()
    val viewed: Flow<List<ViewedEntity>> = store.observeViewed()

    fun observeTorrent(hash: String): Flow<TorrentEntity?> = store.observeTorrent(hash)

    fun viewedForTorrent(hash: String): Flow<List<ViewedEntity>> = store.observeViewedByHash(hash)

    suspend fun getCachedTorrent(hash: String): TorrentEntity? = store.getTorrent(hash)

    suspend fun onProfileActivated(profileId: String) {
        stateMutex.withLock {
            ensureCacheOwnerLocked(profileId)
        }
    }

    suspend fun refreshTorrents(requestScope: ProfileRequestScope? = null): List<TorrentStatus> {
        val targetOwner = currentTargetOwner(requestScope)
        var ownedDeferred: CompletableDeferred<List<TorrentStatus>>? = null
        var startRevision = 0L
        val existingDeferred = stateMutex.withLock {
            ensureCacheOwnerLocked(targetOwner)
            val currentInFlight = inFlightRefresh
            if (currentInFlight != null &&
                currentInFlight.first == targetOwner &&
                currentInFlight.second == mutationRevision
            ) {
                currentInFlight.third
            } else {
                startRevision = mutationRevision
                val deferred = CompletableDeferred<List<TorrentStatus>>()
                ownedDeferred = deferred
                inFlightRefresh = Triple(targetOwner, startRevision, deferred)
                null
            }
        }
        if (existingDeferred != null) {
            return existingDeferred.await()
        }

        val deferred = ownedDeferred!!
        return try {
            val raw = api.listTorrentsRaw(requestScope)
            val parsedResult = withContext(defaultDispatcher) {
                val cached = lastListCache
                if (cached != null && cached.first == targetOwner && cached.second == raw) {
                    null to cached.third
                } else {
                    val decoded: List<TorrentStatus> = TorrServerJson.decodeFromString(raw)
                    val entities = decoded.map { it.toEntity() }
                    entities to decoded
                }
            }

            val entities = parsedResult.first
            val statuses = parsedResult.second
            stateMutex.withLock {
                val latestSnapshotOwner = activeSnapshots?.value?.takeIf { it.isLoaded }?.profile?.id
                if (latestSnapshotOwner != null && latestSnapshotOwner != targetOwner) {
                    throw StaleProfileRequestException(targetOwner, latestSnapshotOwner)
                }
                if (cacheOwnerProfileId != targetOwner) {
                    throw StaleProfileRequestException(targetOwner, cacheOwnerProfileId.orEmpty())
                }
                if (mutationRevision != startRevision) {
                    deferred.complete(statuses)
                    return statuses
                }
                if (entities != null) {
                    store.replaceAllTorrents(entities)
                    lastListCache = Triple(targetOwner, raw, statuses)
                }
            }
            deferred.complete(statuses)
            statuses
        } catch (t: Throwable) {
            deferred.completeExceptionally(t)
            throw t
        } finally {
            stateMutex.withLock {
                if (inFlightRefresh?.third === deferred) {
                    inFlightRefresh = null
                }
            }
        }
    }

    suspend fun refreshViewed(
        hash: String = "",
        requestScope: ProfileRequestScope? = null,
    ): List<ViewedDto> {
        val targetOwner = currentTargetOwner(requestScope)
        val startRevision = stateMutex.withLock {
            ensureCacheOwnerLocked(targetOwner)
            mutationRevision
        }
        val list = api.listViewed(hash, requestScope)
        val entities = withContext(defaultDispatcher) {
            list.map { it.toEntity() }
        }
        stateMutex.withLock {
            val latestSnapshotOwner = activeSnapshots?.value?.takeIf { it.isLoaded }?.profile?.id
            if (latestSnapshotOwner != null && latestSnapshotOwner != targetOwner) {
                throw StaleProfileRequestException(targetOwner, latestSnapshotOwner)
            }
            if (cacheOwnerProfileId != targetOwner) {
                throw StaleProfileRequestException(targetOwner, cacheOwnerProfileId.orEmpty())
            }
            if (mutationRevision == startRevision) {
                store.replaceAllViewed(entities)
            }
        }
        return list
    }

    suspend fun refreshAll(requestScope: ProfileRequestScope? = null) {
        refreshTorrents(requestScope)
        refreshViewed(requestScope = requestScope)
    }

    suspend fun wakeAndGetTorrent(hash: String, persistToCache: Boolean = true): TorrentStatus {
        val status = api.getTorrent(hash)
        if (persistToCache) {
            mutateCacheLocked {
                upsertPreservingPoster(status)
            }
        }
        return status
    }

    suspend fun addMagnet(
        link: String,
        title: String = "",
        poster: String = "",
        category: String = "",
        data: String = "",
        saveToDb: Boolean = true,
    ): TorrentStatus {
        val status = api.addTorrent(link, title, poster, category, data, saveToDb)
        if (saveToDb) {
            mutateCacheLocked {
                upsertPreservingPoster(status)
            }
        }
        return status
    }

    suspend fun uploadTorrents(
        files: List<UploadTorrentFile>,
        save: Boolean = true,
        title: String = "",
        category: String = "",
        poster: String = "",
        data: String = "",
    ): List<TorrentStatus> {
        val added = api.uploadTorrents(files, save, title, category, poster, data)
        if (save && added.isNotEmpty()) {
            mutateCacheLocked {
                val entities = added.map { status ->
                    val existing = store.getTorrent(status.hash)
                    mergeTorrentEntity(existing, status.toEntity())
                }
                store.upsertTorrents(entities)
            }
        }
        return added
    }

    suspend fun updateTorrentMetadata(
        hash: String,
        title: String? = null,
        poster: String? = null,
        category: String? = null,
        data: String? = null,
    ) {
        api.updateTorrent(hash, title, poster, category, data)
        mutateCacheLocked {}
        refreshTorrents()
    }

    suspend fun dropTorrent(hash: String) {
        api.dropTorrent(hash)
        mutateCacheLocked {}
        refreshTorrents()
    }

    suspend fun removeTorrent(hash: String) {
        api.removeTorrent(hash)
        mutateCacheLocked {
            store.deleteTorrent(hash)
        }
    }

    suspend fun wipeTorrents() {
        api.wipeTorrents()
        mutateCacheLocked {
            store.clearAllTorrents()
            store.clearAllViewed()
        }
    }

    suspend fun markViewed(hash: String, fileIndex: Int, timecode: Double = 0.0) {
        api.setViewed(hash, fileIndex, timecode)
        mutateCacheLocked {
            store.upsertViewed(ViewedEntity(hash, fileIndex, timecode))
        }
    }

    suspend fun clearViewed(hash: String, fileIndex: Int = -1) {
        api.removeViewed(hash, fileIndex)
        mutateCacheLocked {
            store.deleteViewed(hash, fileIndex)
        }
    }

    suspend fun updateLocalPosterPath(hash: String, localPath: String) {
        store.updateLocalPosterPath(hash, localPath)
    }

    private fun currentTargetOwner(requestScope: ProfileRequestScope?): String =
        requestScope?.profileId
            ?: activeSnapshots?.value?.takeIf { it.isLoaded }?.profile?.id
            ?: DEFAULT_OWNER

    private suspend fun ensureCacheOwnerLocked(profileId: String) {
        if (cacheOwnerProfileId != profileId) {
            cacheOwnerProfileId = profileId
            mutationRevision++
            lastListCache = null
            store.clearAllTorrents()
            store.clearAllViewed()
        }
    }

    private suspend inline fun mutateCacheLocked(crossinline block: suspend () -> Unit) {
        stateMutex.withLock {
            val activeOwner = activeSnapshots?.value?.takeIf { it.isLoaded }?.profile?.id
            if (activeOwner != null) {
                ensureCacheOwnerLocked(activeOwner)
            }
            mutationRevision++
            lastListCache = null
            block()
        }
    }

    private suspend fun upsertPreservingPoster(status: TorrentStatus) {
        val existing = store.getTorrent(status.hash)
        store.upsertTorrent(mergeTorrentEntity(existing, status.toEntity()))
    }

    private companion object {
        const val DEFAULT_OWNER = "__default__"
    }
}
