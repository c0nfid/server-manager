package com.srvmanager.app.ui.kopia

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.srvmanager.app.kopia.KopiaClient
import com.srvmanager.app.kopia.KopiaDirEntry
import com.srvmanager.app.kopia.KopiaMaintenanceInfo
import com.srvmanager.app.kopia.KopiaPolicyItem
import com.srvmanager.app.kopia.KopiaPolicySpec
import com.srvmanager.app.kopia.KopiaProbe
import com.srvmanager.app.kopia.KopiaRepoParams
import com.srvmanager.app.kopia.KopiaSnapshot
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

class KopiaViewModel(private val serverId: String) : ViewModel() {
    enum class Tab(val title: String) {
        OVERVIEW("Обзор"),
        SNAPSHOTS("Снапшоты"),
        POLICIES("Политики"),
        SERVICE("Служба"),
    }

    data class Detail(val title: String, val text: String?, val loading: Boolean = true)

    data class BrowserNode(val name: String, val objId: String)

    data class BrowserState(
        val snapshot: KopiaSnapshot,
        val stack: List<BrowserNode>,
        val entries: List<KopiaDirEntry> = emptyList(),
        val loading: Boolean = true,
        val error: Throwable? = null,
    ) {
        val currentPath: String
            get() = if (stack.size <= 1) snapshot.path else snapshot.path.trimEnd('/') + "/" + stack.drop(1).joinToString("/") { it.name }
    }

    data class UiState(
        val useRoot: Boolean = false,
        val probe: KopiaProbe? = null,
        val probing: Boolean = true,
        val probeError: Throwable? = null,
        val tab: Tab = Tab.OVERVIEW,
        val loading: Boolean = false,
        val error: Throwable? = null,
        val snapshots: List<KopiaSnapshot> = emptyList(),
        val selectedSource: String? = null,
        val policies: List<KopiaPolicyItem> = emptyList(),
        val maintenance: KopiaMaintenanceInfo? = null,
        val busy: String? = null,
        val task: BgTask? = null,
        val detail: Detail? = null,
        val browser: BrowserState? = null,
    )

    val client = KopiaClient(serverId)
    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()
    private var loadJob: Job? = null
    private var browserJob: Job? = null
    private var seenRunningTaskId: String? = null
    private var pendingReprobe: Boolean = false

    init {
        viewModelScope.launch {
            TaskManager.tasks.collect {
                val current = TaskManager.latestFor(serverId, SCOPE)
                val active = current?.takeIf { it.isRunning }
                if (active != null) seenRunningTaskId = active.id
                _state.update { it.copy(task = current, busy = active?.title) }
                if (current != null && !current.isRunning && current.id == seenRunningTaskId) {
                    seenRunningTaskId = null
                    val reprobe = pendingReprobe || _state.value.probe?.let { !it.installed || !it.repoConnected } == true
                    pendingReprobe = false
                    if (reprobe) probe() else refresh()
                }
            }
        }
        probe()
    }

    fun setUseRoot(useRoot: Boolean) {
        if (_state.value.useRoot == useRoot) return
        client.useRoot = useRoot
        _state.update {
            it.copy(
                useRoot = useRoot,
                snapshots = emptyList(),
                policies = emptyList(),
                maintenance = null,
                selectedSource = null,
                browser = null,
                error = null,
            )
        }
        probe()
    }

