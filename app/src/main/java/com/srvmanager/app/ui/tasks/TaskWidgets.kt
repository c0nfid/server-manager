package com.srvmanager.app.ui.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.PendingActions
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import com.srvmanager.app.ui.common.ConfirmDialog
import com.srvmanager.app.ui.common.OutputBlock
import com.srvmanager.app.ui.common.copyToClipboard
import com.srvmanager.app.ui.theme.StatusColors
import kotlinx.coroutines.delay
import java.util.Locale

fun formatTaskDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600
    val m = (totalSec % 3600) / 60
    val s = totalSec % 60
    return if (h > 0) {
        String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.ROOT, "%02d:%02d", m, s)
    }
}

@Composable
fun rememberTaskElapsedMs(startedAt: Long, finishedAt: Long?): Long {
    var now by remember(startedAt, finishedAt) {
        mutableLongStateOf(finishedAt ?: System.currentTimeMillis())
    }
    LaunchedEffect(startedAt, finishedAt) {
        if (finishedAt != null) {
            now = finishedAt
            return@LaunchedEffect
        }
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    return (now - startedAt).coerceAtLeast(0L)
}

/** Иконка «Фоновые задачи» для TopAppBar с живым счётчиком активных процессов. */
@Composable
fun TasksTopBarButton(onClick: () -> Unit) {
    val tasks by TaskManager.tasks.collectAsStateWithLifecycle()
    val runningCount = tasks.count { it.isRunning }
    IconButton(onClick = onClick) {
        BadgedBox(
            badge = {
                if (runningCount > 0) {
                    Badge { Text(runningCount.toString()) }
                }
            },
        ) {
            Icon(Icons.Filled.PendingActions, contentDescription = "Фоновые задачи")
        }
    }
}

/** Компактный баннер активных фоновых задач (для списка серверов и страницы сервера). */
@Composable
fun ActiveTasksBanner(
    serverId: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tasks by TaskManager.tasks.collectAsStateWithLifecycle()
    val running = remember(tasks, serverId) {
        tasks.filter { it.isRunning && (serverId == null || it.serverId == serverId || it.serverId == null) }
    }
    val first = running.firstOrNull() ?: return
    val elapsed = rememberTaskElapsedMs(first.startedAt, first.finishedAt)

    Card(
        modifier = modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(
                Modifier.size(18.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (running.size == 1) {
                        "${first.serverName}: ${first.title}"
                    } else {
                        "Фоновых задач: ${running.size} (${first.title})"
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    (first.currentLine.ifBlank { "Выполняется на сервере…" }) + " · ${formatTaskDuration(elapsed)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                "Лог",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/**
 * Карточка активной или последней фоновой задачи для конкретного экрана модуля.
 * Показывает живой прогресс, таймер, текущий этап и потоковый лог с автопрокруткой.
 */
@Composable
fun ScopeTaskCard(
    task: BgTask?,
    onDismiss: () -> Unit,
    onCancel: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (task == null) return
    val context = LocalContext.current
    val elapsed = rememberTaskElapsedMs(task.startedAt, task.finishedAt)
    var showLog by rememberSaveable(task.id) { mutableStateOf(true) }
    var confirmCancel by remember { mutableStateOf(false) }

    Card(modifier = modifier.fillMaxWidth()) {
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
                    val statusLabel = when (task.status) {
                        TaskStatus.RUNNING -> "Выполняется · ${formatTaskDuration(elapsed)}"
                        TaskStatus.SUCCEEDED -> "Выполнено за ${formatTaskDuration(elapsed)}"
                        TaskStatus.FAILED -> (task.error ?: "Ошибка") + " · ${formatTaskDuration(elapsed)}"
                        TaskStatus.CANCELLED -> "Прервано · ${formatTaskDuration(elapsed)}"
                    }
                    Text(
                        statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = when (task.status) {
                            TaskStatus.RUNNING -> MaterialTheme.colorScheme.primary
                            TaskStatus.SUCCEEDED -> StatusColors.ok
                            TaskStatus.FAILED -> StatusColors.bad
                            TaskStatus.CANCELLED -> StatusColors.warn
                        },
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
            }

            if (task.steps.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                task.steps.forEach { s ->
                    Row(verticalAlignment = Alignment.Top, modifier = Modifier.padding(vertical = 3.dp)) {
                        when (s.ok) {
                            null -> CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp)
                            true -> Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = StatusColors.ok, modifier = Modifier.size(15.dp))
                            false -> Icon(Icons.Filled.Error, contentDescription = null, tint = StatusColors.bad, modifier = Modifier.size(15.dp))
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.text, style = MaterialTheme.typography.bodySmall)
                            if (s.output.isNotBlank()) {
                                Spacer(Modifier.height(3.dp))
                                OutputBlock(s.output, maxLines = 10)
                            }
                        }
                    }
                }
            }

            if (task.log.isNotBlank() && showLog) {
                Spacer(Modifier.height(8.dp))
                LiveLogBox(text = task.log, autoScroll = task.isRunning)
            }

            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (task.log.isNotBlank()) {
                    TextButton(onClick = { showLog = !showLog }) {
                        Text(if (showLog) "Свернуть лог" else "Показать лог")
                    }
                    IconButton(onClick = { copyToClipboard(context, task.title, task.log) }) {
                        Icon(Icons.Filled.ContentCopy, contentDescription = "Копировать лог", modifier = Modifier.size(18.dp))
                    }
                }
                if (task.isRunning && task.cancellable && onCancel != null) {
                    TextButton(onClick = { confirmCancel = true }) {
                        Text("Прервать", color = MaterialTheme.colorScheme.error)
                    }
                }
                if (!task.isRunning) {
                    TextButton(onClick = onDismiss) { Text("Скрыть") }
                }
            }
        }
    }

    if (confirmCancel) {
        ConfirmDialog(
            title = "Прервать задачу?",
            text = "SSH-канал для «${task.title}» будет закрыт. Если на сервере уже запущена установка пакетов (apt/dpkg), она может завершиться самостоятельно.",
            confirmText = "Прервать",
            destructive = true,
            onConfirm = { onCancel?.invoke() },
            onDismiss = { confirmCancel = false },
        )
    }
}

/** Моноширинный блок потокового вывода с вертикальной и горизонтальной прокруткой. */
@Composable
fun LiveLogBox(
    text: String,
    autoScroll: Boolean,
    modifier: Modifier = Modifier,
) {
    val vScroll = rememberScrollState()
    LaunchedEffect(text.length, autoScroll) {
        if (autoScroll) vScroll.scrollTo(vScroll.maxValue)
    }
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(max = 220.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
            .verticalScroll(vScroll)
            .horizontalScroll(rememberScrollState())
            .padding(10.dp),
    ) {
        SelectionContainer {
            Text(
                text.ifBlank { "(ожидание вывода…)" },
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                lineHeight = 15.sp,
            )
        }
    }
}
