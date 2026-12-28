package com.mochyy.mochymusic.db.entities

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A source-owned aggregate snapshot. It is deliberately separate from event rows because
 * aggregate exports do not contain enough information to recreate individual plays.
 */
@Immutable
@Entity(tableName = "imported_listening_archive")
data class ImportedListeningArchive(
    @PrimaryKey val source: String,
    val fingerprint: String,
    val importedAt: Long,
    val archiveJson: String,
)
