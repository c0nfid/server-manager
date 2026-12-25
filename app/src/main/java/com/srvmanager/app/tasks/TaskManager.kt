package com.srvmanager.app.tasks

import android.os.SystemClock
import com.srvmanager.app.Graph
import com.srvmanager.app.ssh.ExecResult
import com.srvmanager.app.ssh.friendlyMessage
import com.srvmanager.app.ui.common.Step
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Элемент контекста корутины для потоковой передачи stdout/stderr из SshConnection.exec
 * напрямую в активную фоновую задачу [TaskManager] без изменения сигнатур клиентов.
 */
class TaskOutputSink(val append: (String) -> Unit) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<TaskOutputSink>
}

enum class TaskStatus { RUNNING, SUCCEEDED, FAILED, CANCELLED }

data class BgTask(
    val id: String,
    val serverId: String?,
    val serverName: String,
    val scope: String,
    val route: String?,
    val title: String,
    val status: TaskStatus = TaskStatus.RUNNING,
    val startedAt: Long = System.currentTimeMillis(),
    val finishedAt: Long? = null,
    val currentLine: String = "",
    val log: String = "",
    val steps: List<Step> = emptyList(),
    val exitCode: Int? = null,
    val error: String? = null,
    val cancellable: Boolean = true,
    val dismissedInScope: Boolean = false,
) {
    val isRunning: Boolean get() = status == TaskStatus.RUNNING
    val ok: Boolean?
        get() = when (status) {
            TaskStatus.RUNNING -> null
            TaskStatus.SUCCEEDED -> true
            TaskStatus.FAILED, TaskStatus.CANCELLED -> false
        }

    fun matchesScope(serverId: String?, scope: String): Boolean =
        this.serverId == serverId && this.scope == scope
}

/** Ручка для публикации шагов и строк прогресса из тела фоновой задачи. */
class TaskHandle internal constructor(val id: String) {
    fun log(line: String) = TaskManager.appendLog(id, line)
    fun setSteps(steps: List<Step>) = TaskManager.setSteps(id, steps)
    fun addStep(text: String, ok: Boolean? = null, output: String = "") = TaskManager.addStep(id, text, ok, output)
    fun finishLastStep(ok: Boolean, output: String = "") = TaskManager.finishLastStep(id, ok, output)
    fun updateStep(index: Int, step: Step) = TaskManager.updateStep(id, index, step)
}

/**
 * Единый реестр фоновых операций приложения.
 * - Задачи выполняются в [Graph.appScope] и не теряются при выходе с экрана.
 * - Повторный заход на экран сразу видит идущую задачу и живой вывод.
 * - Защищает каждый (serverId, scope) от повторного запуска поверх идущей задачи.
 * - Управляет [TaskForegroundService] пока активна хотя бы одна задача.
 */
object TaskManager {
    private const val MAX_LOG_CHARS = 48_000
    private const val MAX_FINISHED_TASKS = 40
    private const val NOTIF_THROTTLE_MS = 1_500L

    private val _tasks = MutableStateFlow<List<BgTask>>(emptyList())
    val tasks: StateFlow<List<BgTask>> = _tasks.asStateFlow()

    private val jobs = ConcurrentHashMap<String, Job>()
    private val scopeLock = Any()
    @Volatile
    private var lastNotifSyncMs = 0L

    fun activeTasks(): List<BgTask> = _tasks.value.filter { it.isRunning }

    fun activeFor(serverId: String?, scope: String): BgTask? =
        _tasks.value.firstOrNull { it.isRunning && it.matchesScope(serverId, scope) }

    fun latestFor(serverId: String?, scope: String): BgTask? =
        _tasks.value.firstOrNull { it.isRunning && it.matchesScope(serverId, scope) }
            ?: _tasks.value.firstOrNull { !it.dismissedInScope && it.matchesScope(serverId, scope) }

