package com.torrclient.rs.tvhome

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.provider.BaseColumns
import androidx.tvprovider.media.tv.Channel
import androidx.tvprovider.media.tv.ChannelLogoUtils
import androidx.tvprovider.media.tv.PreviewProgram
import androidx.tvprovider.media.tv.TvContractCompat
import androidx.tvprovider.media.tv.WatchNextProgram
import com.torrclient.rs.R
import com.torrclient.rs.core.player.KodiPlaybackSelector
import com.torrclient.rs.core.profiles.ServerProfile
import com.torrclient.rs.data.db.TorrentDao
import com.torrclient.rs.data.db.TorrentEntity
import com.torrclient.rs.ui.common.TorrentTitleCleaner
import java.net.URLEncoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class ChannelProgramSpec(
    val providerId: String,
    val title: String,
    val posterUri: String,
    val intentUri: String,
    val weight: Int,
    val isSeries: Boolean,
)

data class ExistingProgramRow(
    val programId: Long,
    val providerId: String,
    val title: String,
    val posterUri: String,
    val weight: Int,
    val type: Int = -1,
    val intentUri: String = "",
)

data class ChannelSyncDiff(
    val toInsert: List<ChannelProgramSpec>,
    val toUpdate: List<Pair<Long, ChannelProgramSpec>>,
    val toDeleteIds: List<Long>,
)

object TvChannelDiff {
    fun compute(
        existing: List<ExistingProgramRow>,
        desired: List<ChannelProgramSpec>,
    ): ChannelSyncDiff {
        val existingByKey = existing.associateBy { it.providerId }
        val desiredByKey = desired.associateBy { it.providerId }

        val toInsert = desired.filter { it.providerId !in existingByKey }
        val toDeleteIds = existing.filter { it.providerId !in desiredByKey }.map { it.programId }
        val toUpdate = desired.mapNotNull { spec ->
            val prev = existingByKey[spec.providerId] ?: return@mapNotNull null
            val expectedType = if (spec.isSeries) {
                TvContractCompat.PreviewPrograms.TYPE_TV_SERIES
            } else {
                TvContractCompat.PreviewPrograms.TYPE_MOVIE
            }
            val changed = prev.title != spec.title ||
                prev.posterUri != spec.posterUri ||
                prev.weight != spec.weight ||
                (prev.type != -1 && prev.type != expectedType) ||
                (prev.intentUri.isNotEmpty() && prev.intentUri != spec.intentUri)
            if (changed) prev.programId to spec else null
        }
        return ChannelSyncDiff(toInsert = toInsert, toUpdate = toUpdate, toDeleteIds = toDeleteIds)
    }

    fun buildPlayTrampolineUri(
        hash: String,
        fileId: Int,
        profileId: String = ServerProfile.LOCAL_ID,
    ): String {
        val encodedProfile = URLEncoder.encode(profileId, "UTF-8")
        return "torrclient://play?hash=$hash&id=$fileId&profile=$encodedProfile"
    }
}

