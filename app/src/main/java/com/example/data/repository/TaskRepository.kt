package com.example.data.repository

import com.example.data.local.DayPilotDao
import com.example.data.local.TaskEntity
import com.example.data.local.ToolAuditEntity
import com.example.data.model.DateUtils
import com.example.data.model.TaskFrequency
import com.example.data.model.TaskPriority
import com.example.data.model.TaskStatus
import kotlinx.coroutines.flow.Flow

class TaskRepository(private val dao: DayPilotDao) {

    val tasks: Flow<List<TaskEntity>> = dao.observeAllTasks()
    val auditLog: Flow<List<ToolAuditEntity>> = dao.observeAuditLog()

    suspend fun seedInitialTasksIfEmpty() {
        if (dao.getTaskCount() > 0) return
        val today = DateUtils.todayIso()
        val starters = listOf(
            TaskEntity(
                title = "Morning hydration & 15m mobility",
                notes = "Start the morning with water and light stretching before screens.",
                category = "Health",
                priority = TaskPriority.HIGH.wireValue,
                dueDate = today,
                dueTime = "07:30",
                frequency = TaskFrequency.DAILY.wireValue,
                completedCount = 4
            ),
            TaskEntity(
                title = "Deep focus sprint: top 2 priorities",
                notes = "90-minute uninterrupted work block with phone on silent.",
                category = "Focus",
                priority = TaskPriority.HIGH.wireValue,
                dueDate = today,
                dueTime = "09:30",
                frequency = TaskFrequency.DAILY.wireValue,
                completedCount = 3
            ),
            TaskEntity(
                title = "Weekly review & grocery planning",
                notes = "Audit calendar, clear inbox, and prep weekly shopping list.",
                category = "Personal",
                priority = TaskPriority.MEDIUM.wireValue,
                dueDate = DateUtils.addDays(today, 2),
                dueTime = "17:00",
                frequency = TaskFrequency.WEEKLY.wireValue,
                completedCount = 2
            ),
            TaskEntity(
                title = "Pay monthly utility bill",
                notes = "Confirm autopay receipt and archive confirmation.",
                category = "Errands",
                priority = TaskPriority.LOW.wireValue,
                dueDate = today,
                dueTime = "19:00",
                frequency = TaskFrequency.NONE.wireValue
            )
        )
        starters.forEach { dao.insertTask(it) }
    }

    suspend fun getSnapshot(): List<TaskEntity> = dao.getAllTasksSnapshot()

    suspend fun getTaskById(id: Long): TaskEntity? = dao.getTaskById(id)

    suspend fun createTask(
        title: String,
        notes: String = "",
        category: String = "Focus",
        priority: TaskPriority = TaskPriority.MEDIUM,
        dueDate: String = DateUtils.todayIso(),
        dueTime: String = "09:00",
        frequency: TaskFrequency = TaskFrequency.NONE
    ): TaskEntity {
        val cleanTitle = title.trim().ifBlank { "Untitled task" }
        val cleanDate = dueDate.trim().ifBlank { DateUtils.todayIso() }
        val cleanTime = dueTime.trim().ifBlank { "09:00" }
        val entity = TaskEntity(
            title = cleanTitle,
            notes = notes.trim(),
            category = category.trim().ifBlank { "Focus" },
            priority = priority.wireValue,
            dueDate = cleanDate,
            dueTime = cleanTime,
            frequency = frequency.wireValue,
            status = TaskStatus.PENDING.wireValue
        )
        val id = dao.insertTask(entity)
        return entity.copy(id = id)
    }

    suspend fun updateTask(task: TaskEntity): TaskEntity {
        dao.updateTask(task)
        return task
    }

    suspend fun completeTask(taskId: Long): String {
        val task = dao.getTaskById(taskId)
            ?: return "Task #$taskId not found in SQLite database."

        return when (task.frequencyEnum) {
            TaskFrequency.DAILY -> {
                val nextDate = DateUtils.addDays(task.dueDate, 1)
                val updated = task.copy(
                    dueDate = nextDate,
                    completedCount = task.completedCount + 1,
                    status = TaskStatus.PENDING.wireValue
                )
                dao.updateTask(updated)
                "Completed daily task '${task.title}' (${updated.completedCount}x). Rolled forward to $nextDate."
            }
            TaskFrequency.WEEKLY -> {
                val nextDate = DateUtils.addDays(task.dueDate, 7)
                val updated = task.copy(
                    dueDate = nextDate,
                    completedCount = task.completedCount + 1,
                    status = TaskStatus.PENDING.wireValue
                )
                dao.updateTask(updated)
                "Completed weekly task '${task.title}' (${updated.completedCount}x). Rolled forward to $nextDate."
            }
            TaskFrequency.NONE -> {
                val nextStatus = if (task.isCompleted) TaskStatus.PENDING else TaskStatus.COMPLETED
                val nextCount = if (nextStatus == TaskStatus.COMPLETED) task.completedCount + 1 else task.completedCount
                val updated = task.copy(
                    status = nextStatus.wireValue,
                    completedCount = nextCount
                )
                dao.updateTask(updated)
                if (nextStatus == TaskStatus.COMPLETED) {
                    "Marked one-time task '${task.title}' as completed."
                } else {
                    "Reopened task '${task.title}'."
                }
            }
        }
    }

    suspend fun deleteTask(taskId: Long): String {
        val task = dao.getTaskById(taskId)
            ?: return "Task #$taskId not found."
        dao.deleteTaskById(taskId)
        return "Deleted task #${task.id} ('${task.title}') from SQLite."
    }

    suspend fun recordAudit(
        toolName: String,
        argumentsJson: String,
        decision: String,
        resultSummary: String
    ) {
        dao.insertAuditEntry(
            ToolAuditEntity(
                toolName = toolName,
                argumentsJson = argumentsJson,
                decision = decision,
                resultSummary = resultSummary
            )
        )
    }

    suspend fun clearAuditLog() {
        dao.clearAuditLog()
    }
}