    /**
     * Запускает SSH-операцию, возвращающую [ExecResult], в фоне с потоковым логом.
     * Возвращает ID задачи или null, если в данном (serverId, scope) уже идёт задача.
     */
    fun launchExec(
        serverId: String?,
        scope: String,
        title: String,
        route: String? = null,
        cancellable: Boolean = true,
        onComplete: ((ExecResult?, Throwable?) -> Unit)? = null,
        block: suspend TaskHandle.() -> ExecResult,
    ): String? {
        val taskId = registerIfFree(serverId, scope, title, route, cancellable) ?: return null
        val handle = TaskHandle(taskId)
        val sink = TaskOutputSink { line -> appendLog(taskId, line) }
        val job = Graph.appScope.launch(sink) {
            var execResult: ExecResult? = null
            var failure: Throwable? = null
            try {
                val r = handle.block()
                execResult = r
                val fallback = r.combined.trim()
                finishTask(
                    id = taskId,
                    status = if (r.ok) TaskStatus.SUCCEEDED else TaskStatus.FAILED,
                    exitCode = r.exitCode,
                    error = if (r.ok) null else "Код возврата ${r.exitCode}",
                    fallbackOutput = fallback,
                )
            } catch (e: CancellationException) {
                failure = e
                finishTask(
                    id = taskId,
                    status = TaskStatus.CANCELLED,
                    error = "Прервано пользователем",
                )
                throw e
            } catch (e: Exception) {
                failure = e
                val msg = e.friendlyMessage()
                appendLog(taskId, "Ошибка: $msg")
                finishTask(
                    id = taskId,
                    status = TaskStatus.FAILED,
                    error = msg,
                )
            } finally {
                jobs.remove(taskId)
                syncForegroundService(force = true)
                runCatching { onComplete?.invoke(execResult, failure) }
            }
        }
        jobs[taskId] = job
        return taskId
    }

    /**
     * Запускает многошаговую задачу (например, перенос SSH-порта или массовый бан по серверам).
     * Блок возвращает true при успехе, false при ошибке.
     */
    fun launchSteps(
        serverId: String?,
        scope: String,
        title: String,
        route: String? = null,
        cancellable: Boolean = true,
        initialSteps: List<Step> = emptyList(),
        onComplete: ((Boolean) -> Unit)? = null,
        block: suspend TaskHandle.() -> Boolean,
    ): String? {
        val taskId = registerIfFree(serverId, scope, title, route, cancellable, initialSteps) ?: return null
        val handle = TaskHandle(taskId)
        val sink = TaskOutputSink { line -> appendLog(taskId, line) }
        val job = Graph.appScope.launch(sink) {
            var ok = false
            try {
                ok = handle.block()
                finishTask(
                    id = taskId,
                    status = if (ok) TaskStatus.SUCCEEDED else TaskStatus.FAILED,
                    error = if (ok) null else "Операция завершилась с ошибкой",
                )
            } catch (e: CancellationException) {
                finishTask(
                    id = taskId,
                    status = TaskStatus.CANCELLED,
                    error = "Прервано пользователем",
                )
                throw e
            } catch (e: Exception) {
                val msg = e.friendlyMessage()
                appendLog(taskId, "Ошибка: $msg")
                finishTask(
                    id = taskId,
                    status = TaskStatus.FAILED,
                    error = msg,
                )
            } finally {
                jobs.remove(taskId)
                syncForegroundService(force = true)
                runCatching { onComplete?.invoke(ok) }
            }
        }
        jobs[taskId] = job
        return taskId
    }

    private fun registerIfFree(
        serverId: String?,
        scope: String,
        title: String,
        route: String?,
        cancellable: Boolean,
        initialSteps: List<Step> = emptyList(),
    ): String? {
        val task = synchronized(scopeLock) {
            if (_tasks.value.any { it.isRunning && it.matchesScope(serverId, scope) }) {
                return null
            }
            val serverName = serverId?.let { Graph.repo.server(it)?.displayName } ?: "Все серверы"
            val created = BgTask(
                id = UUID.randomUUID().toString(),
                serverId = serverId,
                serverName = serverName,
                scope = scope,
                route = route,
                title = title,
                steps = initialSteps,
                cancellable = cancellable,
            )
            _tasks.update { list -> trimTasks(listOf(created) + list) }
            created
        }
        syncForegroundService(force = true)
        return task.id
    }

