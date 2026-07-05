package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface AppDao {
    // Templates
    @Query("SELECT * FROM templates ORDER BY timestamp DESC")
    fun getAllTemplates(): Flow<List<TemplateEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTemplate(template: TemplateEntity)

    @Query("DELETE FROM templates WHERE id = :id")
    suspend fun deleteTemplateById(id: Int)

    // Contact Groups
    @Query("SELECT * FROM contact_groups ORDER BY timestamp DESC")
    fun getAllContactGroups(): Flow<List<ContactGroupEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertContactGroup(group: ContactGroupEntity): Long

    @Query("DELETE FROM contact_groups WHERE id = :id")
    suspend fun deleteContactGroupById(id: Int)

    // Contacts
    @Query("SELECT * FROM contacts WHERE groupId = :groupId ORDER BY id ASC")
    fun getContactsForGroup(groupId: Int): Flow<List<ContactEntity>>

    @Query("SELECT * FROM contacts WHERE groupId = :groupId")
    suspend fun getContactsForGroupSync(groupId: Int): List<ContactEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertContact(contact: ContactEntity)

    @Query("DELETE FROM contacts WHERE id = :id")
    suspend fun deleteContactById(id: Int)

    // History Logs
    @Query("SELECT * FROM history_logs ORDER BY timestamp DESC")
    fun getAllHistoryLogs(): Flow<List<HistoryLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistoryLog(log: HistoryLogEntity)

    @Query("DELETE FROM history_logs")
    suspend fun clearHistoryLogs()

    // Returns count of SENT vs FAILED per day for the last 7 days
    // Groups by floored date (midnight epoch ms) for charting
    @Query("""
        SELECT (timestamp / 86400000) * 86400000 AS dayEpoch,
               SUM(CASE WHEN status LIKE 'SENT%' THEN 1 ELSE 0 END) AS sentCount,
               SUM(CASE WHEN status LIKE 'FAILED%' THEN 1 ELSE 0 END) AS failedCount
        FROM history_logs
        WHERE timestamp >= :since
        GROUP BY dayEpoch
        ORDER BY dayEpoch ASC
    """)
    suspend fun getDailyStats(since: Long): List<DailyStatRow>

    // Blacklist
    @Query("SELECT * FROM blacklist ORDER BY timestamp DESC")
    fun getAllBlacklisted(): Flow<List<BlacklistEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBlacklist(entity: BlacklistEntity)

    @Query("DELETE FROM blacklist WHERE phone = :phone")
    suspend fun deleteBlacklist(phone: String)

    @Query("SELECT COUNT(*) FROM blacklist WHERE phone = :phone")
    suspend fun isBlacklisted(phone: String): Int
}
