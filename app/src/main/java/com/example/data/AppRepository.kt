package com.example.data

import kotlinx.coroutines.flow.Flow

class AppRepository(private val appDao: AppDao) {
    // Templates
    val allTemplates: Flow<List<TemplateEntity>> = appDao.getAllTemplates()

    suspend fun insertTemplate(template: TemplateEntity) {
        appDao.insertTemplate(template)
    }

    suspend fun deleteTemplateById(id: Int) {
        appDao.deleteTemplateById(id)
    }

    // Contact Groups
    val allContactGroups: Flow<List<ContactGroupEntity>> = appDao.getAllContactGroups()

    suspend fun insertContactGroup(group: ContactGroupEntity): Long {
        return appDao.insertContactGroup(group)
    }

    suspend fun deleteContactGroupById(id: Int) {
        appDao.deleteContactGroupById(id)
    }

    // Contacts
    fun getContactsForGroup(groupId: Int): Flow<List<ContactEntity>> {
        return appDao.getContactsForGroup(groupId)
    }

    suspend fun getContactsForGroupSync(groupId: Int): List<ContactEntity> {
        return appDao.getContactsForGroupSync(groupId)
    }

    suspend fun insertContact(contact: ContactEntity) {
        appDao.insertContact(contact)
    }

    suspend fun deleteContactById(id: Int) {
        appDao.deleteContactById(id)
    }

    // History Logs
    val allHistoryLogs: Flow<List<HistoryLogEntity>> = appDao.getAllHistoryLogs()

    suspend fun insertHistoryLog(log: HistoryLogEntity) {
        appDao.insertHistoryLog(log)
    }

    suspend fun clearHistoryLogs() {
        appDao.clearHistoryLogs()
    }

    suspend fun getDailyStats(since: Long): List<DailyStatRow> {
        return appDao.getDailyStats(since)
    }

    // Blacklist
    val allBlacklisted: Flow<List<BlacklistEntity>> = appDao.getAllBlacklisted()

    suspend fun insertBlacklist(entity: BlacklistEntity) {
        appDao.insertBlacklist(entity)
    }

    suspend fun deleteBlacklist(phone: String) {
        appDao.deleteBlacklist(phone)
    }

    suspend fun isBlacklisted(phone: String): Boolean {
        return appDao.isBlacklisted(phone) > 0
    }
}