    fun cancel(taskId: String) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        if (!task.isRunning || !task.cancellable) return
        jobs[taskId]?.cancel()
    }

    fun dismissInScope(serverId: String?, scope: String) {
        _tasks.update { list ->
            list.map { t ->
                if (!t.isRunning && t.matchesScope(serverId, scope)) t.copy(dismissedInScope = true) else t
            }
        }
    }

    fun dismissTask(taskId: String) {
        _tasks.update { list ->
            list.map { t -> if (t.id == taskId && !t.isRunning) t.copy(dismissedInScope = true) else t }
        }
    }

    fun clearFinished() {
        _tasks.update { list -> list.filter { it.isRunning } }
    }

    internal fun appendLog(taskId: String, rawLine: String) {
        val cleaned = rawLine.replace(ANSI_REGEX, "").trimEnd('\r', '\n')
        if (cleaned.isEmpty()) return
        val visible = cleaned.trim()
        _tasks.update { list ->
            list.map { t ->
                if (t.id != taskId) t else {
                    val combined = if (t.log.isEmpty()) cleaned else t.log + "\n" + cleaned
                    val trimmed = trimLog(combined)
                    t.copy(
                        log = trimmed,
                        currentLine = if (visible.isNotEmpty()) visible.take(200) else t.currentLine,
                    )
                }
            }
        }
        syncForegroundService(force = false)
    }

    internal fun setSteps(taskId: String, steps: List<Step>) {
        val lastActive = steps.lastOrNull { it.ok == null }?.text ?: steps.lastOrNull()?.text
        _tasks.update { list ->
            list.map { t ->
                if (t.id != taskId) t else t.copy(
                    steps = steps,
                    currentLine = lastActive ?: t.currentLine,
                )
            }
        }
        syncForegroundService(force = false)
    }

    internal fun addStep(taskId: String, text: String, ok: Boolean?, output: String) {
        _tasks.update { list ->
            list.map { t ->
                if (t.id != taskId) t else t.copy(
                    steps = t.steps + Step(text, ok, output.trim()),
                    currentLine = text,
                )
            }
        }
        syncForegroundService(force = false)
    }

    internal fun finishLastStep(taskId: String, ok: Boolean, output: String) {
        _tasks.update { list ->
            list.map { t ->
                if (t.id != taskId) t else {
                    val last = t.steps.lastOrNull() ?: return@map t
                    t.copy(steps = t.steps.dropLast(1) + last.copy(ok = ok, output = output.trim()))
                }
            }
        }
        syncForegroundService(force = false)
    }

    internal fun updateStep(taskId: String, index: Int, step: Step) {
        _tasks.update { list ->
            list.map { t ->
                if (t.id != taskId) t else {
                    val next = t.steps.toMutableList()
                    if (index in next.indices) next[index] = step
                    t.copy(steps = next, currentLine = step.text)
                }
            }
        }
        syncForegroundService(force = false)
    }

    private fun finishTask(
        id: String,
        status: TaskStatus,
        exitCode: Int? = null,
        error: String? = null,
        fallbackOutput: String = "",
    ) {
        val now = System.currentTimeMillis()
        _tasks.update { list ->
            val updated = list.map { t ->
                if (t.id != id) t else {
                    val finalLog = if (t.log.isBlank() && fallbackOutput.isNotBlank()) {
                        trimLog(fallbackOutput.replace(ANSI_REGEX, ""))
                    } else {
                        t.log
                    }
                    t.copy(
                        status = status,
                        finishedAt = now,
                        exitCode = exitCode ?: t.exitCode,
                        error = error,
                        log = finalLog,
                    )
                }
            }
            trimTasks(updated)
        }
    }

    private fun trimLog(text: String): String {
        if (text.length <= MAX_LOG_CHARS) return text
        val tail = text.takeLast(MAX_LOG_CHARS)
        val nl = tail.indexOf('\n')
        val cut = if (nl in 0..500) tail.substring(nl + 1) else tail
        return "… (начало лога усечено)\n$cut"
    }

    private fun trimTasks(list: List<BgTask>): List<BgTask> {
        val running = list.filter { it.isRunning }
        val finished = list.filterNot { it.isRunning }.take(MAX_FINISHED_TASKS)
        return running + finished
    }

    private fun syncForegroundService(force: Boolean) {
        val active = activeTasks()
        val now = SystemClock.elapsedRealtime()
        if (!force && active.isNotEmpty() && now - lastNotifSyncMs < NOTIF_THROTTLE_MS) return
        lastNotifSyncMs = now
        runCatching { TaskForegroundService.sync(Graph.app, active.isNotEmpty()) }
    }

    private val ANSI_REGEX = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
}
