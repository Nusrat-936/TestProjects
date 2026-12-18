package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ai.configureAppCheck
import com.example.data.local.DayPilotDatabase
import com.example.data.local.TaskEntity
import com.example.data.repository.TaskRepository
import com.example.ui.DayPilotViewModel
import com.example.ui.components.TaskEditorSheet
import com.example.ui.screens.AgentScreen
import com.example.ui.screens.PythonKitScreen
import com.example.ui.screens.TodayScreen
import com.example.ui.theme.DayPilotTheme

enum class AppDestination(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    TODAY(
        labelRes = R.string.nav_today,
        selectedIcon = Icons.Rounded.CheckCircle,
        unselectedIcon = Icons.Outlined.CheckCircle,
        testTag = "nav_tab_today"
    ),
    AGENT(
        labelRes = R.string.nav_agent,
        selectedIcon = Icons.Rounded.AutoAwesome,
        unselectedIcon = Icons.Outlined.AutoAwesome,
        testTag = "nav_tab_agent"
    ),
    PYTHON_KIT(
        labelRes = R.string.nav_template,
        selectedIcon = Icons.Rounded.Terminal,
        unselectedIcon = Icons.Outlined.Terminal,
        testTag = "nav_tab_python_kit"
    )
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before any UI, ViewModels, or Firebase operations.
        configureAppCheck(this, intent)

        enableEdgeToEdge()

        val database = DayPilotDatabase.getInstance(applicationContext)
        val repository = TaskRepository(database.dayPilotDao())
        val viewModelFactory = DayPilotViewModel.Factory(repository)

        setContent {
            DayPilotTheme {
                val viewModel: DayPilotViewModel = viewModel(factory = viewModelFactory)
                DayPilotApp(viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun DayPilotApp(viewModel: DayPilotViewModel) {
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val auditLog by viewModel.auditLog.collectAsStateWithLifecycle()
    val selectedFilter by viewModel.selectedFilter.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val agentState by viewModel.agentState.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()

    var currentDestination by rememberSaveable { mutableStateOf(AppDestination.TODAY) }
    var showTaskSheet by remember { mutableStateOf(false) }
    var editingTask by remember { mutableStateOf<TaskEntity?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(snackbarMessage) {
        val msg = snackbarMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    BackHandler(enabled = currentDestination != AppDestination.TODAY) {
        currentDestination = AppDestination.TODAY
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useNavigationRail = maxWidth >= 600.dp

            Scaffold(
                contentWindowInsets = WindowInsets.safeDrawing,
                snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
                floatingActionButton = {
                    if (currentDestination == AppDestination.TODAY) {
                        ExtendedFloatingActionButton(
                            onClick = {
                                editingTask = null
                                showTaskSheet = true
                            },
                            icon = {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = stringResource(R.string.add_task_cd)
                                )
                            },
                            text = { Text("New Task") },
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.testTag("fab_add_task")
                        )
                    }
                },
                bottomBar = {
                    if (!useNavigationRail) {
                        NavigationBar(
                            windowInsets = WindowInsets.navigationBars,
                            containerColor = MaterialTheme.colorScheme.surface
                        ) {
                            AppDestination.entries.forEach { destination ->
                                val selected = currentDestination == destination
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { currentDestination = destination },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) destination.selectedIcon else destination.unselectedIcon,
                                            contentDescription = stringResource(destination.labelRes)
                                        )
                                    },
                                    label = { Text(stringResource(destination.labelRes)) },
                                    modifier = Modifier.testTag(destination.testTag)
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(modifier = Modifier.fillMaxSize()) {
                    if (useNavigationRail) {
                        NavigationRail(
                            containerColor = MaterialTheme.colorScheme.surface,
                            modifier = Modifier
                                .fillMaxHeight()
                                .padding(top = innerPadding.calculateTopPadding())
                        ) {
                            AppDestination.entries.forEach { destination ->
                                val selected = currentDestination == destination
                                NavigationRailItem(
                                    selected = selected,
                                    onClick = { currentDestination = destination },
                                    icon = {
                                        Icon(
                                            imageVector = if (selected) destination.selectedIcon else destination.unselectedIcon,
                                            contentDescription = stringResource(destination.labelRes)
                                        )
                                    },
                                    label = { Text(stringResource(destination.labelRes)) },
                                    modifier = Modifier.testTag(destination.testTag)
                                )
                            }
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 840.dp)
                        ) {
                            val screenPadding = if (useNavigationRail) {
                                PaddingValues(
                                    top = innerPadding.calculateTopPadding(),
                                    bottom = innerPadding.calculateBottomPadding()
                                )
                            } else {
                                innerPadding
                            }

                            when (currentDestination) {
                                AppDestination.TODAY -> TodayScreen(
                                    tasks = tasks,
                                    selectedFilter = selectedFilter,
                                    onSelectFilter = viewModel::selectFilter,
                                    onCompleteTask = viewModel::completeTask,
                                    onEditTask = { task ->
                                        editingTask = task
                                        showTaskSheet = true
                                    },
                                    onDeleteTask = viewModel::deleteTask,
                                    onOpenAgentBriefing = {
                                        currentDestination = AppDestination.AGENT
                                    },
                                    contentPadding = screenPadding
                                )

                                AppDestination.AGENT -> AgentScreen(
                                    messages = messages,
                                    agentState = agentState,
                                    auditLog = auditLog,
                                    onSendPrompt = viewModel::sendAgentPrompt,
                                    onRetry = viewModel::retryFailedPrompt,
                                    onDismissError = viewModel::dismissError,
                                    onApproveProposal = viewModel::approveProposal,
                                    onRejectProposal = viewModel::rejectProposal,
                                    onApproveAll = viewModel::approveAllProposals,
                                    onClearAuditLog = viewModel::clearAuditLog,
                                    contentPadding = screenPadding
                                )

                                AppDestination.PYTHON_KIT -> PythonKitScreen(
                                    onNotify = viewModel::showMessage,
                                    contentPadding = screenPadding
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showTaskSheet) {
        TaskEditorSheet(
            existingTask = editingTask,
            onDismiss = { showTaskSheet = false },
            onSave = { title, notes, category, priority, dueDate, dueTime, frequency ->
                viewModel.saveTask(
                    existing = editingTask,
                    title = title,
                    notes = notes,
                    category = category,
                    priority = priority,
                    dueDate = dueDate,
                    dueTime = dueTime,
                    frequency = frequency
                )
                showTaskSheet = false
                editingTask = null
            }
        )
    }
}
