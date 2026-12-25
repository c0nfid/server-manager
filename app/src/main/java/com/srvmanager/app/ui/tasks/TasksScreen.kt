package com.srvmanager.app.ui.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PendingActions
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.srvmanager.app.tasks.BgTask
import com.srvmanager.app.tasks.TaskManager
import com.srvmanager.app.tasks.TaskStatus
import com.srvmanager.app.ui.common.AppScaffold
import com.srvmanager.app.ui.common.ConfirmDialog
import com.srvmanager.app.ui.common.OutputBlock
import com.srvmanager.app.ui.common.copyToClipboard
import com.srvmanager.app.ui.common.formatDateTime
import com.srvmanager.app.ui.theme.StatusColors

@Composable
fun TasksScreen(
    onBack: () -> Unit,
    onOpenRoute: (String) -> Unit,
) {
    val tasks by TaskManager.tasks.collectAsStateWithLifecycle()
    val running = remember(tasks) { tasks.filter { it.isRunning } }
    val finished = remember(tasks) { tasks.filterNot { it.isRunning } }
    var cancelTarget by remember { mutableStateOf<BgTask?>(null) }

    AppScaffold(
        title = "Фоновые задачи",
        subtitle = "Активных: ${running.size} · Всего: ${tasks.size}",
        onBack = onBack,
        actions = {
            if (finished.isNotEmpty()) {
                IconButton(onClick = { TaskManager.clearFinished() }) {
                    Icon(Icons.Filled.ClearAll, contentDescription = "Очистить завершённые")
                }
            }
        },
    ) { padding ->
        if (tasks.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding).padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Filled.PendingActions,
                        contentDescription = null,
                        modifier = Modifier.size(56.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text("Фоновых задач пока нет", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Установки CrowdSec, Docker, обновлений, PortBind, Kopia и остальные операции выполняются в фоне и отображаются здесь в реальном времени.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            LazyColumn(
                Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (running.isNotEmpty()) {
                    item {
                        Text(
                            "Выполняются (${running.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    items(running, key = { it.id }) { task ->
                        TaskHistoryCard(
                            task = task,
                            defaultExpanded = true,
                            onOpenRoute = task.route?.let { r -> { onOpenRoute(r) } },
                            onCancel = if (task.cancellable) { { cancelTarget = task } } else null,
                        )
                    }
                }
                if (finished.isNotEmpty()) {
                    item {
                        Text(
                            "Завершённые (${finished.size})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(finished, key = { it.id }) { task ->
                        TaskHistoryCard(
                            task = task,
                            defaultExpanded = false,
                            onOpenRoute = task.route?.let { r -> { onOpenRoute(r) } },
                            onCancel = null,
                        )
                    }
                }
            }
        }
    }

    cancelTarget?.let { task ->
        ConfirmDialog(
            title = "Прервать задачу?",
            text = "SSH-соединение команды «${task.title}» (${task.serverName}) будет прервано.",
            confirmText = "Прервать",
            destructive = true,
            onConfirm = { TaskManager.cancel(task.id) },
            onDismiss = { cancelTarget = null },
        )
    }
}

@Composable
private fun TaskHistoryCard(
    task: BgTask,
    defaultExpanded: Boolean,
    onOpenRoute: (() -> Unit)?,
    onCancel: (() -> Unit)?,
) {
    val context = LocalContext.current
    val elapsed = rememberTaskElapsedMs(task.startedAt, task.finishedAt)
    var expanded by rememberSaveable(task.id) { mutableStateOf(defaultExpanded) }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (task.status) {
                    TaskStatus.RUNNING -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    TaskStatus.SUCCEEDED -> Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = StatusColors.ok, modifier = Modifier.size(18.dp))
                    TaskStatus.FAILED -> Icon(Icons.Filled.Error, contentDescription = null, tint = StatusColors.bad, modifier = Modifier.size(18.dp))
                    TaskStatus.CANCELLED -> Icon(Icons.Filled.Cancel, contentDescription = null, tint = StatusColors.warn, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        task.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "${task.serverName} · ${scopeLabel(task.scope)} · ${formatDateTime(task.startedAt)} · ${formatTaskDuration(elapsed)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (task.isRunning) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth())
                if (task.currentLine.isNotBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        task.currentLine,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else if (!task.error.isNullOrBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    task.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (task.status == TaskStatus.CANCELLED) StatusColors.warn else StatusColors.bad,
                )
            }

            if (expanded && task.steps.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                task.steps.forEach { s ->
                    Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 3.dp)) {
                        when (s.ok) {
                            null -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                            true -> Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = StatusColors.ok, modifier = Modifier.size(14.dp))
                            false -> Icon(Icons.Filled.Error, contentDescription = null, tint = StatusColors.bad, modifier = Modifier.size(14.dp))
                        }
                        Spacer(Modifier.width(6.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.text, style = MaterialTheme.typography.bodySmall)
                            if (s.output.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                OutputBlock(s.output, maxLines = 10)
                            }
                        }
                    }
                }
            }

            if (expanded && task.log.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                LiveLogBox(text = task.log, autoScroll = task.isRunning)
            }

            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (task.log.isNotBlank() || task.steps.isNotEmpty()) {
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(if (expanded) "Свернуть" else "Лог")
                    }
                }
                if (task.log.isNotBlank()) {
                    IconButton(onClick = { copyToClipboard(context, task.title, task.log) }) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = "Копировать лог", modifier = Modifier.size(18.dp))
                    }
                }
                if (onOpenRoute != null) {
                    TextButton(onClick = onOpenRoute) {
                        Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Открыть")
                    }
                }
                if (onCancel != null) {
                    TextButton(onClick = onCancel) {
                        Text("Прервать", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

private fun scopeLabel(scope: String): String = when (scope) {
    "crowdsec" -> "CrowdSec"
    "crowdsec-overview" -> "Сводка CrowdSec"
    "security" -> "Безопасность"
    "portbind" -> "PortBind"
    "portbind6" -> "PortBind6"
    "docker" -> "Docker"
    "kopia" -> "Kopia"
    "ufw" -> "UFW"
    "procs" -> "Процессы"
    else -> scope
}
