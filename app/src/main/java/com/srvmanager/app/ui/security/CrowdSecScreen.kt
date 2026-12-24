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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.srvmanager.app.Graph
import com.srvmanager.app.crowdsec.CrowdSecClient
import com.srvmanager.app.crowdsec.CrowdSecDecision
import com.srvmanager.app.crowdsec.CrowdSecPortBindCompat
import com.srvmanager.app.crowdsec.CrowdSecStatus
import com.srvmanager.app.crowdsec.CrowdSecValidation
import com.srvmanager.app.ui.common.AppScaffold
import com.srvmanager.app.ui.common.ChipRow
import com.srvmanager.app.ui.common.ConfirmDialog
import com.srvmanager.app.ui.common.ErrorCard
import com.srvmanager.app.ui.common.LabeledValue
import com.srvmanager.app.ui.common.OutputBlock
import com.srvmanager.app.ui.common.SectionCard
import com.srvmanager.app.ui.common.StatusDot
import com.srvmanager.app.ui.common.StepsCard
import com.srvmanager.app.ui.common.TextInputDialog
import com.srvmanager.app.ui.theme.StatusColors

private sealed interface CsDialog {
    data object Ban : CsDialog
    data class Unban(val decision: CrowdSecDecision) : CsDialog
    data object WhitelistAdd : CsDialog
    data class WhitelistDel(val target: String) : CsDialog
    data object CollectionAdd : CsDialog
    data class CollectionDel(val name: String) : CsDialog
    data object Profile : CsDialog
    data object Enroll : CsDialog
    data object StopConfirm : CsDialog
}

