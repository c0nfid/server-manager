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
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.srvmanager.app.Graph
import com.srvmanager.app.crowdsec.CrowdSecAnalytics
import com.srvmanager.app.crowdsec.CrowdSecClient
import com.srvmanager.app.crowdsec.CrowdSecLookupResult
import com.srvmanager.app.crowdsec.CrowdSecPortBindCompat
import com.srvmanager.app.crowdsec.CrowdSecStatus
import com.srvmanager.app.crowdsec.CrowdSecValidation
import com.srvmanager.app.crowdsec.CustomFilterEntry
import com.srvmanager.app.crowdsec.HistoryAlert
import com.srvmanager.app.crowdsec.countryFlag
import com.srvmanager.app.crowdsec.shortScenario
import com.srvmanager.app.ui.common.AppScaffold
import com.srvmanager.app.ui.common.ChipRow
import com.srvmanager.app.ui.common.ConfirmDialog
import com.srvmanager.app.ui.common.ErrorCard
import com.srvmanager.app.ui.common.LabeledValue
import com.srvmanager.app.ui.common.OutputBlock
import com.srvmanager.app.ui.common.SectionCard
import com.srvmanager.app.ui.common.StatusDot
import com.srvmanager.app.ui.common.TextInputDialog
import com.srvmanager.app.ui.tasks.ScopeTaskCard
import com.srvmanager.app.ui.theme.StatusColors

private sealed interface CsDialog {
    data class Ban(val prefillIp: String = "") : CsDialog
    data class Unban(val target: String, val detail: String = "") : CsDialog
    data object WhitelistAdd : CsDialog
    data class WhitelistAddConfirm(val target: String) : CsDialog
    data class WhitelistDel(val target: String) : CsDialog
    data object CollectionAdd : CsDialog
    data class CollectionDel(val name: String) : CsDialog
    data object Profile : CsDialog
    data object Enroll : CsDialog
    data object StopConfirm : CsDialog
    data object NginxDockerSetup : CsDialog
    data object NginxDockerRemove : CsDialog
    data object NewFilter : CsDialog
    data class DeleteFilter(val entry: CustomFilterEntry) : CsDialog
}

private val TABS = listOf("Обзор", "Баны", "Алерты", "Модули")

