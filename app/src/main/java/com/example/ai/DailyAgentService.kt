package com.example.ai

import android.util.Log
import com.example.data.local.TaskEntity
import com.example.data.model.DateUtils
import com.example.data.model.TaskFrequency
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val TAG = "DailyAgentService"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

data class AgentPlanResponse(
    val assistantMessage: String,
    val reasoning: String,
    val proposals: List<McpToolProposal>
)

class DailyAgentService {

    private val toolProposalSchema = Schema.obj(
        properties = mapOf(
            "toolName" to Schema.enumeration(
                values = listOf("create_task", "update_task", "complete_task", "delete_task"),
                description = "The MCP tool to invoke after human approval."
            ),
            "reason" to Schema.string(description = "One-line reason why this tool call helps the user."),
            "taskId" to Schema.integer(description = "Existing SQLite task ID for update_task, complete_task, or delete_task.", nullable = true),
            "title" to Schema.string(description = "Task title for create_task or update_task.", nullable = true),
            "notes" to Schema.string(description = "Short helpful details or checklist notes.", nullable = true),
            "category" to Schema.enumeration(
                values = listOf("Focus", "Health", "Work", "Errands", "Personal"),
                description = "Task life category."
            ),
            "priority" to Schema.enumeration(
                values = listOf("HIGH", "MEDIUM", "LOW"),
                description = "Priority level."
            ),
            "dueDate" to Schema.string(description = "ISO date YYYY-MM-DD.", nullable = true),
            "dueTime" to Schema.string(description = "24-hour time HH:mm.", nullable = true),
            "frequency" to Schema.enumeration(
                values = listOf("none", "daily", "weekly"),
                description = "Recurrence schedule: none for one-time, daily for every day, weekly for every week."
            )
        ),
        optionalProperties = listOf("taskId", "title", "notes", "category", "priority", "dueDate", "dueTime", "frequency")
    )

    private val agentResponseSchema = Schema.obj(
        properties = mapOf(
            "assistantMessage" to Schema.string(
                description = "Warm, concise response directly answering the user and summarizing any proposed MCP actions."
            ),
            "reasoning" to Schema.string(
                description = "Short 1-sentence internal agent loop trace explaining how current SQLite tasks informed the plan."
            ),
            "proposedToolCalls" to Schema.array(
                items = toolProposalSchema,
                description = "Zero or more mutating MCP tool calls queued for human-in-the-loop approval."
            )
        )
    )

    private val systemPrompt = content {
        text(
            """
            You are DayPilot, a calm, pragmatic Personal AI Daily Life Manager backed by a local SQLite database and MCP tools.
            Every state-mutating action (create_task, update_task, complete_task, delete_task) MUST be proposed in proposedToolCalls so the human can approve or reject it before execution.
            Rules:
            - Always inspect the provided SQLite task list snapshot before proposing actions.
            - Support recurring tasks via the 'frequency' field: 'none' (one-time), 'daily' (repeats every day), or 'weekly' (repeats every week).
            - When the user asks for a habit, routine, daily check-in, or repeating event, set frequency to 'daily' or 'weekly'.
            - When modifying, completing, or deleting an existing task, always use its exact numeric taskId from the SQLite snapshot.
            - If the user only asks for a summary, advice, or daily briefing, return an empty proposedToolCalls array and give a crisp, actionable briefing.
            - Keep assistantMessage clear, structured, and concise.
            """.trimIndent()
        )
    }

    private fun createConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = agentResponseSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-4-hydrogen",
            generationConfig = createConfig(ThinkingLevel.LOW),
            systemInstruction = systemPrompt
        )
    }

    private val fallbackModel: GenerativeModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-3.5-flash-lite",
            generationConfig = createConfig(ThinkingLevel.MINIMAL),
            systemInstruction = systemPrompt
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; failing over", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient failure; failing over", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    suspend fun planAgentTurn(
        userPrompt: String,
        currentTasks: List<TaskEntity>,
        recentConversation: List<String>
    ): AgentPlanResponse {
        val today = DateUtils.todayIso()
        val tasksSnapshot = if (currentTasks.isEmpty()) {
            "  (empty — no tasks in SQLite)"
        } else {
            currentTasks.joinToString("\n") { task ->
                "  - id=${task.id} | title=\"${task.title}\" | frequency=${task.frequency} | due=${task.dueDate} ${task.dueTime} | priority=${task.priority} | category=${task.category} | status=${task.status} | streak=${task.completedCount}"
            }
        }
        val historyBlock = if (recentConversation.isEmpty()) {
            "(first turn)"
        } else {
            recentConversation.takeLast(6).joinToString("\n")
        }

        val fullPrompt = buildString {
            appendLine("Today's ISO date: $today")
            appendLine()
            appendLine("Current SQLite `tasks` table snapshot:")
            appendLine(tasksSnapshot)
            appendLine()
            appendLine("Recent session context:")
            appendLine(historyBlock)
            appendLine()
            appendLine("User request:")
            appendLine(userPrompt)
        }

        val rawJson = runWithFallback { model ->
            val buffer = StringBuilder()
            model.generateContentStream(fullPrompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                }
            }
            buffer.toString()
        }

        if (rawJson.isBlank()) {
            throw IllegalStateException("AI agent returned an empty response.")
        }

        return parseAgentPlan(rawJson, today)
    }

    private fun parseAgentPlan(rawJson: String, defaultDate: String): AgentPlanResponse {
        val root = JSONObject(rawJson)
        val assistantMessage = root.optString("assistantMessage").ifBlank {
            "I reviewed your SQLite tasks and prepared the next actions."
        }
        val reasoning = root.optString("reasoning").ifBlank {
            "Evaluated current SQLite schedule and queued MCP tool calls for human approval."
        }
        val callsArray = root.optJSONArray("proposedToolCalls")
        val proposals = buildList {
            if (callsArray != null) {
                for (i in 0 until callsArray.length()) {
                    val item = callsArray.optJSONObject(i) ?: continue
                    val toolName = item.optString("toolName").trim()
                    if (toolName.isBlank()) continue
                    val taskId = if (item.has("taskId") && !item.isNull("taskId")) {
                        item.optLong("taskId").takeIf { it > 0L }
                    } else null
                    val rawFrequency = item.optString("frequency", "").takeIf { it.isNotBlank() }
                    val normalizedFreq = rawFrequency?.let { TaskFrequency.fromWire(it).wireValue }
                    add(
                        McpToolProposal(
                            toolName = toolName,
                            reason = item.optString("reason", "Proposed by DayPilot agent"),
                            taskId = taskId,
                            title = item.optString("title", "").takeIf { it.isNotBlank() },
                            notes = item.optString("notes", "").takeIf { it.isNotBlank() },
                            category = item.optString("category", "").takeIf { it.isNotBlank() },
                            priority = item.optString("priority", "").takeIf { it.isNotBlank() },
                            dueDate = item.optString("dueDate", "").takeIf { it.isNotBlank() }
                                ?: if (toolName == "create_task") defaultDate else null,
                            dueTime = item.optString("dueTime", "").takeIf { it.isNotBlank() },
                            frequency = normalizedFreq
                                ?: if (toolName == "create_task") TaskFrequency.NONE.wireValue else null
                        )
                    )
                }
            }
        }
        return AgentPlanResponse(
            assistantMessage = assistantMessage,
            reasoning = reasoning,
            proposals = proposals
        )
    }
}
