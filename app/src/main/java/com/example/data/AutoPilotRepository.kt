package com.example.data

import kotlinx.coroutines.flow.Flow

class AutoPilotRepository(private val dao: AppDao) {
    val proxies: Flow<List<ProxyNodeEntity>> = dao.observeProxies()
    val schedules: Flow<List<ScheduleEntity>> = dao.observeSchedules()
    val history: Flow<List<HistoryEntity>> = dao.observeHistory()
    val activityLogs: Flow<List<ActivityLogEntity>> = dao.observeActivityLogs()

    suspend fun insertProxy(node: ProxyNodeEntity): Long = dao.insertProxy(node)
    suspend fun insertProxies(nodes: List<ProxyNodeEntity>) = dao.insertProxies(nodes)
    suspend fun updateProxy(node: ProxyNodeEntity) = dao.updateProxy(node)
    suspend fun deleteProxy(id: Long) = dao.deleteProxy(id)
    suspend fun clearAllProxies() = dao.clearAllProxies()

    suspend fun insertSchedule(schedule: ScheduleEntity): Long = dao.insertSchedule(schedule)
    suspend fun updateSchedule(schedule: ScheduleEntity) = dao.updateSchedule(schedule)
    suspend fun deleteSchedule(id: Long) = dao.deleteSchedule(id)

    suspend fun insertHistory(entry: HistoryEntity): Long = dao.insertHistory(entry)
    suspend fun clearHistory() = dao.clearHistory()

    suspend fun addLog(title: String, detail: String, level: String = "INFO") {
        dao.insertActivityLog(ActivityLogEntity(title = title, detail = detail, level = level))
    }

    suspend fun clearLogs() = dao.clearActivityLogs()

    suspend fun resetVault() {
        dao.nukeProxies()
        dao.nukeSchedules()
        dao.nukeHistory()
        dao.nukeLogs()
    }
}
