package com.srvmanager.app.ui.security

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.srvmanager.app.Graph
import com.srvmanager.app.crowdsec.CountEntry
import com.srvmanager.app.crowdsec.CrowdSecClient
import com.srvmanager.app.crowdsec.CrowdSecServerSummary
import com.srvmanager.app.crowdsec.TimelinePoint
import com.srvmanager.app.crowdsec.countryFlag
import com.srvmanager.app.crowdsec.shortScenario
import com.srvmanager.app.data.Server
import com.srvmanager.app.ssh.friendlyMessage
import com.srvmanager.app.tasks.BgTask
import com.srvmanager.app.tasks.TaskManager
import com.srvmanager.app.ui.common.AppScaffold
import com.srvmanager.app.ui.common.SectionCard
import com.srvmanager.app.ui.common.StatusDot
import com.srvmanager.app.ui.common.Step
import com.srvmanager.app.ui.common.formatBytes
import com.srvmanager.app.ui.tasks.ScopeTaskCard
import com.srvmanager.app.ui.theme.StatusColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

data class ServerCrowdSecState(
    val server: Server,
    val loading: Boolean = true,
    val summary: CrowdSecServerSummary? = null,
    val error: String? = null,
)

data class GlobalIpHit(
    val ip: String,
    val country: String,
    val totalAlerts: Int,
    val serverCount: Int,
    val lastScenario: String,
)

private class GlobalIpAcc(
    var country: String,
    var alerts: Int,
    val servers: MutableSet<String>,
    var scenario: String,
)

