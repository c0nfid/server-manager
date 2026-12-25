package com.srvmanager.app.ui.ufw

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.srvmanager.app.ssh.ExecResult
import com.srvmanager.app.tasks.BgTask
import com.srvmanager.app.tasks.TaskManager
import com.srvmanager.app.ufw.UfwClient
import com.srvmanager.app.ufw.UfwRule
import com.srvmanager.app.ufw.UfwRuleInput
import com.srvmanager.app.ufw.UfwStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class UfwViewModel(private val serverId: String) : ViewModel() {
    data class UiState(
        val loading: Boolean = true,
        val busy: String? = null,
        val task: BgTask? = null,
        val status: UfwStatus? = null,
        val error: Throwable? = null,
    )

    private val client = UfwClient(serverId)
    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()
    private var seenRunningTaskId: String? = null

    init {
        viewModelScope.launch {
            TaskManager.tasks.collect {
                val current = TaskManager.latestFor(serverId, SCOPE)
                val active = current?.takeIf { it.isRunning }
                if (active != null) seenRunningTaskId = active.id
                _state.update { it.copy(task = current, busy = active?.title) }
                if (current != null && !current.isRunning && current.id == seenRunningTaskId) {
                    seenRunningTaskId = null
                    refresh()
                }
            }
        }
        refresh()
    }

    fun refresh() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val status = client.status()
                _state.update { it.copy(loading = false, status = status) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e) }
            }
        }
    }

    fun dismissTask() = TaskManager.dismissInScope(serverId, SCOPE)

    fun cancelTask() {
        _state.value.task?.let { TaskManager.cancel(it.id) }
    }

    private fun operation(title: String, block: suspend () -> ExecResult) {
        TaskManager.launchExec(
            serverId = serverId,
            scope = SCOPE,
            title = title,
            route = "server/$serverId/ufw",
            cancellable = true,
        ) { block() }
    }

    fun install() = operation("Установка UFW") { client.install() }
    fun enable() = operation("Включение UFW (SSH разрешается автоматически)") { client.enable() }
    fun disable() = operation("Выключение UFW") { client.disable() }
    fun add(input: UfwRuleInput) = operation("Добавление правила") { client.add(input) }
    fun delete(rule: UfwRule) = operation("Удаление правила: ${rule.spec}") { client.delete(rule) }
    fun setDefault(direction: String, policy: String) =
        operation("Политика по умолчанию: $policy ($direction)") { client.setDefault(direction, policy) }
    fun setLogging(level: String) = operation("Логирование: $level") { client.setLogging(level) }
    fun reset() = operation("Сброс UFW") { client.reset() }
    fun routePortBind() = operation("Разрешение пересылки для PortBind") { client.routePortBind() }

    companion object {
        const val SCOPE = "ufw"
    }
}