    fun probe() {
        loadJob?.cancel()
        _state.update { it.copy(probing = true, probeError = null) }
        viewModelScope.launch {
            try {
                val probe = client.probe()
                _state.update { it.copy(probing = false, probe = probe) }
                if (probe.installed && probe.repoConnected) refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(probing = false, probeError = e) }
            }
        }
    }

    fun setTab(tab: Tab) {
        _state.update { it.copy(tab = tab, error = null) }
        if (tab == Tab.SERVICE) probe() else refresh()
    }

    fun setSourceFilter(source: String?) {
        _state.update { it.copy(selectedSource = source) }
    }

    fun refresh() {
        val probe = _state.value.probe ?: return
        if (!probe.installed) return
        if (_state.value.tab == Tab.SERVICE) {
            probe()
            return
        }
        if (!probe.repoConnected) return
        loadJob?.cancel()
        _state.update { it.copy(loading = true, error = null) }
        loadJob = viewModelScope.launch {
            try {
                when (_state.value.tab) {
                    Tab.OVERVIEW -> {
                        val maint = client.maintenanceInfo()
                        _state.update { it.copy(maintenance = maint) }
                    }
                    Tab.SNAPSHOTS -> {
                        val snaps = client.snapshots()
                        _state.update { state ->
                            val sources = snaps.map { it.sourceLabel }.toSet()
                            val keepFilter = state.selectedSource?.takeIf { it in sources }
                            state.copy(snapshots = snaps, selectedSource = keepFilter)
                        }
                    }
                    Tab.POLICIES -> {
                        val policies = client.policies()
                        _state.update { it.copy(policies = policies) }
                    }
                    Tab.SERVICE -> Unit
                }
                _state.update { it.copy(loading = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e) }
            }
        }
    }

    private fun operation(title: String, reprobe: Boolean = false, block: suspend () -> ExecResult) {
        if (reprobe) pendingReprobe = true
        TaskManager.launchExec(
            serverId = serverId,
            scope = SCOPE,
            title = title,
            route = "server/$serverId/kopia",
            cancellable = true,
        ) { block() }
    }

    fun dismissTask() = TaskManager.dismissInScope(serverId, SCOPE)

    fun cancelTask() {
        _state.value.task?.let { TaskManager.cancel(it.id) }
    }

    fun installKopia() = operation("Установка Kopia", reprobe = true) { client.install() }

    fun connectOrCreateRepo(params: KopiaRepoParams) {
        val actionLabel = if (params.create) "Создание" else "Подключение"
        operation("$actionLabel репозитория (${params.type.label})", reprobe = true) {
            client.connectOrCreateRepo(params)
        }
    }

    fun disconnectRepo() = operation("Отключение репозитория", reprobe = true) { client.disconnectRepo() }

    fun createSnapshot(target: String?, allSources: Boolean, description: String) {
        val label = if (allSources) "все источники" else target.orEmpty()
        operation("Снапшот: $label") { client.createSnapshot(target, allSources, description) }
    }

    fun deleteSnapshot(snapshot: KopiaSnapshot) =
        operation("Удаление снапшота ${snapshot.id.take(10)}") { client.deleteSnapshot(snapshot.id) }

    fun restore(objId: String, dest: String, overwrite: Boolean) =
        operation("Восстановление в $dest") { client.restore(objId, dest, overwrite) }

    fun verify(target: String?, percent: Int?) {
        val suffix = if (percent != null) " ($percent%)" else ""
        operation("Проверка целостности$suffix") { client.verify(target, percent) }
    }

    fun setPolicy(target: String, spec: KopiaPolicySpec) =
        operation("Политика: $target") { client.setPolicy(target, spec) }

    fun removePolicy(target: String) =
        operation("Удаление политики: $target") { client.removePolicy(target) }

    fun runMaintenance(full: Boolean) =
        operation(if (full) "Полное обслуживание" else "Быстрое обслуживание") { client.runMaintenance(full) }

    fun setCron(schedule: String, hour: Int, runUser: String, target: String) =
        operation(if (schedule == "off") "Удаление расписания cron" else "Настройка расписания cron", reprobe = true) {
            client.setCron(schedule, hour, runUser, target)
        }

    fun serviceAction(unit: String, action: String) =
        operation("systemctl $action $unit", reprobe = true) { client.serviceAction(unit, action) }

    private fun showDetail(title: String, load: suspend () -> String) {
        _state.update { it.copy(detail = Detail(title, null)) }
        viewModelScope.launch {
            val text = try {
                load().ifBlank { "(пусто)" }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Ошибка: ${e.friendlyMessage()}"
            }
            _state.update { it.copy(detail = Detail(title, text, loading = false)) }
        }
    }

    fun openCronLog() = showDetail("Журнал автобэкапов Kopia") { client.cronLog() }

    fun openServiceStatus(unit: String) = showDetail(unit) { client.serviceStatus(unit) }

    fun closeDetail() = _state.update { it.copy(detail = null) }

    // ------------------------------------------------------------------ просмотр файлов снапшота

    fun openBrowser(snapshot: KopiaSnapshot) {
        if (snapshot.rootObj.isBlank()) return
        val root = BrowserNode(snapshot.path.ifBlank { "/" }, snapshot.rootObj)
        loadBrowser(snapshot, listOf(root))
    }

    fun openBrowserDir(entry: KopiaDirEntry) {
        val current = _state.value.browser ?: return
        if (!entry.isDir || entry.obj.isBlank()) return
        loadBrowser(current.snapshot, current.stack + BrowserNode(entry.name, entry.obj))
    }

    fun browserUp(): Boolean {
        val current = _state.value.browser ?: return false
        if (current.stack.size <= 1) {
            closeBrowser()
            return true
        }
        loadBrowser(current.snapshot, current.stack.dropLast(1))
        return true
    }

    fun reloadBrowser() {
        val current = _state.value.browser ?: return
        loadBrowser(current.snapshot, current.stack)
    }

    fun closeBrowser() {
        browserJob?.cancel()
        _state.update { it.copy(browser = null) }
    }

    private fun loadBrowser(snapshot: KopiaSnapshot, stack: List<BrowserNode>) {
        browserJob?.cancel()
        _state.update {
            it.copy(browser = BrowserState(snapshot = snapshot, stack = stack, entries = emptyList(), loading = true, error = null))
        }
        browserJob = viewModelScope.launch {
            try {
                val entries = client.listDir(stack.last().objId)
                _state.update { s ->
                    s.copy(browser = s.browser?.copy(entries = entries, loading = false, error = null))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { s ->
                    s.copy(browser = s.browser?.copy(loading = false, error = e))
                }
            }
        }
    }

    companion object {
        const val SCOPE = "kopia"
    }
}