class CrowdSecOverviewViewModel : ViewModel() {
    data class UiState(
        val refreshing: Boolean = false,
        val items: List<ServerCrowdSecState> = emptyList(),
        val massBanBusy: Boolean = false,
        val task: BgTask? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state = _state.asStateFlow()
    private var seenRunningTaskId: String? = null

    init {
        viewModelScope.launch {
            TaskManager.tasks.collect {
                val current = TaskManager.latestFor(null, SCOPE)
                val active = current?.takeIf { it.isRunning }
                if (active != null) seenRunningTaskId = active.id
                _state.update { it.copy(task = current, massBanBusy = active != null) }
                if (current != null && !current.isRunning && current.id == seenRunningTaskId) {
                    seenRunningTaskId = null
                    refreshAll()
                }
            }
        }
        refreshAll()
    }

    fun dismissTask() = TaskManager.dismissInScope(null, SCOPE)

    fun cancelTask() {
        _state.value.task?.let { TaskManager.cancel(it.id) }
    }

    fun refreshAll() {
        val servers = Graph.repo.data.value.servers
        if (_state.value.refreshing) return
        _state.update {
            it.copy(
                refreshing = true,
                items = servers.map { s -> ServerCrowdSecState(server = s, loading = true) },
            )
        }
        viewModelScope.launch {
            coroutineScope {
                servers.map { server ->
                    async(Dispatchers.IO) {
                        val updated = try {
                            val summary = withTimeout(45_000) { CrowdSecClient(server.id).summary() }
                            ServerCrowdSecState(server = server, loading = false, summary = summary)
                        } catch (_: TimeoutCancellationException) {
                            ServerCrowdSecState(server = server, loading = false, error = "Превышено время ожидания (45 с)")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            ServerCrowdSecState(server = server, loading = false, error = e.friendlyMessage())
                        }
                        _state.update { cur ->
                            cur.copy(items = cur.items.map { if (it.server.id == server.id) updated else it })
                        }
                    }
                }.awaitAll()
            }
            _state.update { it.copy(refreshing = false) }
        }
    }

    /** Массовый бан IP/подсети сразу на всех серверах, где запущен CrowdSec. */
    fun banEverywhere(target: String, duration: String, reason: String) {
        val activeServers = _state.value.items.filter { it.summary?.running == true }.map { it.server }
        if (activeServers.isEmpty()) return
        TaskManager.launchSteps(
            serverId = null,
            scope = SCOPE,
            title = "Массовый бан $target ($duration) на ${activeServers.size} серв.",
            route = "crowdsec-overview",
            cancellable = true,
            initialSteps = activeServers.map { s -> Step("${s.displayName}: бан $target ($duration)", null) },
        ) {
            val results = coroutineScope {
                activeServers.mapIndexed { idx, server ->
                    async(Dispatchers.IO) {
                        val step = try {
                            val r = withTimeout(45_000) { CrowdSecClient(server.id).ban(target, duration, reason) }
                            Step("${server.displayName}: бан $target ($duration)", r.ok, r.combined.trim())
                        } catch (_: TimeoutCancellationException) {
                            Step("${server.displayName}: бан $target ($duration)", false, "Превышено время ожидания (45 с)")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Step("${server.displayName}: бан $target ($duration)", false, e.friendlyMessage())
                        }
                        updateStep(idx, step)
                        step.ok == true
                    }
                }.awaitAll()
            }
            results.all { it }
        }
    }

    companion object {
        const val SCOPE = "crowdsec-overview"
    }
}

@Composable
fun CrowdSecOverviewScreen(
    onBack: () -> Unit,
    onOpenServer: (String) -> Unit,
) {
    val vm: CrowdSecOverviewViewModel = viewModel(key = "crowdsec-overview") { CrowdSecOverviewViewModel() }
    val state by vm.state.collectAsStateWithLifecycle()
    var banPrefill by remember { mutableStateOf<String?>(null) }

    val loaded = state.items.mapNotNull { it.summary?.takeIf { s -> s.installed }?.let { s -> it.server to s } }
    val activeCount = loaded.count { (_, s) -> s.running && s.bouncerRunning }
    val totalLocalBans = loaded.sumOf { (_, s) -> s.localBans }
    val totalAlerts24h = loaded.sumOf { (_, s) -> s.alerts24h }
    val totalLocalPkts = loaded.sumOf { (_, s) -> s.localPkts }
    val totalLocalBytes = loaded.sumOf { (_, s) -> s.localBytes }
    val totalCapiPkts = loaded.sumOf { (_, s) -> s.capiPkts }
    val totalCapiBytes = loaded.sumOf { (_, s) -> s.capiBytes }
    val totalProcPkts = loaded.sumOf { (_, s) -> s.processedPkts }
    val totalProcBytes = loaded.sumOf { (_, s) -> s.processedBytes }

    val combinedTimeline = remember(loaded) {
        val base = loaded.firstOrNull { (_, s) -> s.timeline.isNotEmpty() }?.second?.timeline.orEmpty()
        if (base.isEmpty()) emptyList()
        else {
            val sums = LinkedHashMap<String, Int>()
            base.forEach { sums[it.label] = 0 }
            loaded.forEach { (_, s) ->
                s.timeline.forEach { pt ->
                    if (pt.label in sums) sums[pt.label] = (sums[pt.label] ?: 0) + pt.count
                }
            }
            sums.map { (k, v) -> TimelinePoint(k, v) }
        }
    }

    val combinedScenarios = remember(loaded) {
        val map = HashMap<String, Int>()
        loaded.forEach { (_, s) -> s.topScenarios.forEach { e -> map[e.label] = (map[e.label] ?: 0) + e.count } }
        map.entries.sortedByDescending { it.value }.take(8).map { CountEntry(it.key, it.value) }
    }

    val combinedCountries = remember(loaded) {
        val map = HashMap<String, Int>()
        loaded.forEach { (_, s) -> s.topCountries.forEach { e -> map[e.label] = (map[e.label] ?: 0) + e.count } }
        map.entries.sortedByDescending { it.value }.take(8).map { CountEntry(it.key, it.value) }
    }

    val combinedIps = remember(loaded) {
        val map = HashMap<String, GlobalIpAcc>()
        loaded.forEach { (srv, s) ->
            s.topIps.forEach { ip ->
                val acc = map.getOrPut(ip.ip) { GlobalIpAcc(ip.country, 0, LinkedHashSet(), ip.lastScenario) }
                acc.alerts += ip.count
                acc.servers.add(srv.id)
                if (acc.country == "??" && ip.country != "??") acc.country = ip.country
            }
        }
        map.entries
            .sortedWith(compareByDescending<Map.Entry<String, GlobalIpAcc>> { it.value.servers.size }.thenByDescending { it.value.alerts })
            .take(10)
            .map { (ip, acc) -> GlobalIpHit(ip, acc.country, acc.alerts, acc.servers.size, acc.scenario) }
    }

    AppScaffold(
        title = "Сводка CrowdSec",
        subtitle = "Серверов: ${state.items.size}",
        onBack = onBack,
        actions = {
            IconButton(onClick = { vm.refreshAll() }, enabled = !state.refreshing) {
                Icon(Icons.Filled.Refresh, contentDescription = "Обновить все")
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.refreshing) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            ScopeTaskCard(
                task = state.task,
                onDismiss = { vm.dismissTask() },
                onCancel = { vm.cancelTask() },
            )

            if (state.items.isEmpty()) {
                SectionCard(title = "Нет серверов", icon = Icons.Filled.Dns) {
                    Text("Добавьте хотя бы один сервер в список, чтобы увидеть сводку CrowdSec.", style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                // Общая сводка по всем серверам
                SectionCard(title = "Общая сводка (24 часа)", icon = Icons.Filled.Shield) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MetricTile(
                            "Активен",
                            "$activeCount / ${state.items.size}",
                            "установлен: ${loaded.size}",
                            if (activeCount > 0) StatusColors.ok else StatusColors.warn,
                            Modifier.weight(1f),
                        )
                        MetricTile("Локальных банов", totalLocalBans.toString(), "сейчас", StatusColors.bad, Modifier.weight(1f))
                        MetricTile("Алертов 24ч", totalAlerts24h.toString(), "все серверы", MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                    }
                    if (combinedTimeline.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        AttackBarChart(combinedTimeline)
                    }
                    if (loaded.any { (_, s) -> s.running }) {
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = { banPrefill = "" },
                            enabled = !state.massBanBusy,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Filled.Block, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Забанить IP на всех серверах (${loaded.count { (_, s) -> s.running }})")
                        }
                    }
                }

                if (totalProcPkts > 0 || totalLocalPkts > 0 || totalCapiPkts > 0) {
                    NftDropsSummaryCard(
                        localPkts = totalLocalPkts,
                        localBytes = totalLocalBytes,
                        capiPkts = totalCapiPkts,
                        capiBytes = totalCapiBytes,
                        processedPkts = totalProcPkts,
                        processedBytes = totalProcBytes,
                        title = "Суммарные дропы nftables",
                    )
                }

                // Карточки по каждому серверу
                SectionCard(title = "Серверы (${state.items.size})", icon = Icons.Filled.Dns) {
                    state.items.forEachIndexed { idx, item ->
                        if (idx > 0) HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        ServerCrowdSecRow(item, onClick = { onOpenServer(item.server.id) })
                    }
                }

                if (combinedIps.isNotEmpty()) {
                    SectionCard(title = "Топ атакующих IP по всем серверам", icon = Icons.Filled.Block) {
                        combinedIps.forEachIndexed { idx, hit ->
                            if (idx > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    val flag = countryFlag(hit.country)
                                    Text(
                                        "${if (flag.isNotEmpty()) "$flag " else ""}${hit.ip}",
                                        fontFamily = FontFamily.Monospace,
                                    )
                                    Text(
                                        "${hit.totalAlerts} ал. · серверов: ${hit.serverCount} · ${shortScenario(hit.lastScenario)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (hit.serverCount > 1) StatusColors.bad else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(onClick = { banPrefill = hit.ip }, enabled = !state.massBanBusy) {
                                    Text("Бан везде")
                                }
                            }
                        }
                    }
                }

                if (combinedScenarios.isNotEmpty()) {
                    SectionCard(title = "Топ сценариев (все серверы)", icon = Icons.Filled.BarChart) {
                        BreakdownBars(combinedScenarios, labelFormatter = { shortScenario(it) })
                    }
                }

                if (combinedCountries.isNotEmpty()) {
                    SectionCard(title = "Топ стран (все серверы)", icon = Icons.Filled.Public) {
                        BreakdownBars(
                            combinedCountries,
                            labelFormatter = { cc ->
                                val f = countryFlag(cc)
                                if (f.isNotEmpty()) "$f  $cc" else cc
                            },
                            barColor = StatusColors.warn,
                        )
                    }
                }
            }
        }
    }

    banPrefill?.let { initial ->
        BanDialog(
            initialTarget = initial,
            title = "Забанить на всех серверах",
            confirmLabel = "Забанить везде",
            onDismiss = { banPrefill = null },
            onConfirm = { target, duration, reason -> vm.banEverywhere(target, duration, reason) },
        )
    }
}

@Composable
private fun ServerCrowdSecRow(item: ServerCrowdSecState, onClick: () -> Unit) {
    val s = item.summary
    val flag = item.server.geo?.flag.orEmpty()
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (flag.isNotEmpty()) {
            Text(flag, fontSize = 22.sp)
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    item.server.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(8.dp))
                when {
                    item.loading -> CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                    item.error != null -> StatusDot(StatusColors.bad)
                    s == null || !s.installed -> StatusDot(MaterialTheme.colorScheme.outline)
                    s.running && s.bouncerRunning -> StatusDot(StatusColors.ok)
                    else -> StatusDot(StatusColors.warn)
                }
            }
            when {
                item.loading -> Text("Опрос сервера…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                item.error != null -> Text(
                    item.error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                s == null || !s.installed -> Text(
                    "CrowdSec не установлен — нажмите, чтобы установить",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> {
                    Text(
                        "Банов: ${s.localBans} · Алертов 24ч: ${s.alerts24h} · Дропов nft: ${formatCount(s.totalDroppedPkts)} (${formatBytes(s.totalDroppedBytes)})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val topSc = s.topScenarios.firstOrNull()
                    val statusLine = buildString {
                        append("engine=${s.engineState}, bouncer=${s.bouncerState}")
                        if (topSc != null) append(" · топ: ${shortScenario(topSc.label)} (${topSc.count})")
                    }
                    Text(
                        statusLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (s.running && s.bouncerRunning) MaterialTheme.colorScheme.onSurfaceVariant else StatusColors.warn,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
