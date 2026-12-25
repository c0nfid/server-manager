package com.srvmanager.app.ui.portbind

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.srvmanager.app.portbind.Ipv6Status
import com.srvmanager.app.portbind.Port6Rule
import com.srvmanager.app.portbind.PortBind6Client
import com.srvmanager.app.ssh.ExecResult
import com.srvmanager.app.ssh.friendlyMessage
import com.srvmanager.app.tasks.BgTask
import com.srvmanager.app.tasks.TaskManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class PortBind6ViewModel(private val serverId: String) : ViewModel() {
    data class UiState(
        val loading: Boolean = false,
        val busy: Boolean = false,
        val task: BgTask? = null,
        val status: Ipv6Status? = null,
        val rules: List<Port6Rule> = emptyList(),
        val output: String = "",
    )

    private val client = PortBind6Client(serverId)
    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()
    private var seenRunningTaskId: String? = null

    init {
        viewModelScope.launch {
            TaskManager.tasks.collect {
                val current = TaskManager.latestFor(serverId, SCOPE)
                val active = current?.takeIf { it.isRunning }
                if (active != null) seenRunningTaskId = active.id
                _state.update { it.copy(task = current, busy = active != null || it.loading) }
                if (current != null && !current.isRunning && current.id == seenRunningTaskId) {
                    seenRunningTaskId = null
                    check()
                }
            }
        }
        check()
    }

    /** Проверка IPv6; список записей читается, только если модуль уже установлен. */
    fun check() {
        _state.update { it.copy(loading = true, busy = true) }
        viewModelScope.launch {
            try {
                val status = client.check()
                _state.update { it.copy(status = status) }
                val rules = if (status.moduleVersion.isNotEmpty()) client.list() else emptyList()
                _state.update { it.copy(rules = rules, output = "") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(output = e.friendlyMessage()) }
            }
            _state.update { s -> s.copy(loading = false, busy = s.task?.isRunning == true) }
        }
    }

    fun dismissTask() = TaskManager.dismissInScope(serverId, SCOPE)

    fun cancelTask() {
        _state.value.task?.let { TaskManager.cancel(it.id) }
    }

    private fun runBg(title: String, block: suspend () -> ExecResult) {
        TaskManager.launchExec(
            serverId = serverId,
            scope = SCOPE,
            title = title,
            route = "server/$serverId/portbind",
            cancellable = true,
        ) { block() }
    }

    fun install() = runBg("Установка PortBind6 (realm ${PortBind6Client.bundledVersion})") { client.install() }

    fun migrate() = runBg("Миграция PortBind6 socat → realm") { client.migrate() }

    fun add(inPort: Int, target: String, outPort: Int, protocol: String, bind: String) =
        runBg("PortBind6 add :$inPort → $target:$outPort/$protocol") { client.add(inPort, target, outPort, protocol, bind) }

    fun delete(rule: Port6Rule) = runBg("PortBind6 delete :${rule.inPort}") { client.delete(rule.inPort) }

    companion object {
        const val SCOPE = "portbind6"
    }
}
