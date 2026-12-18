package com.example.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.data.model.TaskFrequency
import com.example.data.model.TaskPriority
import com.example.data.model.TaskStatus

@Entity(tableName = "tasks")
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val notes: String = "",
    val category: String = "Focus",
    val priority: String = TaskPriority.MEDIUM.wireValue,
    @ColumnInfo(name = "due_date") val dueDate: String,
    @ColumnInfo(name = "due_time") val dueTime: String = "09:00",
    val frequency: String = TaskFrequency.NONE.wireValue,
    val status: String = TaskStatus.PENDING.wireValue,
    @ColumnInfo(name = "completed_count") val completedCount: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long = System.currentTimeMillis()
) {
    val frequencyEnum: TaskFrequency get() = TaskFrequency.fromWire(frequency)
    val priorityEnum: TaskPriority get() = TaskPriority.fromWire(priority)
    val statusEnum: TaskStatus get() = TaskStatus.fromWire(status)
    val isRecurring: Boolean get() = frequencyEnum != TaskFrequency.NONE
    val isCompleted: Boolean get() = statusEnum == TaskStatus.COMPLETED
}

@Entity(tableName = "tool_audit_log")
data class ToolAuditEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    @ColumnInfo(name = "tool_name") val toolName: String,
    @ColumnInfo(name = "arguments_json") val argumentsJson: String,
    val decision: String,
    @ColumnInfo(name = "result_summary") val resultSummary: String,
    val timestamp: Long = System.currentTimeMillis()
)
