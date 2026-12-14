package com.torrclient.rs.data.db

import androidx.room3.Entity
import com.torrclient.rs.core.network.dto.ViewedDto

@Entity(
    tableName = "viewed",
    primaryKeys = ["hash", "fileIndex"],
)
data class ViewedEntity(
    val hash: String,
    val fileIndex: Int,
    val timecode: Double,
) {
    fun toDto(): ViewedDto = ViewedDto(
        hash = hash,
        fileIndex = fileIndex,
        timecode = timecode,
    )
}

fun ViewedDto.toEntity(): ViewedEntity = ViewedEntity(
    hash = hash,
    fileIndex = fileIndex,
    timecode = timecode,
)
