package com.example.ai

import com.example.data.model.DateUtils
import com.example.data.model.TaskFrequency
import com.example.data.model.TaskPriority
import com.example.data.repository.TaskRepository
import org.json.JSONObject
import java.util.UUID

enum class ApprovalDecision {
    PENDING,
    APPROVED,
    REJECTED
}

data class McpToolProposal(
    val id: String = UUID.randomUUID().toString(),
    val toolName: String,
    val reason: String,
    val taskId: Long? = null,
    val title: String? = null,
    val notes: String? = null,
    val category: String? = null,
    val priority: String? = null,
    val dueDate: String? = null,
    val dueTime: String? = null,
    val frequency: String? = null,
    val decision: ApprovalDecision = ApprovalDecision.PENDING,
    val executionResult: String? = null
) {
    val requiresApproval: Boolean
        get() = toolName != "list_tasks" && toolName != "list_recurring_tasks"

    fun toArgumentsJson(): String {
        val obj = JSONObject()
        taskId?.let { obj.put("task_id", it) }
        title?.takeIf { it.isNotBlank() }?.let { obj.put("title", it) }
        frequency?.takeIf { it.isNotBlank() }?.let {
            obj.put("frequency", TaskFrequency.fromWire(it).wireValue)
        }
        dueDate?.takeIf { it.isNotBlank() }?.let { obj.put("due_date", it) }
        dueTime?.takeIf { it.isNotBlank() }?.let { obj.put("due_time", it) }
        priority?.takeIf { it.isNotBlank() }?.let {
            obj.put("priority", TaskPriority.fromWire(it).wireValue)
        }
        category?.takeIf { it.isNotBlank() }?.let { obj.put("category", it) }
        notes?.takeIf { it.isNotBlank() }?.let { obj.put("notes", it) }
        return obj.toString(2)
    }
}

class McpToolEngine(private val repository: TaskRepository) {

    suspend fun executeApproved(proposal: McpToolProposal): String {
        val argsJson = proposal.toArgumentsJson()
        val result = when (proposal.toolName) {
            "create_task" -> {
                val created = repository.createTask(
                    title = proposal.title ?: "New task",
                    notes = proposal.notes.orEmpty(),
                    category = proposal.category ?: "Focus",
                    priority = TaskPriority.fromWire(proposal.priority),
                    dueDate = proposal.dueDate?.takeIf { it.isNotBlank() } ?: DateUtils.todayIso(),
                    dueTime = proposal.dueTime?.takeIf { it.isNotBlank() } ?: "09:00",
                    frequency = TaskFrequency.fromWire(proposal.frequency)
                )
                "Created task #${created.id}: '${created.title}' (${created.frequencyEnum.label}, due ${created.dueDate} ${created.dueTime})."
            }

            "update_task" -> {
                val id = proposal.taskId
                val existing = if (id != null) repository.getTaskById(id) else null
                if (existing == null) {
                    "Update failed: task #${id ?: "?"} was not found in SQLite."
                } else {
                    val updated = existing.copy(
                        title = proposal.title?.takeIf { it.isNotBlank() } ?: existing.title,
                        notes = proposal.notes?.takeIf { it.isNotBlank() } ?: existing.notes,
                        category = proposal.category?.takeIf { it.isNotBlank() } ?: existing.category,
                        priority = proposal.priority?.takeIf { it.isNotBlank() }
                            ?.let { TaskPriority.fromWire(it).wireValue } ?: existing.priority,
                        dueDate = proposal.dueDate?.takeIf { it.isNotBlank() } ?: existing.dueDate,
                        dueTime = proposal.dueTime?.takeIf { it.isNotBlank() } ?: existing.dueTime,
                        frequency = proposal.frequency?.takeIf { it.isNotBlank() }
                            ?.let { TaskFrequency.fromWire(it).wireValue } ?: existing.frequency
                    )
                    repository.updateTask(updated)
                    "Updated task #${updated.id}: '${updated.title}' (frequency: ${updated.frequencyEnum.wireValue}, due ${updated.dueDate} ${updated.dueTime})."
                }
            }

            "complete_task" -> {
                val id = proposal.taskId
                if (id == null) {
                    "Complete failed: missing task_id."
                } else {
                    repository.completeTask(id)
                }
            }

            "delete_task" -> {
                val id = proposal.taskId
                if (id == null) {
                    "Delete failed: missing task_id."
                } else {
                    repository.deleteTask(id)
                }
            }

            else -> "Unsupported MCP tool '${proposal.toolName}'."
        }

        repository.recordAudit(
            toolName = proposal.toolName,
            argumentsJson = argsJson,
            decision = "APPROVED",
            resultSummary = result
        )
        return result
    }

    suspend fun recordRejection(proposal: McpToolProposal): String {
        val summary = "Human rejected MCP tool '${proposal.toolName}'. No SQLite changes made."
        repository.recordAudit(
            toolName = proposal.toolName,
            argumentsJson = proposal.toArgumentsJson(),
            decision = "REJECTED",
            resultSummary = summary
        )
        return summary
    }
}