@Composable
fun CrowdSecScreen(serverId: String, onBack: () -> Unit) {
    val vm: CrowdSecViewModel = viewModel(key = "crowdsec-$serverId") { CrowdSecViewModel(serverId) }
    val state by vm.state.collectAsStateWithLifecycle()
    val server = remember(serverId) { Graph.repo.server(serverId) }
    val busy = state.busy != null
    var dialog by remember { mutableStateOf<CsDialog?>(null) }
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
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.loading || busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                state.busy?.let { Text("Выполняется: $it", style = MaterialTheme.typography.bodySmall) }
            }
            state.error?.let { ErrorCard(it, onRetry = { vm.refresh() }) }
            if (state.steps.isNotEmpty()) StepsCard(state.steps, title = "Последняя операция")

            val status = state.status
            if (status != null) {
                if (!status.installed) {
                    CrowdSecInstallCard(status, busy) { hours, escalate, syncPb, longBf, ipv6Range ->
                        vm.install(hours, escalate, syncPb, longBf, ipv6Range)
                    }
                } else {
                    CrowdSecOverviewCard(
                        status = status,
                        busy = busy,
                        onStart = { vm.start() },
                        onStop = { dialog = CsDialog.StopConfirm },
                        onRestart = { vm.restart() },
                        onHubUpdate = { vm.hubUpdate() },
                        onProfile = { dialog = CsDialog.Profile },
                        onEnroll = { dialog = CsDialog.Enroll },
                    )
                    ExtendedModulesCard(
                        status = status,
                        busy = busy,
                        onToggleLongBf = { vm.setLongBf(it) },
                        onToggleIpv6Range = { vm.setIpv6ToRange(it) },
                        onToggleDockerLogs = { vm.setDockerLogs(it) },
                    )
                    PortBindCompatCard(status.portBind, busy, onSync = { vm.syncPortBind() })
                    DecisionsCard(
                        decisions = status.decisions,
                        busy = busy,
                        onBan = { dialog = CsDialog.Ban },
                        onUnban = { dialog = CsDialog.Unban(it) },
                    )
                    WhitelistCard(
                        localList = status.whitelistLocal,
                        portBindList = status.whitelistPortBind,
                        busy = busy,
                        onAdd = { dialog = CsDialog.WhitelistAdd },
                        onDelete = { dialog = CsDialog.WhitelistDel(it) },
                    )
                    CollectionsCard(
                        status = status,
                        busy = busy,
                        onInstall = { vm.installCollection(it) },
                        onAddCustom = { dialog = CsDialog.CollectionAdd },
                        onRemove = { dialog = CsDialog.CollectionDel(it) },
                    )
                    AlertsAndMetricsCard(
                        status = status,
                        showMetrics = showMetrics,
                        onToggleMetrics = { showMetrics = !showMetrics },
                    )
                }
            }
        }
    }

    when (val d = dialog) {
        CsDialog.Ban -> BanDialog(
            onDismiss = { dialog = null },
            onConfirm = { target, dur, reason -> vm.ban(target, dur, reason) },
        )
        is CsDialog.Unban -> ConfirmDialog(
            title = "Снять бан с ${d.decision.target}?",
            text = "Причина бана: ${d.decision.reason} (осталось ${d.decision.expiration}).",
            confirmText = "Разбанить",
            onConfirm = { vm.unban(d.decision.target) },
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
        null -> Unit
    }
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

    SectionCard(title = "CrowdSec не установлен", icon = Icons.Filled.Shield) {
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
                FilterChip(selected = banHours == h, onClick = { banHours = h }, label = { Text(label) })
            }
        }
        Row(
            Modifier.fillMaxWidth().clickable { escalate = !escalate },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = escalate, onCheckedChange = { escalate = it })
            Text("Эскалация SSH-бана (включая медленный ssh-time-based-bf)", style = MaterialTheme.typography.bodyMedium)
        }
        Row(
            Modifier.fillMaxWidth().clickable { longBf = !longBf },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = longBf, onCheckedChange = { longBf = it })
            Text("Сверхдолгий SSH-брутфорс (6 ошибок / 24–30ч, сброс при входе)", style = MaterialTheme.typography.bodyMedium)
        }
        Row(
            Modifier.fillMaxWidth().clickable { ipv6Range = !ipv6Range },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = ipv6Range, onCheckedChange = { ipv6Range = it })
            Text("Банить IPv6-подсеть /64 целиком (ipv6_to_range)", style = MaterialTheme.typography.bodyMedium)
        }
        Row(
            Modifier.fillMaxWidth().clickable { syncPortBind = !syncPortBind },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = syncPortBind, onCheckedChange = { syncPortBind = it })
            Text("Согласовать с PortBind / PortBind6 (forward + whitelist целей)", style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { onInstall(banHours, escalate, syncPortBind, longBf, ipv6Range) },
            enabled = !busy && status.packageManager != null,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Установить CrowdSec + Bouncer") }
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
private fun DecisionsCard(
    decisions: List<CrowdSecDecision>,
    busy: Boolean,
    onBan: () -> Unit,
    onUnban: (CrowdSecDecision) -> Unit,
) {
    SectionCard(
        title = "Активные локальные баны (${decisions.size})",
        icon = Icons.Filled.Block,
        trailing = {
            TextButton(onClick = onBan, enabled = !busy) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Забанить")
            }
        },
    ) {
        if (decisions.isEmpty()) {
            Text("Локальных банов сейчас нет (Community Blocklist активен отдельно).", style = MaterialTheme.typography.bodyMedium)
        } else {
            decisions.forEachIndexed { idx, d ->
                if (idx > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(d.target, fontFamily = FontFamily.Monospace)
                        Text(
                            "${d.reason} · осталось ${d.expiration}" +
                                (if (d.country.isNotBlank()) " · ${d.country}" else ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { onUnban(d) }, enabled = !busy) {
                        Icon(Icons.Filled.Delete, contentDescription = "Разбанить")
                    }
                }
            }
        }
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
private fun AlertsAndMetricsCard(
    status: CrowdSecStatus,
    showMetrics: Boolean,
    onToggleMetrics: () -> Unit,
) {
    SectionCard(
        title = "Последние алерты (${status.alerts.size})",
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
        if (status.alerts.isEmpty()) {
            Text("Алертов пока нет.", style = MaterialTheme.typography.bodyMedium)
        } else {
            status.alerts.take(10).forEachIndexed { idx, a ->
                if (idx > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Text(
                    "${a.value} · ${a.reason}",
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "${a.createdAt}" +
                        (if (a.country.isNotBlank()) " · ${a.country}" else "") +
                        (if (a.decisions.isNotBlank()) " · ${a.decisions}" else " · без бана"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun BanDialog(onDismiss: () -> Unit, onConfirm: (String, String, String) -> Unit) {
    var target by remember { mutableStateOf("") }
    var duration by remember { mutableStateOf("24h") }
    var reason by remember { mutableStateOf("") }
    val validTarget = CrowdSecValidation.isValidTarget(target)
    val validDuration = CrowdSecValidation.isValidDuration(duration)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Забанить IP / подсеть") },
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
            ) { Text("Забанить") }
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
                        "Прогрессивная эскалация (SSH: ${hours}ч → ${hours * 3}ч → ${hours * 7}ч → до 30д, включая ssh-time-based-bf)",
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
