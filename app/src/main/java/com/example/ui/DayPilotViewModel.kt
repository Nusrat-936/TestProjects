package com.example.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.ai.ApprovalDecision
import com.example.ai.DailyAgentService
import com.example.ai.McpToolEngine
import com.example.ai.McpToolProposal
import com.example.data.local.TaskEntity
import com.example.data.local.ToolAuditEntity
import com.example.data.model.TaskFrequency
import com.example.data.model.TaskPriority
import com.example.data.repository.TaskRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

private const val TAG = "DayPilotViewModel"

enum class TaskFilter(val label: String) {
    ALL("All"),
    RECURRING("Recurring"),
    DAILY("Daily"),
    WEEKLY("Weekly"),
    COMPLETED("Done")
}

sealed interface AgentUiState {
    data object Idle : AgentUiState
    data object Loading : AgentUiState
    data class Error(val message: String, val failedPrompt: String) : AgentUiState
}

data class AgentTimelineMessage(
    val id: String = UUID.randomUUID().toString(),
    val isUser: Boolean,
    val text: String,
    val reasoning: String? = null,
    val proposals: List<McpToolProposal> = emptyList(),
    val timestamp: Long = System.currentTimeMillis()
)

class DayPilotViewModel(
    private val repository: TaskRepository,
    private val agentService: DailyAgentService,
    private val toolEngine: McpToolEngine
) : ViewModel() {

    val tasks: StateFlow<List<TaskEntity>> = repository.tasks.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = emptyList()
    )

    val auditLog: StateFlow<List<ToolAuditEntity>> = repository.auditLog.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = emptyList()
    )

    private val _selectedFilter = MutableStateFlow(TaskFilter.ALL)
    val selectedFilter: StateFlow<TaskFilter> = _selectedFilter.asStateFlow()

    private val _agentState = MutableStateFlow<AgentUiState>(AgentUiState.Idle)
    val agentState: StateFlow<AgentUiState> = _agentState.asStateFlow()

    private val _messages = MutableStateFlow(
        listOf(
            AgentTimelineMessage(
                isUser = false,
                text = "Welcome to DayPilot. I inspect your local SQLite tasks and propose MCP tool calls for your approval before making any changes. Ask me to plan your day or schedule daily and weekly recurring routines."
            )
        )
    )
    val messages: StateFlow<List<AgentTimelineMessage>> = _messages.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    init {
        viewModelScope.launch {
            repository.seedInitialTasksIfEmpty()
        }
    }

    fun selectFilter(filter: TaskFilter) {
        _selectedFilter.value = filter
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(text: String) {
        _snackbarMessage.value = text
    }

    fun saveTask(
        existing: TaskEntity?,
        title: String,
        notes: String,
        category: String,
        priority: TaskPriority,
        dueDate: String,
        dueTime: String,
        frequency: TaskFrequency
    ) {
        viewModelScope.launch {
            if (existing == null) {
                val created = repository.createTask(
                    title = title,
                    notes = notes,
                    category = category,
                    priority = priority,
                    dueDate = dueDate,
                    dueTime = dueTime,
                    frequency = frequency
                )
                _snackbarMessage.value = "Added '${created.title}' (${created.frequencyEnum.label})"
            } else {
                val updated = existing.copy(
                    title = title.trim().ifBlank { existing.title },
                    notes = notes.trim(),
                    category = category,
                    priority = priority.wireValue,
                    dueDate = dueDate.trim().ifBlank { existing.dueDate },
                    dueTime = dueTime.trim().ifBlank { existing.dueTime },
                    frequency = frequency.wireValue
                )
                repository.updateTask(updated)
                _snackbarMessage.value = "Updated '${updated.title}'"
            }
        }
    }

    fun completeTask(taskId: Long) {
        viewModelScope.launch {
            val summary = repository.completeTask(taskId)
            _snackbarMessage.value = summary
        }
    }

    fun deleteTask(taskId: Long) {
        viewModelScope.launch {
            val summary = repository.deleteTask(taskId)
            _snackbarMessage.value = summary
        }
    }

    fun sendAgentPrompt(rawPrompt: String) {
        val prompt = rawPrompt.trim()
        if (prompt.isEmpty() || _agentState.value is AgentUiState.Loading) return

        _messages.update { it + AgentTimelineMessage(isUser = true, text = prompt) }
        _agentState.value = AgentUiState.Loading

        viewModelScope.launch {
            try {
                val snapshot = repository.getSnapshot()
                repository.recordAudit(
                    toolName = "list_tasks",
                    argumentsJson = "{}",
                    decision = "AUTO_READ",
                    resultSummary = "Loaded ${snapshot.size} SQLite task(s) into agent context."
                )

                val recentHistory = _messages.value
                    .dropLast(1)
                    .takeLast(6)
                    .map { msg ->
                        val role = if (msg.isUser) "User" else "Assistant"
                        "$role: ${msg.text}"
                    }

                val plan = agentService.planAgentTurn(
                    userPrompt = prompt,
                    currentTasks = snapshot,
                    recentConversation = recentHistory
                )

                _messages.update {
                    it + AgentTimelineMessage(
                        isUser = false,
                        text = plan.assistantMessage,
                        reasoning = plan.reasoning,
                        proposals = plan.proposals
                    )
                }
                _agentState.value = AgentUiState.Idle
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "AI agent request timed out after fallback", e)
                _agentState.value = AgentUiState.Error(
                    message = "The AI agent timed out. Tap Retry to try again.",
                    failedPrompt = prompt
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI agent request failed", e)
                _agentState.value = AgentUiState.Error(
                    message = e.localizedMessage ?: "AI agent request failed.",
                    failedPrompt = prompt
                )
            }
        }
    }

    fun retryFailedPrompt() {
        val err = _agentState.value as? AgentUiState.Error ?: return
        _agentState.value = AgentUiState.Idle
        sendAgentPrompt(err.failedPrompt)
    }

    fun dismissError() {
        if (_agentState.value is AgentUiState.Error) {
            _agentState.value = AgentUiState.Idle
        }
    }

    fun approveProposal(messageId: String, proposalId: String) {
        viewModelScope.launch {
            val target = findProposal(messageId, proposalId) ?: return@launch
            if (target.decision != ApprovalDecision.PENDING) return@launch

            val result = toolEngine.executeApproved(target)
            updateProposalState(
                messageId = messageId,
                proposalId = proposalId,
                decision = ApprovalDecision.APPROVED,
                result = result
            )
            _snackbarMessage.value = result
        }
    }

    fun rejectProposal(messageId: String, proposalId: String) {
        viewModelScope.launch {
            val target = findProposal(messageId, proposalId) ?: return@launch
            if (target.decision != ApprovalDecision.PENDING) return@launch

            val result = toolEngine.recordRejection(target)
            updateProposalState(
                messageId = messageId,
                proposalId = proposalId,
                decision = ApprovalDecision.REJECTED,
                result = result
            )
            _snackbarMessage.value = "Rejected ${target.toolName}"
        }
    }

    fun approveAllProposals(messageId: String) {
        viewModelScope.launch {
            val message = _messages.value.firstOrNull { it.id == messageId } ?: return@launch
            val pending = message.proposals.filter { it.decision == ApprovalDecision.PENDING }
            if (pending.isEmpty()) return@launch

            var executedCount = 0
            for (proposal in pending) {
                val result = toolEngine.executeApproved(proposal)
                updateProposalState(
                    messageId = messageId,
                    proposalId = proposal.id,
                    decision = ApprovalDecision.APPROVED,
                    result = result
                )
                executedCount++
            }
            _snackbarMessage.value = "Approved and executed $executedCount MCP tool action(s)."
        }
    }

    fun clearAuditLog() {
        viewModelScope.launch {
            repository.clearAuditLog()
            _snackbarMessage.value = "Cleared MCP audit log"
        }
    }

    private fun findProposal(messageId: String, proposalId: String): McpToolProposal? {
        return _messages.value
            .firstOrNull { it.id == messageId }
            ?.proposals
            ?.firstOrNull { it.id == proposalId }
    }

    private fun updateProposalState(
        messageId: String,
        proposalId: String,
        decision: ApprovalDecision,
        result: String
    ) {
        _messages.update { list ->
            list.map { msg ->
                if (msg.id != messageId) {
                    msg
                } else {
                    msg.copy(
                        proposals = msg.proposals.map { proposal ->
                            if (proposal.id != proposalId) proposal
                            else proposal.copy(decision = decision, executionResult = result)
                        }
                    )
                }
            }
        }
    }

    class Factory(private val repository: TaskRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DayPilotViewModel(
                repository = repository,
                agentService = DailyAgentService(),
                toolEngine = McpToolEngine(repository)
            ) as T
        }
    }
}
