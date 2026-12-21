package com.example.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface AppDao {
    // Proxies (starts strictly empty — 0 proxies)
    @Query("SELECT * FROM proxy_nodes ORDER BY id DESC")
    fun observeProxies(): Flow<List<ProxyNodeEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProxy(node: ProxyNodeEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProxies(nodes: List<ProxyNodeEntity>)

    @Update
    suspend fun updateProxy(node: ProxyNodeEntity)

    @Query("DELETE FROM proxy_nodes WHERE id = :id")
    suspend fun deleteProxy(id: Long)

    @Query("DELETE FROM proxy_nodes")
    suspend fun clearAllProxies()

    // Schedules
    @Query("SELECT * FROM schedules ORDER BY id DESC")
    fun observeSchedules(): Flow<List<ScheduleEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSchedule(schedule: ScheduleEntity): Long

    @Update
    suspend fun updateSchedule(schedule: ScheduleEntity)

    @Query("DELETE FROM schedules WHERE id = :id")
    suspend fun deleteSchedule(id: Long)

    // History
    @Query("SELECT * FROM history_entries ORDER BY timestampMs DESC LIMIT 200")
    fun observeHistory(): Flow<List<HistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistory(entry: HistoryEntity): Long

    @Query("DELETE FROM history_entries")
    suspend fun clearHistory()

    // Activity Logs
    @Query("SELECT * FROM activity_logs ORDER BY timestampMs DESC LIMIT 300")
    fun observeActivityLogs(): Flow<List<ActivityLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertActivityLog(log: ActivityLogEntity): Long

    @Query("DELETE FROM activity_logs")
    suspend fun clearActivityLogs()

    @Query("DELETE FROM proxy_nodes")
    suspend fun nukeProxies()

    @Query("DELETE FROM schedules")
    suspend fun nukeSchedules()

    @Query("DELETE FROM history_entries")
    suspend fun nukeHistory()

    @Query("DELETE FROM activity_logs")
    suspend fun nukeLogs()
}
