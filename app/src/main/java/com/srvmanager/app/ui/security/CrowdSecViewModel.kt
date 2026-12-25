package com.srvmanager.app.ui.security

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.srvmanager.app.Graph
import com.srvmanager.app.crowdsec.CrowdSecAnalytics
import com.srvmanager.app.crowdsec.CrowdSecClient
import com.srvmanager.app.crowdsec.CrowdSecLookupResult
import com.srvmanager.app.crowdsec.CrowdSecStatus
import com.srvmanager.app.ssh.ExecResult
import com.srvmanager.app.ssh.friendlyMessage
import com.srvmanager.app.ui.common.Step
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class CrowdSecViewModel(private val serverId: String) : ViewModel() {
    data class UiState(
        val loading: Boolean = true,
        val analyticsLoading: Boolean = false,
        val busy: String? = null,
        val status: CrowdSecStatus? = null,
        val analytics: CrowdSecAnalytics? = null,
        val days: Int = 1,
        val lookupBusy: Boolean = false,
        val lookup: CrowdSecLookupResult? = null,
        val lookupError: String? = null,
        val error: Throwable? = null,
        val steps: List<Step> = emptyList(),
    )

    private val client = CrowdSecClient(serverId)
    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        val days = _state.value.days
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val status = client.status()
                _state.update { it.copy(status = status) }
                val analytics = if (status.installed) runCatching { client.analytics(days) }.getOrNull() else null
                _state.update { cur ->
                    cur.copy(
                        loading = false,
                        analytics = if (cur.days == days) analytics else cur.analytics,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e) }
            }
        }
    }

    fun setDays(days: Int) {
        if (days == _state.value.days && _state.value.analytics != null) return
        _state.update { it.copy(days = days, analyticsLoading = true) }
        viewModelScope.launch {
            val analytics = runCatching { client.analytics(days) }.getOrNull()
            _state.update { cur ->
                if (cur.days == days) cur.copy(analyticsLoading = false, analytics = analytics ?: cur.analytics)
                else cur
            }
        }
    }

    fun lookupIp(target: String) {
        val clean = target.trim()
        if (clean.isEmpty() || _state.value.lookupBusy) return
        _state.update { it.copy(lookupBusy = true, lookupError = null) }
        viewModelScope.launch {
            try {
                val res = client.lookup(clean)
                _state.update { it.copy(lookupBusy = false, lookup = res) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(lookupBusy = false, lookupError = e.friendlyMessage()) }
            }
        }
    }

    fun clearLookup() = _state.update { it.copy(lookup = null, lookupError = null) }

    private fun runOp(title: String, block: suspend () -> ExecResult) {
        if (_state.value.busy != null) return
        _state.update { it.copy(busy = title, steps = listOf(Step(title, null))) }
        Graph.appScope.launch {
            try {
                val r = block()
                _state.update { it.copy(steps = listOf(Step(title, r.ok, r.combined.trim()))) }
            } catch (e: Exception) {
                _state.update { it.copy(steps = listOf(Step(title, false, e.friendlyMessage()))) }
            } finally {
                _state.update { it.copy(busy = null) }
                refresh()
            }
        }
    }

    fun install(banHours: Int, escalate: Boolean, syncPortBind: Boolean, longBf: Boolean, ipv6Range: Boolean) =
        runOp("Установка CrowdSec + Bouncer (бан ${banHours}ч)") {
            client.install(banHours, escalate, syncPortBind, longBf, ipv6Range)
        }

    fun start() = runOp("Запуск CrowdSec") { client.action("start") }

    fun stop() = runOp("Остановка CrowdSec") { client.action("stop") }

    fun restart() = runOp("Перезапуск CrowdSec и Bouncer") { client.action("restart") }

    fun hubUpdate() = runOp("Обновление CrowdSec Hub") { client.action("hub_update", timeoutMs = 300_000) }

    fun ban(target: String, duration: String, reason: String) =
        runOp("Бан $target ($duration)") { client.ban(target, duration, reason) }

    fun unban(target: String) = runOp("Разбан $target") { client.unban(target) }

    fun whitelistAdd(target: String) = runOp("Добавление $target в белый список") { client.whitelistAdd(target) }

    fun whitelistRemove(target: String) = runOp("Удаление $target из белого списка") { client.whitelistRemove(target) }

    fun installCollection(name: String) = runOp("Установка коллекции $name") { client.installCollection(name) }

    fun removeCollection(name: String) = runOp("Удаление коллекции $name") { client.removeCollection(name) }

    fun setLongBf(enabled: Boolean) = runOp(
        if (enabled) "Включение долгого SSH-брутфорса (local/ssh-long-bf)" else "Отключение local/ssh-long-bf",
    ) { client.setLongBf(enabled) }

    fun setIpv6ToRange(enabled: Boolean) = runOp(
        if (enabled) "Включение бана IPv6 /64 (ipv6_to_range)" else "Отключение ipv6_to_range",
    ) { client.setPostoverflow("crowdsecurity/ipv6_to_range", enabled) }

    fun setDockerLogs(enabled: Boolean) = runOp(
        if (enabled) "Установка парсера docker-logs" else "Удаление парсера docker-logs",
    ) { client.setParser("crowdsecurity/docker-logs", enabled) }

    fun setProfile(banHours: Int, escalate: Boolean) =
        runOp("Настройка профиля бана (${banHours}ч)") { client.setProfile(banHours, escalate) }

    fun enroll(key: String) = runOp("Подключение к CrowdSec Console") { client.enroll(key) }

    fun syncPortBind() = runOp("Согласование CrowdSec с PortBind / PortBind6") { client.syncPortBind() }
}