class TvChannelSyncManager(
    private val context: Context,
    private val torrentDao: TorrentDao,
    private val posterCacheManager: PosterCacheManager,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val activeProfileIdProvider: () -> String = { ServerProfile.LOCAL_ID },
) {
    private val syncMutex = Mutex()

    suspend fun syncChannelFromCache(): Boolean = withContext(ioDispatcher) {
        syncMutex.withLock {
            val channelId = getOrCreateChannelId() ?: return@withLock false
            val profileId = activeProfileIdProvider()
            val entities = torrentDao.getAllSnapshot().take(MAX_CHANNEL_ITEMS)
            val posterUpdates = LinkedHashMap<String, Pair<String, String>>()
            val desired = entities.mapIndexedNotNull { index, entity ->
                toProgramSpec(
                    entity = entity,
                    weight = MAX_CHANNEL_ITEMS - index,
                    profileId = profileId,
                    posterUpdates = posterUpdates,
                )
            }
            if (posterUpdates.isNotEmpty()) {
                torrentDao.updateLocalPosterPaths(posterUpdates)
            }
            val existing = queryExistingPrograms(channelId) ?: return@withLock false
            val diff = TvChannelDiff.compute(existing, desired)

            val resolver = context.contentResolver
            var hadIncompleteWrite = false
            diff.toDeleteIds.forEach { progId ->
                val deleted = try {
                    resolver.delete(TvContractCompat.buildPreviewProgramUri(progId), null, null) >= 0
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    false
                }
                if (!deleted) hadIncompleteWrite = true
            }
            diff.toUpdate.forEach { (progId, spec) ->
                val program = buildPreviewProgram(channelId, spec)
                val updated = try {
                    resolver.update(TvContractCompat.buildPreviewProgramUri(progId), program.toContentValues(), null, null) >= 0
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    false
                }
                if (!updated) hadIncompleteWrite = true
            }
            diff.toInsert.forEach { spec ->
                val program = buildPreviewProgram(channelId, spec)
                val inserted = try {
                    resolver.insert(TvContractCompat.PreviewPrograms.CONTENT_URI, program.toContentValues()) != null
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    false
                }
                if (!inserted) hadIncompleteWrite = true
            }

            val watchNextFileNames = queryWatchNextPosterFileNames()
            if (!hadIncompleteWrite && watchNextFileNames != null) {
                val desiredFileNames = desired.mapNotNull { Uri.parse(it.posterUri).lastPathSegment }.toSet()
                posterCacheManager.pruneUnused(desiredFileNames + watchNextFileNames)
            }
            !hadIncompleteWrite
        }
    }

    suspend fun addOrUpdateWatchNext(hash: String, fileId: Int) = withContext(ioDispatcher) {
        syncMutex.withLock {
            val entity = torrentDao.getByHash(hash) ?: return@withLock
            val profileId = activeProfileIdProvider()
            val files = entity.fileStats()
            val cleaned = TorrentTitleCleaner.clean(entity.title, entity.name, files.map { it.path })
            val posterUri = posterCacheManager.ensureCachedPosterUri(entity.hash, entity.poster, cleaned.displayTitle)
                ?: return@withLock
            if (!isSafeLauncherPosterUri(posterUri)) return@withLock

            val localPath = posterUri.toString()
            if (entity.localPosterPath != localPath) {
                torrentDao.updateLocalPosterPathIfSourceMatches(
                    hash = entity.hash,
                    expectedPoster = entity.poster,
                    localPath = localPath,
                )
            }

            val targetFile = files.firstOrNull { it.id == fileId }?.takeIf { KodiPlaybackSelector.isPlayableMedia(it.path) }
                ?: files.firstOrNull { KodiPlaybackSelector.isPlayableMedia(it.path) }
                ?: files.firstOrNull { it.id == fileId }
                ?: files.firstOrNull()
            val effectiveFileId = targetFile?.id ?: fileId

            val providerId = "$hash:$effectiveFileId"
            val intentUri = Uri.parse(TvChannelDiff.buildPlayTrampolineUri(hash, effectiveFileId, profileId))
            val program = WatchNextProgram.Builder()
                .setType(TvContractCompat.WatchNextPrograms.TYPE_MOVIE)
                .setWatchNextType(TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE)
                .setLastEngagementTimeUtcMillis(System.currentTimeMillis())
                .setTitle(cleaned.displayTitle)
                .setPosterArtUri(posterUri)
                .setPosterArtAspectRatio(TvContractCompat.PreviewPrograms.ASPECT_RATIO_2_3)
                .setIntentUri(intentUri)
                .setInternalProviderId(providerId)
                .build()

            val resolver = context.contentResolver
            val existingId = findWatchNextProgramId(providerId)
            try {
                if (existingId != null) {
                    resolver.update(
                        TvContractCompat.buildWatchNextProgramUri(existingId),
                        program.toContentValues(),
                        null,
                        null,
                    )
                } else {
                    resolver.insert(TvContractCompat.WatchNextPrograms.CONTENT_URI, program.toContentValues())
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            }
        }
    }

    private suspend fun toProgramSpec(
        entity: TorrentEntity,
        weight: Int,
        profileId: String,
        posterUpdates: MutableMap<String, Pair<String, String>>,
    ): ChannelProgramSpec? {
        val files = entity.fileStats()
        val playableFile = files.firstOrNull { KodiPlaybackSelector.isPlayableMedia(it.path) }
            ?: files.firstOrNull()
        val firstFileId = playableFile?.id ?: 1
        val playableCount = files.count { KodiPlaybackSelector.isPlayableMedia(it.path) }
        val isSeries = if (playableCount > 0) playableCount > 1 else files.size > 1
        val cleaned = TorrentTitleCleaner.clean(entity.title, entity.name, listOfNotNull(files.firstOrNull()?.path))
        val posterUri = posterCacheManager.ensureCachedPosterUri(entity.hash, entity.poster, cleaned.displayTitle)
            ?: return null
        if (!isSafeLauncherPosterUri(posterUri)) return null

        val localPath = posterUri.toString()
        if (entity.localPosterPath != localPath) {
            posterUpdates[entity.hash] = entity.poster to localPath
        }
        return ChannelProgramSpec(
            providerId = "${entity.hash}:$firstFileId",
            title = cleaned.displayTitle,
            posterUri = localPath,
            intentUri = TvChannelDiff.buildPlayTrampolineUri(entity.hash, firstFileId, profileId),
            weight = weight,
            isSeries = isSeries,
        )
    }

    private fun getOrCreateChannelId(): Long? {
        val resolver = context.contentResolver
        val projection = arrayOf(BaseColumns._ID, TvContractCompat.Channels.COLUMN_INTERNAL_PROVIDER_ID)
        try {
            val cursor = resolver.query(TvContractCompat.Channels.CONTENT_URI, projection, null, null, null)
                ?: return null
            cursor.use {
                val idIdx = it.getColumnIndex(BaseColumns._ID)
                val provIdx = it.getColumnIndex(TvContractCompat.Channels.COLUMN_INTERNAL_PROVIDER_ID)
                while (it.moveToNext()) {
                    if (provIdx >= 0 && it.getString(provIdx) == CHANNEL_PROVIDER_ID) {
                        val existingId = it.getLong(idIdx)
                        storeChannelLogoSafely(existingId)
                        return existingId
                    }
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            return null
        }

        val channel = Channel.Builder()
            .setType(TvContractCompat.Channels.TYPE_PREVIEW)
            .setDisplayName(context.getString(R.string.app_name))
            .setInternalProviderId(CHANNEL_PROVIDER_ID)
            .setAppLinkIntentUri(Uri.parse("torrclient://home"))
            .build()

        val uri = runCatching {
            resolver.insert(TvContractCompat.Channels.CONTENT_URI, channel.toContentValues())
        }.getOrNull() ?: return null

        val channelId = ContentUris.parseId(uri)
        storeChannelLogoSafely(channelId)
        runCatching { TvContractCompat.requestChannelBrowsable(context, channelId) }
        return channelId
    }

    private fun storeChannelLogoSafely(channelId: Long) {
        runCatching {
            val drawable = context.applicationInfo.loadIcon(context.packageManager)
            val bitmap = if (drawable is BitmapDrawable && drawable.bitmap != null) {
                drawable.bitmap
            } else {
                val w = drawable.intrinsicWidth.coerceAtLeast(192)
                val h = drawable.intrinsicHeight.coerceAtLeast(192)
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bmp ->
                    val canvas = Canvas(bmp)
                    drawable.setBounds(0, 0, canvas.width, canvas.height)
                    drawable.draw(canvas)
                }
            }
            ChannelLogoUtils.storeChannelLogo(context, channelId, bitmap)
        }
    }

    private fun queryExistingPrograms(channelId: Long): List<ExistingProgramRow>? {
        val out = mutableListOf<ExistingProgramRow>()
        val uri = TvContractCompat.buildPreviewProgramsUriForChannel(channelId)
        val projection = arrayOf(
            BaseColumns._ID,
            TvContractCompat.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID,
            TvContractCompat.PreviewPrograms.COLUMN_TITLE,
            TvContractCompat.PreviewPrograms.COLUMN_POSTER_ART_URI,
            TvContractCompat.PreviewPrograms.COLUMN_WEIGHT,
            TvContractCompat.PreviewPrograms.COLUMN_TYPE,
            TvContractCompat.PreviewPrograms.COLUMN_INTENT_URI,
        )
        return try {
            val cursor = context.contentResolver.query(uri, projection, null, null, null) ?: return null
            cursor.use {
                val idIdx = it.getColumnIndex(BaseColumns._ID)
                val provIdx = it.getColumnIndex(TvContractCompat.PreviewPrograms.COLUMN_INTERNAL_PROVIDER_ID)
                val titleIdx = it.getColumnIndex(TvContractCompat.PreviewPrograms.COLUMN_TITLE)
                val posterIdx = it.getColumnIndex(TvContractCompat.PreviewPrograms.COLUMN_POSTER_ART_URI)
                val weightIdx = it.getColumnIndex(TvContractCompat.PreviewPrograms.COLUMN_WEIGHT)
                val typeIdx = it.getColumnIndex(TvContractCompat.PreviewPrograms.COLUMN_TYPE)
                val intentIdx = it.getColumnIndex(TvContractCompat.PreviewPrograms.COLUMN_INTENT_URI)
                while (it.moveToNext()) {
                    out.add(
                        ExistingProgramRow(
                            programId = it.getLong(idIdx),
                            providerId = if (provIdx >= 0) it.getString(provIdx).orEmpty() else "",
                            title = if (titleIdx >= 0) it.getString(titleIdx).orEmpty() else "",
                            posterUri = if (posterIdx >= 0) it.getString(posterIdx).orEmpty() else "",
                            weight = if (weightIdx >= 0) it.getInt(weightIdx) else 0,
                            type = if (typeIdx >= 0) it.getInt(typeIdx) else -1,
                            intentUri = if (intentIdx >= 0) it.getString(intentIdx).orEmpty() else "",
                        ),
                    )
                }
            }
            out
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    private fun queryWatchNextPosterFileNames(): Set<String>? {
        val out = mutableSetOf<String>()
        val projection = arrayOf(TvContractCompat.WatchNextPrograms.COLUMN_POSTER_ART_URI)
        return try {
            val cursor = context.contentResolver.query(
                TvContractCompat.WatchNextPrograms.CONTENT_URI,
                projection,
                null,
                null,
                null,
            ) ?: return null
            cursor.use {
                val uriIdx = it.getColumnIndex(TvContractCompat.WatchNextPrograms.COLUMN_POSTER_ART_URI)
                while (it.moveToNext()) {
                    if (uriIdx >= 0) {
                        val raw = it.getString(uriIdx).orEmpty()
                        val fileName = Uri.parse(raw).lastPathSegment
                        if (!fileName.isNullOrBlank()) {
                            out.add(fileName)
                        }
                    }
                }
            }
            out
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    private fun findWatchNextProgramId(providerId: String): Long? {
        val projection = arrayOf(BaseColumns._ID, TvContractCompat.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID)
        return runCatching {
            context.contentResolver.query(TvContractCompat.WatchNextPrograms.CONTENT_URI, projection, null, null, null)
                ?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(BaseColumns._ID)
                    val provIdx = cursor.getColumnIndex(TvContractCompat.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID)
                    while (cursor.moveToNext()) {
                        if (provIdx >= 0 && cursor.getString(provIdx) == providerId) {
                            return@use cursor.getLong(idIdx)
                        }
                    }
                    null
                }
        }.getOrNull()
    }

    private fun buildPreviewProgram(channelId: Long, spec: ChannelProgramSpec): PreviewProgram =
        PreviewProgram.Builder()
            .setChannelId(channelId)
            .setType(
                if (spec.isSeries) {
                    TvContractCompat.PreviewPrograms.TYPE_TV_SERIES
                } else {
                    TvContractCompat.PreviewPrograms.TYPE_MOVIE
                },
            )
            .setTitle(spec.title)
            .setPosterArtUri(Uri.parse(spec.posterUri))
            .setPosterArtAspectRatio(TvContractCompat.PreviewPrograms.ASPECT_RATIO_2_3)
            .setIntentUri(Uri.parse(spec.intentUri))
            .setInternalProviderId(spec.providerId)
            .setWeight(spec.weight)
            .build()

    companion object {
        const val CHANNEL_PROVIDER_ID = "torrclient_library"
        const val MAX_CHANNEL_ITEMS = 20

        fun isSafeLauncherPosterUri(uri: Uri): Boolean {
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme == "content") return true
            val host = uri.host?.lowercase().orEmpty()
            return host != "127.0.0.1" && host != "localhost" && scheme == "https"
        }
    }
}
