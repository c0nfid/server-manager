package com.srvmanager.app.ui.procs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.srvmanager.app.Graph
import com.srvmanager.app.procs.ProcClient
import com.srvmanager.app.procs.ProcessInfo
import com.srvmanager.app.procs.ServiceDetails
import com.srvmanager.app.procs.ServiceInfo
import com.srvmanager.app.ssh.ExecResult
import com.srvmanager.app.ssh.friendlyMessage
import com.srvmanager.app.tasks.BgTask
import com.srvmanager.app.tasks.TaskManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class ProcessesViewModel(private val serverId: String) : ViewModel() {
    enum class Mode { PROCESSES, SERVICES }

    data class UiState(
        val mode: Mode = Mode.PROCESSES,
        val loading: Boolean = false,
        val error: Throwable? = null,
        val me: String = "",
        val processes: List<ProcessInfo> = emptyList(),
        val processesAsRoot: Boolean = false,
        val services: List<ServiceInfo>? = null,
        val noSystemd: Boolean = false,
        val busy: String? = null,
        val task: BgTask? = null,
        val selectedService: ServiceInfo? = null,
        val details: ServiceDetails? = null,
        val detailsLoading: Boolean = false,
        val detailsError: String? = null,
    )

    private val client = ProcClient(serverId)
    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()
    private var loadJob: Job? = null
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
                    if (_state.value.selectedService != null) loadDetails()
                }
            }
        }
        refresh()
    }

    fun setMode(mode: Mode) {
        _state.update { it.copy(mode = mode, error = null) }
        val s = _state.value
        if ((mode == Mode.SERVICES && s.services == null && !s.noSystemd) ||
            (mode == Mode.PROCESSES && s.processes.isEmpty())
        ) {
            refresh()
        }
    }

    fun setProcessesAsRoot(value: Boolean) {
        _state.update { it.copy(processesAsRoot = value) }
        refresh()
    }

    fun refresh() {
        loadJob?.cancel()
        _state.update { it.copy(loading = true, error = null) }
        loadJob = viewModelScope.launch {
            try {
                if (_state.value.mode == Mode.PROCESSES) {
                    val list = client.processes(_state.value.processesAsRoot)
                    _state.update { it.copy(loading = false, me = list.me, processes = list.processes) }
                } else {
                    val services = client.services()
                    _state.update { it.copy(loading = false, services = services ?: emptyList(), noSystemd = services == null) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e) }
            }
        }
    }

    private fun operation(title: String, block: suspend () -> ExecResult) {
        TaskManager.launchExec(
            serverId = serverId,
            scope = SCOPE,
            title = title,
            route = "server/$serverId/processes",
            cancellable = true,
        ) { block() }
    }

    fun dismissTask() = TaskManager.dismissInScope(serverId, SCOPE)

    fun cancelTask() {
        _state.value.task?.let { TaskManager.cancel(it.id) }
    }

    /** Свои процессы останавливаются без root, чужие — через выбранный способ получения root. */
    fun signal(process: ProcessInfo, signal: String) {
        val server = Graph.repo.server(serverId)
        val own = server != null && !server.isRoot && process.user == server.username.trim()
        operation("kill -$signal ${process.pid} (${process.name})") {
            client.signal(process, signal, asRoot = !own)
        }
    }

    fun openService(service: ServiceInfo) {
        _state.update { it.copy(selectedService = service, details = null, detailsError = null) }
        loadDetails()
    }

    fun closeService() = _state.update { it.copy(selectedService = null, details = null, detailsError = null) }

    fun loadDetails() {
        val unit = _state.value.selectedService?.unit ?: return
        _state.update { it.copy(detailsLoading = true, detailsError = null) }
        viewModelScope.launch {
            try {
                val details = client.serviceDetails(unit)
                _state.update { it.copy(detailsLoading = false, details = details) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(detailsLoading = false, detailsError = e.friendlyMessage()) }
            }
        }
    }

    fun serviceAction(unit: String, action: String) =
        operation("systemctl $action $unit") { client.serviceAction(unit, action) }

    companion object {
        const val SCOPE = "procs"
    }
}