@Composable
fun CrowdSecScreen(serverId: String, onBack: () -> Unit) {
    val vm: CrowdSecViewModel = viewModel(key = "crowdsec-$serverId") { CrowdSecViewModel(serverId) }
    val state by vm.state.collectAsStateWithLifecycle()
    val server = remember(serverId) { Graph.repo.server(serverId) }
    val busy = state.busy != null
    var dialog by remember { mutableStateOf<CsDialog?>(null) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showMetrics by rememberSaveable { mutableStateOf(false) }

    AppScaffold(
        title = "CrowdSec",
        subtitle = server?.displayName,
        onBack = onBack,
        actions = {
            IconButton(onClick = { vm.refresh() }, enabled = !busy) {
                Icon(Icons.Filled.Refresh, contentDescription = "Обновить")
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (state.loading) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            val status = state.status
            if (status != null && status.installed) {
                TabRow(selectedTabIndex = tab) {
                    TABS.forEachIndexed { idx, title ->
                        val badge = when (idx) {
                            1 -> if (status.decisions.isNotEmpty()) " (${status.decisions.size})" else ""
                            else -> ""
                        }
                        Tab(
                            selected = tab == idx,
                            onClick = { tab = idx },
                            text = { Text("$title$badge", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            }

            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ScopeTaskCard(
                    task = state.task,
                    onDismiss = { vm.dismissTask() },
                    onCancel = { vm.cancelTask() },
                )
                state.error?.let { ErrorCard(it, onRetry = { vm.refresh() }) }

                if (status != null) {
                    if (!status.installed) {
                        CrowdSecInstallCard(status, busy) { hours, escalate, syncPb, longBf, ipv6Range ->
                            vm.install(hours, escalate, syncPb, longBf, ipv6Range)
                        }
                    } else {
                        when (tab) {
                            0 -> OverviewTab(
                                status = status,
                                analytics = state.analytics,
                                days = state.days,
                                analyticsLoading = state.analyticsLoading,
                                busy = busy,
                                onSelectDays = { vm.setDays(it) },
                                onStart = { vm.start() },
                                onStop = { dialog = CsDialog.StopConfirm },
                                onRestart = { vm.restart() },
                                onHubUpdate = { vm.hubUpdate() },
                                onProfile = { dialog = CsDialog.Profile },
                                onEnroll = { dialog = CsDialog.Enroll },
                                onBanIp = { dialog = CsDialog.Ban(it) },
                                onLookupIp = { ip ->
                                    vm.lookupIp(ip)
                                    tab = 1
                                },
                            )
                            1 -> BansAndWhitelistTab(
                                status = status,
                                lookup = state.lookup,
                                lookupBusy = state.lookupBusy,
                                lookupError = state.lookupError,
                                busy = busy,
                                onLookup = { vm.lookupIp(it) },
                                onClearLookup = { vm.clearLookup() },
                                onBan = { dialog = CsDialog.Ban(it) },
                                onUnban = { t, detail -> dialog = CsDialog.Unban(t, detail) },
                                onWhitelistAdd = { dialog = CsDialog.WhitelistAdd },
                                onWhitelistAddDirect = { dialog = CsDialog.WhitelistAddConfirm(it) },
                                onWhitelistDel = { dialog = CsDialog.WhitelistDel(it) },
                            )
                            2 -> AlertsTab(
                                status = status,
                                analytics = state.analytics,
                                showMetrics = showMetrics,
                                busy = busy,
                                onToggleMetrics = { showMetrics = !showMetrics },
                                onBanIp = { dialog = CsDialog.Ban(it) },
                                onWhitelistIp = { dialog = CsDialog.WhitelistAddConfirm(it) },
                                onLookupIp = { ip ->
                                    vm.lookupIp(ip)
                                    tab = 1
                                },
                            )
                            else -> ModulesTab(
                                status = status,
                                busy = busy,
                                onFixDockerBouncer = { vm.fixDockerBouncer() },
                                onOpenNginxSetup = { dialog = CsDialog.NginxDockerSetup },
                                onRemoveNginxAcquis = { dialog = CsDialog.NginxDockerRemove },
                                onToggleNginxPreset = { preset, label, enabled -> vm.setNginxPreset(preset, label, enabled) },
                                onNewFilter = { dialog = CsDialog.NewFilter },
                                onEditFilter = { vm.openFilter(it) },
                                onDeleteFilter = { dialog = CsDialog.DeleteFilter(it) },
                                onToggleLongBf = { vm.setLongBf(it) },
                                onToggleIpv6Range = { vm.setIpv6ToRange(it) },
                                onToggleDockerLogs = { vm.setDockerLogs(it) },
                                onSyncPortBind = { vm.syncPortBind() },
                                onInstallCollection = { vm.installCollection(it) },
                                onAddCustomCollection = { dialog = CsDialog.CollectionAdd },
                                onRemoveCollection = { dialog = CsDialog.CollectionDel(it) },
                            )
                        }
                    }
                }
            }
        }
    }

    when (val d = dialog) {
        is CsDialog.Ban -> BanDialog(
            initialTarget = d.prefillIp,
            onDismiss = { dialog = null },
            onConfirm = { target, dur, reason -> vm.ban(target, dur, reason) },
        )
        is CsDialog.Unban -> ConfirmDialog(
            title = "Снять бан с ${d.target}?",
            text = d.detail.ifBlank { "Адрес ${d.target} будет удалён из активных банов CrowdSec." },
            confirmText = "Разбанить",
            onConfirm = { vm.unban(d.target) },
            onDismiss = { dialog = null },
        )
        CsDialog.WhitelistAdd -> TextInputDialog(
            title = "Добавить в белый список",
            label = "IP или CIDR (например 1.2.3.4 или 10.0.0.0/24)",
            confirmText = "Добавить",
            validate = { if (CrowdSecValidation.isValidTarget(it)) null else "Введите корректный IPv4/IPv6 или CIDR" },
            onConfirm = { vm.whitelistAdd(it) },
            onDismiss = { dialog = null },
        )
        is CsDialog.WhitelistAddConfirm -> ConfirmDialog(
            title = "Добавить ${d.target} в белый список?",
            text = "Адрес ${d.target} будет добавлен в 01-local-whitelist.yaml и перестанет баниться парсерами CrowdSec.",
            confirmText = "Добавить",
            onConfirm = { vm.whitelistAdd(d.target) },
            onDismiss = { dialog = null },
        )
        is CsDialog.WhitelistDel -> ConfirmDialog(
            title = "Удалить из белого списка?",
            text = "Адрес ${d.target} перестанет игнорироваться парсерами CrowdSec.",
            confirmText = "Удалить",
            destructive = true,
            onConfirm = { vm.whitelistRemove(d.target) },
            onDismiss = { dialog = null },
        )
        CsDialog.CollectionAdd -> TextInputDialog(
            title = "Установить коллекцию Hub",
            label = "Имя (например crowdsecurity/nginx)",
            confirmText = "Установить",
            validate = { if (CrowdSecValidation.isValidCollection(it)) null else "Формат: author/name" },
            onConfirm = { vm.installCollection(it) },
            onDismiss = { dialog = null },
        )
        is CsDialog.CollectionDel -> ConfirmDialog(
            title = "Удалить коллекцию ${d.name}?",
            text = "Сценарии и парсеры из этой коллекции будут отключены.",
            confirmText = "Удалить",
            destructive = true,
            onConfirm = { vm.removeCollection(d.name) },
            onDismiss = { dialog = null },
        )
        CsDialog.Profile -> ProfileDialog(
            currentDuration = state.status?.banDuration ?: "24h",
            currentEscalate = state.status?.sshEscalation ?: true,
            onDismiss = { dialog = null },
            onConfirm = { hours, esc -> vm.setProfile(hours, esc) },
        )
        CsDialog.Enroll -> TextInputDialog(
            title = "Подключить CrowdSec Console",
            label = "Ключ с app.crowdsec.net",
            confirmText = "Подключить",
            validate = { if (CrowdSecValidation.isValidEnrollKey(it)) null else "Проверьте ключ (8–128 символов)" },
            onConfirm = { vm.enroll(it) },
            onDismiss = { dialog = null },
        )
        CsDialog.StopConfirm -> ConfirmDialog(
            title = "Остановить CrowdSec?",
            text = "Блокировка атак и правила bouncer будут приостановлены до повторного запуска.",
            confirmText = "Остановить",
            destructive = true,
            onConfirm = { vm.stop() },
            onDismiss = { dialog = null },
        )
        CsDialog.NginxDockerSetup -> NginxDockerSetupDialog(
            containers = state.status?.dockerContainers.orEmpty(),
            currentMode = state.status?.nginxDocker?.acquisMode ?: "none",
            currentTarget = state.status?.nginxDocker?.acquisTarget.orEmpty(),
            onDismiss = { dialog = null },
            onConfirm = { mode, target -> vm.setupNginxDocker(mode, target) },
        )
        CsDialog.NginxDockerRemove -> ConfirmDialog(
            title = "Отключить сбор логов Nginx Docker?",
            text = "Файл /etc/crowdsec/acquis.d/20-nginx-docker.yaml будет удалён, а CrowdSec перезагружен.",
            confirmText = "Отключить",
            destructive = true,
            onConfirm = { vm.removeNginxDocker() },
            onDismiss = { dialog = null },
        )
        CsDialog.NewFilter -> NewCustomFilterDialog(
            onDismiss = { dialog = null },
            onCreate = { kind, name, yaml -> vm.openNewFilter(kind, name, yaml) },
        )
        is CsDialog.DeleteFilter -> ConfirmDialog(
            title = "Удалить фильтр ${d.entry.name}?",
            text = "Файл ${d.entry.path} будет удалён, а CrowdSec проверен (crowdsec -t) и перезагружен.",
            confirmText = "Удалить",
            destructive = true,
            onConfirm = { vm.deleteFilter(d.entry) },
            onDismiss = { dialog = null },
        )
        null -> Unit
    }

    state.filterEditor?.let { editor ->
        FilterEditorDialog(
            editor = editor,
            busy = busy,
            onDismiss = { vm.closeFilterEditor() },
            onSave = { kind, name, content -> vm.saveFilter(kind, name, content) },
        )
    }
}

@Composable
private fun OverviewTab(
    status: CrowdSecStatus,
    analytics: CrowdSecAnalytics?,
    days: Int,
    analyticsLoading: Boolean,
    busy: Boolean,
    onSelectDays: (Int) -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRestart: () -> Unit,
    onHubUpdate: () -> Unit,
    onProfile: () -> Unit,
    onEnroll: () -> Unit,
    onBanIp: (String) -> Unit,
    onLookupIp: (String) -> Unit,
) {
    CrowdSecOverviewCard(status, busy, onStart, onStop, onRestart, onHubUpdate, onProfile, onEnroll)

    if (analytics != null) {
        if (analytics.nftDrops.totalProcessedPkts > 0 || analytics.nftDrops.totalDroppedPkts > 0) {
            NftDropsCard(analytics.nftDrops)
        }

        SectionCard(title = "Аналитика атак (crowdsec.db)", icon = Icons.Filled.BarChart) {
            ChipRow {
                listOf(1 to "24 часа", 7 to "7 дней", 30 to "30 дней").forEach { (d, label) ->
                    FilterChip(
                        selected = days == d,
                        onClick = { onSelectDays(d) },
                        label = { Text(label) },
                        enabled = !analyticsLoading,
                    )
                }
            }
            if (analyticsLoading) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MetricTile("Алертов", analytics.totalAlerts.toString(), "за ${if (days == 1) "24ч" else "${days}д"}", MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                MetricTile("Уникальных IP", analytics.uniqueIps.toString(), "атакующих", StatusColors.warn, Modifier.weight(1f))
                MetricTile("Локальных банов", status.decisions.size.toString(), "активно", StatusColors.bad, Modifier.weight(1f))
            }
            Spacer(Modifier.height(10.dp))
            AttackBarChart(analytics.timeline)
        }

        if (analytics.topScenarios.isNotEmpty()) {
            SectionCard(title = "Топ сценариев", icon = Icons.Filled.Warning) {
                BreakdownBars(
                    entries = analytics.topScenarios,
                    labelFormatter = { shortScenario(it) },
                    barColor = MaterialTheme.colorScheme.primary,
                )
            }
        }

        if (analytics.topCountries.isNotEmpty()) {
            SectionCard(title = "Топ стран", icon = Icons.Filled.Public) {
                BreakdownBars(
                    entries = analytics.topCountries,
                    labelFormatter = { code ->
                        val f = countryFlag(code)
                        if (f.isNotEmpty()) "$f  $code" else code
                    },
                    barColor = StatusColors.warn,
                )
            }
        }

        if (analytics.topIps.isNotEmpty()) {
            SectionCard(title = "Топ атакующих IP", icon = Icons.Filled.Block) {
                analytics.topIps.forEachIndexed { idx, entry ->
                    if (idx > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).clickable { onLookupIp(entry.ip) }) {
                            val flag = countryFlag(entry.country)
                            Text(
                                "${if (flag.isNotEmpty()) "$flag " else ""}${entry.ip}  (${entry.count})",
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                shortScenario(entry.lastScenario) +
                                    if (entry.asName.isNotBlank()) " · ${entry.asName}" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = { onBanIp(entry.ip) }, enabled = !busy) { Text("Бан") }
                    }
                }
            }
        }
    }
}

@Composable
private fun BansAndWhitelistTab(
    status: CrowdSecStatus,
    lookup: CrowdSecLookupResult?,
    lookupBusy: Boolean,
    lookupError: String?,
    busy: Boolean,
    onLookup: (String) -> Unit,
    onClearLookup: () -> Unit,
    onBan: (String) -> Unit,
    onUnban: (String, String) -> Unit,
    onWhitelistAdd: () -> Unit,
    onWhitelistAddDirect: (String) -> Unit,
    onWhitelistDel: (String) -> Unit,
) {
    var searchIp by rememberSaveable { mutableStateOf("") }
    var filterQuery by rememberSaveable { mutableStateOf("") }
    val validSearch = CrowdSecValidation.isValidTarget(searchIp)

    SectionCard(title = "Проверка IP (локально + CAPI ~${status.capiDecisions})", icon = Icons.Filled.Search) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = searchIp,
                onValueChange = { searchIp = it.trim() },
                label = { Text("IP или CIDR") },
                singleLine = true,
                isError = searchIp.isNotEmpty() && !validSearch,
                modifier = Modifier.weight(1f),
            )
            Button(
                onClick = { onLookup(searchIp) },
                enabled = !lookupBusy && validSearch,
            ) {
                if (lookupBusy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                else Text("Найти")
            }
        }
        if (lookupError != null) {
            Spacer(Modifier.height(6.dp))
            Text(lookupError, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
        if (lookup != null) {
            Spacer(Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(lookup.target, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                IconButton(onClick = onClearLookup) { Icon(Icons.Filled.Close, contentDescription = "Закрыть") }
            }
            if (lookup.decisions.isEmpty()) {
                Text("Не найден в активных банах (ни локально, ни в CAPI).", style = MaterialTheme.typography.bodySmall, color = StatusColors.ok)
            } else {
                lookup.decisions.forEach { d ->
                    Text(
                        "БАН (${d.source}): ${shortScenario(d.reason)} · осталось ${d.expiration}",
                        style = MaterialTheme.typography.bodySmall,
                        color = StatusColors.bad,
                    )
                }
            }
            if (lookup.inLocalWhitelist || lookup.inPortBindWhitelist) {
                Text(
                    "В белом списке: " + listOfNotNull(
                        if (lookup.inLocalWhitelist) "локальный" else null,
                        if (lookup.inPortBindWhitelist) "PortBind" else null,
                    ).joinToString(", "),
                    style = MaterialTheme.typography.bodySmall,
                    color = StatusColors.ok,
                )
            }
            if (lookup.alerts.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("История алертов (${lookup.alerts.size}):", style = MaterialTheme.typography.labelMedium)
                lookup.alerts.take(5).forEach { a ->
                    Text(
                        "${a.createdAt} · ${shortScenario(a.scenario)} (${a.events} соб.)",
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            ChipRow {
                if (lookup.decisions.isNotEmpty()) {
                    OutlinedButton(onClick = { onUnban(lookup.target, "Снять активный бан с ${lookup.target}?") }, enabled = !busy) {
                        Text("Разбанить")
                    }
                } else {
                    OutlinedButton(onClick = { onBan(lookup.target) }, enabled = !busy) { Text("Забанить") }
                }
                if (!lookup.inLocalWhitelist) {
                    OutlinedButton(onClick = { onWhitelistAddDirect(lookup.target) }, enabled = !busy) { Text("В белый список") }
                }
            }
        }
    }

    val filteredDecisions = remember(status.decisions, filterQuery) {
        val q = filterQuery.trim()
        if (q.isEmpty()) status.decisions else status.decisions.filter { d ->
            d.target.contains(q, ignoreCase = true) ||
                d.reason.contains(q, ignoreCase = true) ||
                d.country.contains(q, ignoreCase = true) ||
                d.autonomousSystem.contains(q, ignoreCase = true)
        }
    }

    SectionCard(
        title = "Активные локальные баны (${status.decisions.size})",
        icon = Icons.Filled.Block,
        trailing = {
            TextButton(onClick = { onBan("") }, enabled = !busy) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Забанить")
            }
        },
    ) {
        if (status.decisions.size > 5) {
            OutlinedTextField(
                value = filterQuery,
                onValueChange = { filterQuery = it },
                placeholder = { Text("Фильтр по IP, стране, сценарию") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
        }
        if (filteredDecisions.isEmpty()) {
            Text(
                if (status.decisions.isEmpty()) "Локальных банов сейчас нет (Community Blocklist активен отдельно)." else "Ничего не найдено.",
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            filteredDecisions.forEachIndexed { idx, d ->
                if (idx > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        val flag = countryFlag(d.country)
                        Text(
                            "${if (flag.isNotEmpty()) "$flag " else ""}${d.target}",
                            fontFamily = FontFamily.Monospace,
                        )
                        Text(
                            "${shortScenario(d.reason)} · осталось ${d.expiration}" +
                                if (d.country.isNotBlank()) " · ${d.country}" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(
                        onClick = { onUnban(d.target, "Причина: ${d.reason} (осталось ${d.expiration}).") },
                        enabled = !busy,
                    ) {
                        Icon(Icons.Filled.Delete, contentDescription = "Разбанить")
                    }
                }
            }
        }
    }

    WhitelistCard(
        localList = status.whitelistLocal,
        portBindList = status.whitelistPortBind,
        busy = busy,
        onAdd = onWhitelistAdd,
        onDelete = onWhitelistDel,
    )
}

@Composable
private fun AlertsTab(
    status: CrowdSecStatus,
    analytics: CrowdSecAnalytics?,
    showMetrics: Boolean,
    busy: Boolean,
    onToggleMetrics: () -> Unit,
    onBanIp: (String) -> Unit,
    onWhitelistIp: (String) -> Unit,
    onLookupIp: (String) -> Unit,
) {
    val allAlerts: List<HistoryAlert> = remember(analytics, status.alerts) {
        val fromDb = analytics?.history.orEmpty()
        if (fromDb.isNotEmpty()) {
            fromDb
        } else {
            status.alerts.map { a ->
                HistoryAlert(
                    id = a.id,
                    createdAt = a.createdAt,
                    ip = a.value,
                    scenario = a.reason,
                    country = a.country,
                    events = 0,
                    decisionsCount = if (a.decisions.isNotBlank()) 1 else 0,
                    asName = "",
                )
            }
        }
    }

    var query by rememberSaveable { mutableStateOf("") }
    var selectedScenario by rememberSaveable { mutableStateOf("") }
    var selectedCountry by rememberSaveable { mutableStateOf("") }

    val scenarios = remember(allAlerts) { allAlerts.map { it.scenario }.distinct().take(8) }
    val countries = remember(allAlerts) { allAlerts.map { it.country }.filter { it.isNotBlank() }.distinct().take(10) }

    val filtered = remember(allAlerts, query, selectedScenario, selectedCountry) {
        val q = query.trim()
        allAlerts.filter { a ->
            (selectedScenario.isEmpty() || a.scenario == selectedScenario) &&
                (selectedCountry.isEmpty() || a.country == selectedCountry) &&
                (q.isEmpty() || a.ip.contains(q, ignoreCase = true) || a.scenario.contains(q, ignoreCase = true) || a.asName.contains(q, ignoreCase = true))
        }
    }

    SectionCard(
        title = "История алертов (${filtered.size}/${allAlerts.size})",
        icon = Icons.Filled.Warning,
        trailing = {
            if (status.metrics.isNotBlank()) {
                TextButton(onClick = onToggleMetrics) { Text(if (showMetrics) "Скрыть метрики" else "Метрики") }
            }
        },
    ) {
        if (showMetrics && status.metrics.isNotBlank()) {
            OutputBlock(status.metrics)
            Spacer(Modifier.height(8.dp))
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Поиск по IP, сценарию, провайдеру") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        if (scenarios.size > 1) {
            Spacer(Modifier.height(6.dp))
            ChipRow {
                FilterChip(selected = selectedScenario.isEmpty(), onClick = { selectedScenario = "" }, label = { Text("Все сценарии") })
                scenarios.forEach { sc ->
                    FilterChip(
                        selected = selectedScenario == sc,
                        onClick = { selectedScenario = if (selectedScenario == sc) "" else sc },
                        label = { Text(shortScenario(sc)) },
                    )
                }
            }
        }
        if (countries.size > 1) {
            Spacer(Modifier.height(4.dp))
            ChipRow {
                FilterChip(selected = selectedCountry.isEmpty(), onClick = { selectedCountry = "" }, label = { Text("Все страны") })
                countries.forEach { cc ->
                    val flag = countryFlag(cc)
                    FilterChip(
                        selected = selectedCountry == cc,
                        onClick = { selectedCountry = if (selectedCountry == cc) "" else cc },
                        label = { Text(if (flag.isNotEmpty()) "$flag $cc" else cc) },
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        if (filtered.isEmpty()) {
            Text("Подходящих алертов нет.", style = MaterialTheme.typography.bodyMedium)
        } else {
            filtered.take(60).forEachIndexed { idx, a ->
                if (idx > 0) HorizontalDivider(Modifier.padding(vertical = 6.dp))
                val validIp = CrowdSecValidation.isValidTarget(a.ip)
                Column(Modifier.fillMaxWidth().clickable(enabled = validIp) { onLookupIp(a.ip) }) {
                    val flag = countryFlag(a.country)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${if (flag.isNotEmpty()) "$flag " else ""}${a.ip}",
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            if (a.decisionsCount > 0) "бан" else "алерт",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (a.decisionsCount > 0) StatusColors.bad else StatusColors.warn,
                        )
                    }
                    Text(
                        "${shortScenario(a.scenario)} · ${a.createdAt}" +
                            if (a.events > 0) " · ${a.events} соб." else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (a.asName.isNotBlank()) {
                        Text(
                            a.asName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (validIp) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { onBanIp(a.ip) }, enabled = !busy) { Text("Забанить") }
                            TextButton(onClick = { onWhitelistIp(a.ip) }, enabled = !busy) { Text("В белый список") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModulesTab(
    status: CrowdSecStatus,
    busy: Boolean,
    onFixDockerBouncer: () -> Unit,
    onOpenNginxSetup: () -> Unit,
    onRemoveNginxAcquis: () -> Unit,
    onToggleNginxPreset: (String, String, Boolean) -> Unit,
    onNewFilter: () -> Unit,
    onEditFilter: (CustomFilterEntry) -> Unit,
    onDeleteFilter: (CustomFilterEntry) -> Unit,
    onToggleLongBf: (Boolean) -> Unit,
    onToggleIpv6Range: (Boolean) -> Unit,
    onToggleDockerLogs: (Boolean) -> Unit,
    onSyncPortBind: () -> Unit,
    onInstallCollection: (String) -> Unit,
    onAddCustomCollection: () -> Unit,
    onRemoveCollection: (String) -> Unit,
) {
    NginxDockerCard(
        status = status,
        busy = busy,
        onFixDockerBouncer = onFixDockerBouncer,
        onOpenNginxSetup = onOpenNginxSetup,
        onRemoveNginxAcquis = onRemoveNginxAcquis,
        onTogglePreset = onToggleNginxPreset,
    )
    CustomFiltersCard(
        filters = status.customFilters,
        busy = busy,
        onNewFilter = onNewFilter,
        onEditFilter = onEditFilter,
        onDeleteFilter = onDeleteFilter,
    )
    ExtendedModulesCard(status, busy, onToggleLongBf, onToggleIpv6Range, onToggleDockerLogs)
    PortBindCompatCard(status.portBind, busy, onSync = onSyncPortBind)
    CollectionsCard(status, busy, onInstallCollection, onAddCustomCollection, onRemoveCollection)
}

@Composable
private fun CrowdSecInstallCard(
    status: CrowdSecStatus,
    busy: Boolean,
    onInstall: (Int, Boolean, Boolean, Boolean, Boolean) -> Unit,
) {
    var banHours by rememberSaveable { mutableIntStateOf(24) }
    var escalate by rememberSaveable { mutableStateOf(true) }
    var longBf by rememberSaveable { mutableStateOf(true) }
    var ipv6Range by rememberSaveable { mutableStateOf(true) }
    var syncPortBind by rememberSaveable { mutableStateOf(true) }
    val installing = busy || status.installingOnServer

    SectionCard(
        title = if (installing) "Идёт установка CrowdSec…" else "CrowdSec не установлен",
        icon = Icons.Filled.Shield,
    ) {
        if (installing) {
            Text(
                if (busy) {
                    "Установка выполняется в фоне — следите за живым выводом в карточке выше. Вы можете уйти с экрана и вернуться позже."
                } else {
                    "На сервере уже обнаружен запущенный процесс установки CrowdSec (apt/dpkg/install.crowdsec.net). Дождитесь завершения и нажмите «Обновить»."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = StatusColors.warn,
            )
            Spacer(Modifier.height(8.dp))
        }
        Text(
            "CrowdSec анализирует логи (SSH, веб-серверы и др.) и блокирует атакующих через " +
                (if (status.hasNft) "nftables (crowdsec-firewall-bouncer-nftables)" else "iptables") +
                ", а также синхронизирует Community Blocklist (~15 000+ вредоносных IP).",
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(10.dp))
        Text("Базовая длительность бана", style = MaterialTheme.typography.labelMedium)
        Spacer(Modifier.height(4.dp))
        ChipRow {
            listOf(4 to "4ч", 24 to "24ч", 72 to "72ч", 168 to "7д").forEach { (h, label) ->
                FilterChip(selected = banHours == h, onClick = { banHours = h }, label = { Text(label) }, enabled = !installing)
            }
        }
        Row(
            Modifier.fillMaxWidth().clickable(enabled = !installing) { escalate = !escalate },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = escalate, onCheckedChange = { escalate = it }, enabled = !installing)
            Text("Эскалация SSH-бана (включая медленный ssh-time-based-bf)", style = MaterialTheme.typography.bodyMedium)
        }
        Row(
            Modifier.fillMaxWidth().clickable(enabled = !installing) { longBf = !longBf },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = longBf, onCheckedChange = { longBf = it }, enabled = !installing)
            Text("Сверхдолгий SSH-брутфорс (6 ошибок / 24–30ч, сброс при входе)", style = MaterialTheme.typography.bodyMedium)
        }
        Row(
            Modifier.fillMaxWidth().clickable(enabled = !installing) { ipv6Range = !ipv6Range },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = ipv6Range, onCheckedChange = { ipv6Range = it }, enabled = !installing)
            Text("Банить IPv6-подсеть /64 целиком (ipv6_to_range)", style = MaterialTheme.typography.bodyMedium)
        }
        Row(
            Modifier.fillMaxWidth().clickable(enabled = !installing) { syncPortBind = !syncPortBind },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = syncPortBind, onCheckedChange = { syncPortBind = it }, enabled = !installing)
            Text("Согласовать с PortBind / PortBind6 (forward + whitelist целей)", style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { onInstall(banHours, escalate, syncPortBind, longBf, ipv6Range) },
            enabled = !installing && status.packageManager != null,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (installing) "Установка уже выполняется…" else "Установить CrowdSec + Bouncer") }
        if (status.packageManager == null) {
            Spacer(Modifier.height(4.dp))
            Text(
                "Поддерживаются Debian/Ubuntu (apt) и RHEL/Alma/Rocky/Fedora (dnf/yum).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun ExtendedModulesCard(
    status: CrowdSecStatus,
    busy: Boolean,
    onToggleLongBf: (Boolean) -> Unit,
    onToggleIpv6Range: (Boolean) -> Unit,
    onToggleDockerLogs: (Boolean) -> Unit,
) {
    SectionCard(title = "Расширенные модули защиты", icon = Icons.Filled.Tune) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("Сверхдолгий SSH-брутфорс (local/ssh-long-bf)", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Бан после 6 ошибок за 24–30ч (автосброс при успешном входе; разбан доступен вручную)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = status.longBfEnabled, onCheckedChange = onToggleLongBf, enabled = !busy)
        }
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("Бан IPv6-подсети /64 (ipv6_to_range)", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Защита от перебора адресов внутри одной IPv6 /64 подсети",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = status.ipv6ToRangeEnabled, onCheckedChange = onToggleIpv6Range, enabled = !busy)
        }
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("Парсер логов Docker (docker-logs)", style = MaterialTheme.typography.bodyMedium)
                Text(
                    "Позволяет CrowdSec анализировать логи контейнеров Docker",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = status.dockerLogsEnabled, onCheckedChange = onToggleDockerLogs, enabled = !busy)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "Примечание: коллекция sshd-impossible-travel работает в режиме «только алерт» (без автобана при смене VPN).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CrowdSecOverviewCard(
    status: CrowdSecStatus,
    busy: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onRestart: () -> Unit,
    onHubUpdate: () -> Unit,
    onProfile: () -> Unit,
    onEnroll: () -> Unit,
) {
    SectionCard(title = "Состояние CrowdSec", icon = Icons.Filled.Shield) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(if (status.running && status.bouncerRunning) StatusColors.ok else if (status.running) StatusColors.warn else StatusColors.bad)
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    status.running && status.bouncerRunning -> "Движок и Firewall Bouncer активны"
                    status.running -> "Движок работает, но Firewall Bouncer не активен (${status.bouncerService})"
                    else -> "CrowdSec остановлен (${status.engineState})"
                },
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        Spacer(Modifier.height(8.dp))
        if (status.version.isNotBlank()) LabeledValue("Версия", status.version.substringBefore("-debian").substringBefore("-linux"), monospace = true)
        LabeledValue("Bouncer", "${status.bouncerService} (${status.portBind.bouncerMode.ifEmpty { "—" }})")
        LabeledValue("CAPI", if (status.capiOk) "подключён · ~${status.capiDecisions} IP в блоклисте" else "нет связи")
        LabeledValue(
            "Профиль бана",
            status.banDuration + if (status.sshEscalation) " · SSH эскалация вкл" else " · фиксированный",
        )
        Spacer(Modifier.height(8.dp))
        ChipRow {
            if (status.running) {
                OutlinedButton(onClick = onRestart, enabled = !busy) { Text("Перезапустить") }
                OutlinedButton(onClick = onStop, enabled = !busy) { Text("Остановить") }
            } else {
                Button(onClick = onStart, enabled = !busy) { Text("Запустить") }
            }
            OutlinedButton(onClick = onHubUpdate, enabled = !busy) { Text("Обновить Hub") }
            OutlinedButton(onClick = onProfile, enabled = !busy) {
                Icon(Icons.Filled.Tune, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Профиль бана")
            }
            OutlinedButton(onClick = onEnroll, enabled = !busy) {
                Icon(Icons.Filled.Link, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Console")
            }
        }
    }
}

@Composable
private fun PortBindCompatCard(
    compat: CrowdSecPortBindCompat,
    busy: Boolean,
    onSync: () -> Unit,
) {
    SectionCard(title = "Согласование с PortBind / PortBind6", icon = Icons.Filled.Router) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(if (compat.coordinated) StatusColors.ok else StatusColors.warn)
            Spacer(Modifier.width(8.dp))
            Text(
                if (compat.coordinated) {
                    "CrowdSec и PortBind согласованы"
                } else {
                    "Требуется согласование с PortBind / PortBind6"
                },
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        Spacer(Modifier.height(6.dp))
        LabeledValue(
            "PortBind IPv4",
            if (compat.pb4Version.isNotEmpty()) "v${compat.pb4Version} · правил: ${compat.pb4Rules}" else "не установлен",
        )
        LabeledValue(
            "PortBind6 IPv6",
            if (compat.pb6Version.isNotEmpty()) "v${compat.pb6Version} · юнитов: ${compat.pb6Rules}" else "не установлен",
        )
        LabeledValue(
            "Таблицы nft",
            buildList {
                if (compat.nftPortBind) add("ip portbind")
                if (compat.nftCrowdSec) add("ip crowdsec")
                if (compat.nftCrowdSec6) add("ip6 crowdsec6")
            }.joinToString(", ").ifEmpty { "—" },
            monospace = true,
        )
        LabeledValue(
            "Хуки bouncer",
            "${compat.bouncerMode.ifEmpty { "—" }} · input=${if (compat.hookInput) "да" else "нет"}, forward=${if (compat.hookForward) "да" else "нет"}",
        )
        LabeledValue(
            "Автосинхронизация",
            if (compat.syncHook) "установлена (02-portbind-whitelist.yaml)" else "не настроена",
        )
        if (compat.serviceAfterOk != "na") {
            LabeledValue(
                "Порядок systemd",
                if (compat.serviceAfterOk == "yes") "portbind после bouncer" else "не задан After=crowdsec-firewall-bouncer",
            )
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onSync, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Sync, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Согласовать с PortBind / PortBind6")
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "Включает хук forward в nftables-баунсере, выравнивает порядок запуска systemd и добавляет " +
                "целевые IP всех правил PortBind (v1.x) и PortBind6 (socat/realm) в белый список CrowdSec, " +
                "чтобы ответы выходных нод не блокировались.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WhitelistCard(
    localList: List<String>,
    portBindList: List<String>,
    busy: Boolean,
    onAdd: () -> Unit,
    onDelete: (String) -> Unit,
) {
    SectionCard(
        title = "Белый список",
        icon = Icons.Filled.VerifiedUser,
        trailing = {
            TextButton(onClick = onAdd, enabled = !busy) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Добавить")
            }
        },
    ) {
        if (localList.isEmpty() && portBindList.isEmpty()) {
            Text("Пользовательский белый список пуст (приватные RFC1918 уже в crowdsecurity/whitelists).", style = MaterialTheme.typography.bodyMedium)
        }
        localList.forEach { ip ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(ip, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                IconButton(onClick = { onDelete(ip) }, enabled = !busy) {
                    Icon(Icons.Filled.Delete, contentDescription = "Удалить")
                }
            }
        }
        if (portBindList.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text(
                "Автосинхронизация PortBind/сервер (02-portbind-whitelist.yaml):",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                portBindList.joinToString(", "),
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun CollectionsCard(
    status: CrowdSecStatus,
    busy: Boolean,
    onInstall: (String) -> Unit,
    onAddCustom: () -> Unit,
    onRemove: (String) -> Unit,
) {
    val installedNames = remember(status.collections) { status.collections.map { it.name }.toSet() }
    val missingPopular = remember(installedNames) { CrowdSecClient.POPULAR_COLLECTIONS.filterNot { it in installedNames } }

    SectionCard(
        title = "Коллекции (${status.collections.size})",
        icon = Icons.Filled.Extension,
        trailing = {
            TextButton(onClick = onAddCustom, enabled = !busy) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Другая")
            }
        },
    ) {
        status.collections.forEach { c ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("${c.name} (${c.version})", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                    if (c.description.isNotBlank()) {
                        Text(c.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                IconButton(onClick = { onRemove(c.name) }, enabled = !busy) {
                    Icon(Icons.Filled.Delete, contentDescription = "Удалить")
                }
            }
        }
        if (missingPopular.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("Быстрая установка:", style = MaterialTheme.typography.labelMedium)
            Spacer(Modifier.height(4.dp))
            ChipRow {
                missingPopular.forEach { col ->
                    OutlinedButton(onClick = { onInstall(col) }, enabled = !busy) {
                        Text(col.removePrefix("crowdsecurity/"))
                    }
                }
            }
        }
    }
}

@Composable
fun BanDialog(
    initialTarget: String = "",
    title: String = "Забанить IP / подсеть",
    confirmLabel: String = "Забанить",
    onDismiss: () -> Unit,
    onConfirm: (String, String, String) -> Unit,
) {
    var target by remember(initialTarget) { mutableStateOf(initialTarget) }
    var duration by remember { mutableStateOf("24h") }
    var reason by remember { mutableStateOf("") }
    val validTarget = CrowdSecValidation.isValidTarget(target)
    val validDuration = CrowdSecValidation.isValidDuration(duration)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = target,
                    onValueChange = { target = it.trim() },
                    label = { Text("IP или CIDR") },
                    singleLine = true,
                    isError = target.isNotEmpty() && !validTarget,
                )
                ChipRow {
                    listOf("4h", "24h", "72h", "168h").forEach { d ->
                        FilterChip(selected = duration == d, onClick = { duration = d }, label = { Text(d) })
                    }
                }
                OutlinedTextField(
                    value = duration,
                    onValueChange = { duration = it.trim() },
                    label = { Text("Срок (например 24h, 7d)") },
                    singleLine = true,
                    isError = duration.isNotEmpty() && !validDuration,
                )
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text("Причина (необязательно)") },
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = validTarget && validDuration,
                onClick = {
                    onDismiss()
                    onConfirm(target.trim(), duration.trim(), reason.trim())
                },
            ) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun ProfileDialog(
    currentDuration: String,
    currentEscalate: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Int, Boolean) -> Unit,
) {
    val initialHours = remember(currentDuration) {
        Regex("^(\\d+)h$").find(currentDuration)?.groupValues?.get(1)?.toIntOrNull() ?: 24
    }
    var hours by remember { mutableIntStateOf(initialHours) }
    var escalate by remember { mutableStateOf(currentEscalate) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Профиль бана CrowdSec") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Базовый срок бана", style = MaterialTheme.typography.labelMedium)
                ChipRow {
                    listOf(4 to "4ч", 12 to "12ч", 24 to "24ч", 72 to "72ч", 168 to "7д").forEach { (h, lbl) ->
                        FilterChip(selected = hours == h, onClick = { hours = h }, label = { Text(lbl) })
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clickable { escalate = !escalate },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = escalate, onCheckedChange = { escalate = it })
                    Text(
                        "Прогрессивная эскалация (SSH: ${hours}ч → ${hours * 3}ч → ${hours * 7}ч → до 30д, включая ssh-time-based-bf и local/ssh-long-bf)",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm(hours, escalate)
            }) { Text("Применить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
