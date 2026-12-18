package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DayPilotDao {
    @Query(
        """
        SELECT * FROM tasks
        ORDER BY
            CASE status WHEN 'PENDING' THEN 0 ELSE 1 END ASC,
            due_date ASC,
            due_time ASC,
            id DESC
        """
    )
    fun observeAllTasks(): Flow<List<TaskEntity>>

    @Query("SELECT * FROM tasks ORDER BY id ASC")
    suspend fun getAllTasksSnapshot(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE id = :id LIMIT 1")
    suspend fun getTaskById(id: Long): TaskEntity?

    @Query("SELECT COUNT(*) FROM tasks")
    suspend fun getTaskCount(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTask(task: TaskEntity): Long

    @Update
    suspend fun updateTask(task: TaskEntity)

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun deleteTaskById(id: Long): Int

    @Query("SELECT * FROM tool_audit_log ORDER BY timestamp DESC LIMIT 50")
    fun observeAuditLog(): Flow<List<ToolAuditEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAuditEntry(entry: ToolAuditEntity): Long

    @Query("DELETE FROM tool_audit_log")
    suspend fun clearAuditLog()
}
