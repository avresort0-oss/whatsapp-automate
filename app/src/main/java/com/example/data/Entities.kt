package com.example.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "templates")
data class TemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val name: String,
    val content: String,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "contact_groups")
data class ContactGroupEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val name: String,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "contacts",
    foreignKeys = [
        ForeignKey(
            entity = ContactGroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["groupId"])]
)
data class ContactEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val groupId: Int,
    val name: String,
    val phone: String
)

@Entity(tableName = "history_logs")
data class HistoryLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val phone: String,
    val contactName: String,
    val message: String,
    val status: String, // "SENT (AUTO)", "SENT (SEMI-AUTO)", "FAILED (TIMEOUT)", "FAILED (INVALID NUMBER)"
    val mediaUri: String? = null,        // Path/URI of attached media, null if text-only
    val durationSeconds: Int = 0,        // Time spent dispatching this contact
    val timestamp: Long = System.currentTimeMillis()
)

/** Non-entity: result holder for the getDailyStats DAO query */
data class DailyStatRow(
    @ColumnInfo(name = "dayEpoch") val dayEpoch: Long,
    @ColumnInfo(name = "sentCount") val sentCount: Int,
    @ColumnInfo(name = "failedCount") val failedCount: Int
)

@Entity(tableName = "blacklist")
data class BlacklistEntity(
    @PrimaryKey val phone: String,
    val reason: String = "Opted-out (STOP)",
    val timestamp: Long = System.currentTimeMillis()
)
