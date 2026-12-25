package com.srvmanager.app.ui.security

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.srvmanager.app.Graph
import com.srvmanager.app.security.SecurityClient
import com.srvmanager.app.security.SecurityStatus
import com.srvmanager.app.security.UnattendedConfig
import com.srvmanager.app.security.UnattendedStatus
import com.srvmanager.app.ssh.ExecResult
import com.srvmanager.app.ssh.SshManager
import com.srvmanager.app.ssh.friendlyMessage
import com.srvmanager.app.tasks.BgTask
import com.srvmanager.app.tasks.TaskManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class SecurityViewModel(private val serverId: String) : ViewModel() {
    data class UiState(
        val loading: Boolean = true,
        val busy: String? = null,
        val task: BgTask? = null,
        val status: SecurityStatus? = null,
        val unattended: UnattendedStatus? = null,
        val error: Throwable? = null,
    )

    private val client = SecurityClient(serverId)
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
                val unattended = runCatching { client.unattendedStatus() }.getOrNull()
                _state.update { it.copy(loading = false, status = status, unattended = unattended) }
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

    private fun runBg(title: String, block: suspend () -> ExecResult) {
        TaskManager.launchExec(
            serverId = serverId,
            scope = SCOPE,
            title = title,
            route = "server/$serverId/security",
            cancellable = true,
        ) { block() }
    }

    fun setPing(disabled: Boolean, ipv6: Boolean) =
        runBg(if (disabled) "Отключение ping" else "Включение ping") { client.setPing(disabled, ipv6) }

    fun configureUnattended(config: UnattendedConfig) =
        runBg("Настройка Unattended Upgrades") { client.configureUnattended(config) }

    fun disableUnattended() =
        runBg("Отключение Unattended Upgrades") { client.disableUnattended() }

    fun dryRunUnattended() =
        runBg("Тест Unattended Upgrades (--dry-run)") { client.dryRunUnattended() }

    fun runUnattendedNow() =
        runBg("Установка обновлений безопасности") { client.runUnattendedNow() }

    /**
     * Безопасный перенос SSH: новый порт добавляется к старому, приложение проверяет вход
     * на новом порту и только потом убирает старый. При неудаче конфигурация откатывается.
     */
    fun changeSshPort(newPort: Int, closeOld: Boolean) {
        val server = Graph.repo.server(serverId) ?: return
        TaskManager.launchSteps(
            serverId = serverId,
            scope = SCOPE,
            title = "Перенос SSH на порт $newPort",
            route = "server/$serverId/security",
            cancellable = false,
        ) {
            addStep("Добавление порта $newPort (старый продолжает работать)", null)
            val added = client.addSshPort(newPort)
            finishLastStep(added.result.ok, added.result.combined)
            if (!added.result.ok) {
                addStep("Перенос отменён, SSH работает на прежнем порту", false)
                return@launchSteps false
            }

            addStep("Проверка входа на порту $newPort", null)
            var lastError: Exception? = null
            for (attempt in 1..3) {
                delay(if (attempt == 1) 1_500 else 3_000)
                try {
                    val test = SshManager.test(server.copy(port = newPort))
                    finishLastStep(true, "Вход выполнен за ${test.latencyMs} мс")
                    lastError = null
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                }
            }
            if (lastError != null) {
                finishLastStep(
                    false,
                    "Не удалось подключиться: ${lastError.friendlyMessage()}. " +
                        "Возможно, порт закрыт файрволом провайдера (security group).",
                )
                addStep("Откат изменений", null)
                if (added.backup.isNotEmpty()) {
                    val revert = client.revertSshPort(newPort, added.backup)
                    finishLastStep(revert.ok, revert.combined)
                } else {
                    finishLastStep(false, "Нет пути резервной копии — проверьте /etc/ssh/sshd_config вручную")
                }
                return@launchSteps false
            }

            addStep("Отключение старого порта ${added.oldPorts.joinToString(", ")}", null)
            val fin = client.finalizeSshPort(newPort, added.oldPorts, closeOld)
            finishLastStep(fin.ok, fin.combined)
            if (!fin.ok) {
                addStep("SSH слушает и старый, и новый порт — проверьте конфигурацию", false)
                return@launchSteps false
            }
            Graph.repo.updateServer(serverId) { it.copy(port = newPort) }
            SshManager.disconnect(serverId)
            addStep("Готово: порт сервера в приложении изменён на $newPort", true)
            true
        }
    }

    companion object {
        const val SCOPE = "security"
    }
}
