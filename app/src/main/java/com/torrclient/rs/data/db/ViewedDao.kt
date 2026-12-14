package com.torrclient.rs.data.db

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface ViewedDao {
    @Query("SELECT * FROM viewed")
    fun observeAll(): Flow<List<ViewedEntity>>

    @Query("SELECT * FROM viewed WHERE hash = :hash")
    fun observeByHash(hash: String): Flow<List<ViewedEntity>>

    @Query("SELECT * FROM viewed")
    suspend fun getAllSnapshot(): List<ViewedEntity>

    @Upsert
    suspend fun upsert(entity: ViewedEntity)

    @Upsert
    suspend fun upsertAll(entities: List<ViewedEntity>)

    @Query("DELETE FROM viewed WHERE hash = :hash AND fileIndex = :fileIndex")
    suspend fun deleteForFile(hash: String, fileIndex: Int)

    @Query("DELETE FROM viewed WHERE hash = :hash")
    suspend fun deleteByHash(hash: String)

    @Query("DELETE FROM viewed")
    suspend fun clearAll()

    @Transaction
    suspend fun replaceAll(fresh: List<ViewedEntity>) {
        val existing = getAllSnapshot()
        if (fresh.isEmpty()) {
            if (existing.isNotEmpty()) {
                clearAll()
            }
            return
        }
        val existingByKey = existing.associateBy { it.hash to it.fileIndex }
        val freshByKey = fresh.associateBy { it.hash to it.fileIndex }
        for (old in existing) {
            if (!freshByKey.containsKey(old.hash to old.fileIndex)) {
                deleteForFile(old.hash, old.fileIndex)
            }
        }
        val toUpsert = fresh.filter { item ->
            existingByKey[item.hash to item.fileIndex] != item
        }
        if (toUpsert.isNotEmpty()) {
            upsertAll(toUpsert)
        }
    }
}
