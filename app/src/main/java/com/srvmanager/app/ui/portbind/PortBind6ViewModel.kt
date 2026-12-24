package com.srvmanager.app.ui.portbind

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.srvmanager.app.portbind.Ipv6Status
import com.srvmanager.app.portbind.Port6Rule
import com.srvmanager.app.portbind.PortBind6Client
import com.srvmanager.app.ssh.ExecResult
import com.srvmanager.app.ssh.friendlyMessage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class PortBind6ViewModel(serverId: String) : ViewModel() {
    data class UiState(
        val busy: Boolean = false,
        val status: Ipv6Status? = null,
        val rules: List<Port6Rule> = emptyList(),
        val output: String = "",
    )

    private val client = PortBind6Client(serverId)
    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()

    init {
        check()
    }

    /** Проверка IPv6; список записей читается, только если модуль уже установлен. */
    fun check() = run(null)

    fun install() = run { client.install() }

    fun migrate() = run { client.migrate() }

    fun add(inPort: Int, target: String, outPort: Int, protocol: String, bind: String) =
        run { client.add(inPort, target, outPort, protocol, bind) }

    fun delete(rule: Port6Rule) = run { client.delete(rule.inPort) }

    private fun run(operation: (suspend () -> ExecResult)?) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, output = "") }
        viewModelScope.launch {
            try {
                if (operation != null) {
                    val result = operation()
                    _state.update { it.copy(output = result.combined.trim()) }
                }
                val status = client.check()
                _state.update { it.copy(status = status) }
                val rules = if (status.moduleVersion.isNotEmpty()) client.list() else emptyList()
                _state.update { it.copy(rules = rules) }
            } catch (e: Exception) {
                _state.update { it.copy(output = (it.output + "\n" + e.friendlyMessage()).trim()) }
            }
            _state.update { it.copy(busy = false) }
        }
    }
}
