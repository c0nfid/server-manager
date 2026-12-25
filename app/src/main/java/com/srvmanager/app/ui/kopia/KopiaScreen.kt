package com.srvmanager.app.ui.kopia

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.srvmanager.app.Graph
import com.srvmanager.app.kopia.KopiaCronConfig
import com.srvmanager.app.kopia.KopiaDirEntry
import com.srvmanager.app.kopia.KopiaMaintenanceInfo
import com.srvmanager.app.kopia.KopiaPolicyItem
import com.srvmanager.app.kopia.KopiaProbe
import com.srvmanager.app.kopia.KopiaRepoStatus
import com.srvmanager.app.kopia.KopiaServiceUnit
import com.srvmanager.app.kopia.KopiaSnapshot
import com.srvmanager.app.kopia.KopiaValidation
import com.srvmanager.app.tasks.BgTask
import com.srvmanager.app.ui.common.AppScaffold
import com.srvmanager.app.ui.common.ChipRow
import com.srvmanager.app.ui.common.ConfirmDialog
import com.srvmanager.app.ui.common.ErrorCard
import com.srvmanager.app.ui.common.LabeledValue
import com.srvmanager.app.ui.common.OutputBlock
import com.srvmanager.app.ui.common.SectionCard
import com.srvmanager.app.ui.common.StatusDot
import com.srvmanager.app.ui.common.TextInputDialog
import com.srvmanager.app.ui.common.formatBytes
import com.srvmanager.app.ui.tasks.ScopeTaskCard
import com.srvmanager.app.ui.theme.StatusColors

private data class KopiaConfirm(val title: String, val text: String, val destructive: Boolean, val action: () -> Unit)
private data class RestoreRequest(val title: String, val objId: String, val defaultDest: String)
private data class PolicyEditState(val existing: KopiaPolicyItem?)

@Composable
fun KopiaScreen(serverId: String, onBack: () -> Unit) {
    val vm: KopiaViewModel = viewModel(key = "kopia-$serverId") { KopiaViewModel(serverId) }
    val state by vm.state.collectAsStateWithLifecycle()
    val server = remember(serverId) { Graph.repo.server(serverId) }
    val busy = state.busy != null

    var confirm by remember { mutableStateOf<KopiaConfirm?>(null) }
    var repoDialogCreate by remember { mutableStateOf<Boolean?>(null) }
    var createSnapDialog by remember { mutableStateOf(false) }
    var verifyDialog by remember { mutableStateOf(false) }
    var restoreReq by remember { mutableStateOf<RestoreRequest?>(null) }
    var selectedSnapshot by remember { mutableStateOf<KopiaSnapshot?>(null) }
    var policyDialog by remember { mutableStateOf<PolicyEditState?>(null) }
    var cronDialog by remember { mutableStateOf(false) }
    var customUnitDialog by remember { mutableStateOf(false) }
    var showMaintRaw by remember { mutableStateOf(false) }

    val detail = state.detail
    val browser = state.browser
    BackHandler(enabled = detail != null || browser != null) {
        when {
            detail != null -> vm.closeDetail()
            browser != null -> vm.browserUp()
        }
    }

    val title = when {
        detail != null -> detail.title
        browser != null -> "Файлы снапшота"
        else -> "Kopia"
    }
    val subtitle = when {
        detail != null -> server?.displayName
        browser != null -> browser.currentPath
        else -> server?.displayName
    }

    AppScaffold(
        title = title,
        subtitle = subtitle,
        onBack = {
            when {
                detail != null -> vm.closeDetail()
                browser != null -> vm.browserUp()
                else -> onBack()
            }
        },
        actions = {
            when {
                detail != null -> Unit
                browser != null -> {
                    IconButton(onClick = { vm.reloadBrowser() }, enabled = !browser.loading) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Обновить")
                    }
                }
                else -> {
                    IconButton(onClick = { vm.probe() }, enabled = !busy) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Обновить")
                    }
                }
            }
        },
    ) { padding ->
        when {
            detail != null -> {
                Column(Modifier.fillMaxSize().padding(padding)) {
                    if (detail.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
                        OutputBlock(detail.text ?: "Загрузка…")
                    }
                }
            }
            browser != null -> {
                SnapshotBrowserContent(
                    browser = browser,
                    busy = busy,
                    task = state.task,
                    onDismissTask = { vm.dismissTask() },
                    onCancelTask = { vm.cancelTask() },
                    modifier = Modifier.fillMaxSize().padding(padding),
                    onOpenDir = { vm.openBrowserDir(it) },
                    onRestoreDir = {
                        val node = browser.stack.last()
                        restoreReq = RestoreRequest(
                            title = "Каталог: ${browser.currentPath}",
                            objId = node.objId,
                            defaultDest = "/tmp/kopia-restore",
                        )
                    },
                    onRestoreEntry = { entry ->
                        val full = browser.currentPath.trimEnd('/') + "/" + entry.name
                        restoreReq = RestoreRequest(
                            title = if (entry.isDir) "Каталог: $full" else "Файл: $full",
                            objId = entry.obj,
                            defaultDest = if (entry.isDir) "/tmp/kopia-restore/${entry.name}" else "/tmp/${entry.name}",
                        )
                    },
                    onRetry = { vm.reloadBrowser() },
                )
            }
            else -> {
                LazyColumn(
                    Modifier.fillMaxSize().padding(padding),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (state.probing || state.loading) {
                        item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    }
                    state.task?.let { task ->
                        item {
                            ScopeTaskCard(
                                task = task,
                                onDismiss = { vm.dismissTask() },
                                onCancel = { vm.cancelTask() },
                            )
                        }
                    }
                    if (server != null && !server.isRoot) {
                        item {
                            ChipRow {
                                FilterChip(
                                    selected = !state.useRoot,
                                    onClick = { vm.setUseRoot(false) },
                                    enabled = !busy,
                                    label = { Text("Пользователь (${server.username})") },
                                )
                                FilterChip(
                                    selected = state.useRoot,
                                    onClick = { vm.setUseRoot(true) },
                                    enabled = !busy,
                                    label = { Text("От root") },
                                )
                            }
                        }
                    }
                    state.probeError?.let { e -> item { ErrorCard(e, onRetry = { vm.probe() }) } }

                    val probe = state.probe
                    if (probe != null && !probe.installed) {
                        item {
                            SectionCard(title = "Kopia не установлена", icon = Icons.Filled.Archive) {
                                Text(
                                    "На сервере не найдена команда kopia. Приложение может скачать и установить " +
                                        "официальный бинарный релиз с GitHub (с проверкой SHA-256) в /usr/local/bin/kopia.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Spacer(Modifier.height(8.dp))
                                Button(
                                    onClick = {
                                        confirm = KopiaConfirm(
                                            "Установить Kopia?",
                                            "Будет скачан последний официальный релиз Kopia для архитектуры сервера " +
                                                "и установлен в /usr/local/bin/kopia (потребуются права root).",
                                            false,
                                        ) { vm.installKopia() }
                                    },
                                    enabled = !busy,
                                ) { Text("Установить Kopia") }
                            }
                        }
                    }

                    if (probe != null && probe.installed) {
                        item {
                            ChipRow {
                                KopiaViewModel.Tab.entries.forEach { tab ->
                                    FilterChip(
                                        selected = state.tab == tab,
                                        onClick = { vm.setTab(tab) },
                                        label = { Text(tab.title) },
                                    )
                                }
                            }
                        }

                        state.error?.let { e -> item { ErrorCard(e, onRetry = { vm.refresh() }) } }

                        when (state.tab) {
                            KopiaViewModel.Tab.OVERVIEW -> {
                                if (!probe.repoConnected) {
                                    item {
                                        DisconnectedRepoCard(
                                            probe = probe,
                                            busy = busy,
                                            onConnect = { repoDialogCreate = false },
                                            onCreate = { repoDialogCreate = true },
                                        )
                                    }
                                } else {
                                    item {
                                        RepoStatusCard(
                                            probe = probe,
                                            status = probe.repoStatus,
                                            busy = busy,
                                            onDisconnect = {
                                                confirm = KopiaConfirm(
                                                    "Отключить репозиторий?",
                                                    "Локальная конфигурация подключения Kopia будет удалена. " +
                                                        "Сами данные в хранилище не затрагиваются.",
                                                    true,
                                                ) { vm.disconnectRepo() }
                                            },
                                        )
                                    }
                                    item {
                                        MaintenanceCard(
                                            info = state.maintenance,
                                            busy = busy,
                                            showRaw = showMaintRaw,
                                            onToggleRaw = { showMaintRaw = !showMaintRaw },
                                            onQuick = { vm.runMaintenance(full = false) },
                                            onFull = {
                                                confirm = KopiaConfirm(
                                                    "Запустить полное обслуживание?",
                                                    "Полное обслуживание (maintenance run --full) очищает устаревшие " +
                                                        "блоки и переупаковывает индексы. Операция может занять продолжительное время.",
                                                    false,
                                                ) { vm.runMaintenance(full = true) }
                                            },
                                            onVerify = { verifyDialog = true },
                                        )
                                    }
                                }
                                item {
                                    CronCard(
                                        cron = probe.cron,
                                        busy = busy,
                                        onConfigure = { cronDialog = true },
                                        onViewLog = { vm.openCronLog() },
                                    )
                                }
                            }

                            KopiaViewModel.Tab.SNAPSHOTS -> {
                                if (!probe.repoConnected) {
                                    item {
                                        DisconnectedRepoCard(
                                            probe = probe,
                                            busy = busy,
                                            onConnect = { repoDialogCreate = false },
                                            onCreate = { repoDialogCreate = true },
                                        )
                                    }
                                } else {
                                    item {
                                        ChipRow {
                                            Button(onClick = { createSnapDialog = true }, enabled = !busy) {
                                                Text("Создать снапшот")
                                            }
                                            OutlinedButton(onClick = { verifyDialog = true }, enabled = !busy) {
                                                Text("Проверить")
                                            }
                                        }
                                    }
                                    val sources = state.snapshots.map { it.sourceLabel }.distinct()
                                    if (sources.size > 1) {
                                        item {
                                            ChipRow {
                                                FilterChip(
                                                    selected = state.selectedSource == null,
                                                    onClick = { vm.setSourceFilter(null) },
                                                    label = { Text("Все (${state.snapshots.size})") },
                                                )
                                                sources.forEach { src ->
                                                    val short = src.substringAfter(':', src)
                                                    FilterChip(
                                                        selected = state.selectedSource == src,
                                                        onClick = { vm.setSourceFilter(src) },
                                                        label = { Text(short) },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    val filtered = state.selectedSource?.let { src ->
                                        state.snapshots.filter { it.sourceLabel == src }
                                    } ?: state.snapshots
                                    if (filtered.isEmpty() && !state.loading) {
                                        item { EmptyKopiaText("Снапшотов пока нет") }
                                    }
                                    items(filtered, key = { it.id }) { snap ->
                                        SnapshotRow(snap, onClick = { selectedSnapshot = snap })
                                    }
                                }
                            }

                            KopiaViewModel.Tab.POLICIES -> {
                                if (!probe.repoConnected) {
                                    item {
                                        DisconnectedRepoCard(
                                            probe = probe,
                                            busy = busy,
                                            onConnect = { repoDialogCreate = false },
                                            onCreate = { repoDialogCreate = true },
                                        )
                                    }
                                } else {
                                    item {
                                        Button(onClick = { policyDialog = PolicyEditState(null) }, enabled = !busy) {
                                            Text("Добавить политику")
                                        }
                                    }
                                    if (state.policies.isEmpty() && !state.loading) {
                                        item { EmptyKopiaText("Политик нет") }
                                    }
                                    items(state.policies, key = { it.target }) { policy ->
                                        PolicyRow(policy, onClick = { policyDialog = PolicyEditState(policy) })
                                    }
                                }
                            }

                            KopiaViewModel.Tab.SERVICE -> {
                                item {
                                    OutlinedButton(onClick = { customUnitDialog = true }, enabled = !busy) {
                                        Text("Открыть службу по имени…")
                                    }
                                }
                                if (probe.services.isEmpty()) {
                                    item {
                                        SectionCard(title = "Службы Kopia не найдены", icon = Icons.Filled.Build) {
                                            Text(
                                                "На сервере не обнаружено systemd-служб вида kopia*.service. " +
                                                    "Если служба Kopia Server названа иначе, откройте её по имени кнопкой выше.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                } else {
                                    items(probe.services, key = { it.name }) { unit ->
                                        ServiceCard(
                                            unit = unit,
                                            busy = busy,
                                            onAction = { action ->
                                                if (action == "stop" || action == "disable") {
                                                    confirm = KopiaConfirm(
                                                        "Выполнить $action для ${unit.name}?",
                                                        "Служба ${unit.name} будет остановлена или убрана из автозапуска.",
                                                        true,
                                                    ) { vm.serviceAction(unit.name, action) }
                                                } else {
                                                    vm.serviceAction(unit.name, action)
                                                }
                                            },
                                            onInspect = { vm.openServiceStatus(unit.name) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ диалоги

    repoDialogCreate?.let { initialCreate ->
        RepoConnectDialog(
            initialCreate = initialCreate,
            onConfirm = { params ->
                repoDialogCreate = null
                vm.connectOrCreateRepo(params)
            },
            onDismiss = { repoDialogCreate = null },
        )
    }

    if (createSnapDialog) {
        val defaultPath = state.selectedSource?.substringAfter(':', "")?.ifBlank { "" }
            ?: state.snapshots.firstOrNull()?.path.orEmpty()
        CreateSnapshotDialog(
            hasExistingSources = state.snapshots.isNotEmpty(),
            defaultTarget = defaultPath,
            onConfirm = { target, all, desc ->
                createSnapDialog = false
                vm.createSnapshot(target, all, desc)
            },
            onDismiss = { createSnapDialog = false },
        )
    }

    if (verifyDialog) {
        val sources = state.snapshots.map { it.sourceLabel }.distinct()
        VerifyDialog(
            sources = sources,
            onConfirm = { target, percent ->
                verifyDialog = false
                vm.verify(target, percent)
            },
            onDismiss = { verifyDialog = false },
        )
    }

    selectedSnapshot?.let { snap ->
        SnapshotActionsDialog(
            snapshot = snap,
            busy = busy,
            onBrowse = {
                selectedSnapshot = null
                vm.openBrowser(snap)
            },
            onRestore = {
                selectedSnapshot = null
                restoreReq = RestoreRequest(
                    title = "Снапшот ${snap.path} (${formatIsoTime(snap.startTime)})",
                    objId = snap.rootObj,
                    defaultDest = "/tmp/kopia-restore",
                )
            },
            onDelete = {
                selectedSnapshot = null
                confirm = KopiaConfirm(
                    "Удалить снапшот?",
                    "Снапшот ${snap.path} от ${formatIsoTime(snap.startTime)} (${snap.id.take(12)}) будет удалён безвозвратно.",
                    true,
                ) { vm.deleteSnapshot(snap) }
            },
            onDismiss = { selectedSnapshot = null },
        )
    }

    restoreReq?.let { req ->
        RestoreDialog(
            title = req.title,
            defaultDest = req.defaultDest,
            onConfirm = { dest, overwrite ->
                restoreReq = null
                vm.restore(req.objId, dest, overwrite)
            },
            onDismiss = { restoreReq = null },
        )
    }

    policyDialog?.let { dlg ->
        val existing = dlg.existing
        PolicyEditDialog(
            existing = existing,
            onSave = { target, spec ->
                policyDialog = null
                vm.setPolicy(target, spec)
            },
            onDelete = if (existing != null && !existing.isGlobal) {
                {
                    policyDialog = null
                    confirm = KopiaConfirm(
                        "Удалить политику?",
                        "Политика для «${existing.target}» будет удалена, снова начнёт действовать глобальная политика.",
                        true,
                    ) { vm.removePolicy(existing.target) }
                }
            } else {
                null
            },
            onDismiss = { policyDialog = null },
        )
    }

    if (cronDialog) {
        val defaultUser = if (state.useRoot) "root" else (state.probe?.user?.ifBlank { server?.username } ?: "root")
        CronDialog(
            current = state.probe?.cron,
            defaultUser = defaultUser,
            onSave = { schedule, hour, user, target ->
                cronDialog = false
                vm.setCron(schedule, hour, user, target)
            },
            onDismiss = { cronDialog = false },
        )
    }

    if (customUnitDialog) {
        TextInputDialog(
            title = "Служба systemd",
            label = "Имя юнита (напр. kopia-server.service)",
            initial = "kopia.service",
            confirmText = "Открыть журнал",
            validate = { if (KopiaValidation.isUnit(it.trim())) null else "Имя вида name.service" },
            onConfirm = { vm.openServiceStatus(it.trim()) },
            onDismiss = { customUnitDialog = false },
        )
    }

    confirm?.let { c ->
        ConfirmDialog(
            title = c.title,
            text = c.text,
            confirmText = "Продолжить",
            destructive = c.destructive,
            onConfirm = c.action,
            onDismiss = { confirm = null },
        )
    }
}

@Composable
private fun DisconnectedRepoCard(
    probe: KopiaProbe,
    busy: Boolean,
    onConnect: () -> Unit,
    onCreate: () -> Unit,
) {
    SectionCard(title = "Репозиторий не подключён", icon = Icons.Filled.Link) {
        probe.version?.let { LabeledValue("Версия", it, monospace = true) }
        if (probe.user.isNotBlank()) LabeledValue("Пользователь", probe.user, monospace = true)
        Spacer(Modifier.height(6.dp))
        Text(
            "Подключите существующий репозиторий (S3, SFTP, B2, WebDAV, Kopia Server, локальный каталог) " +
                "или создайте новый.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        ChipRow {
            Button(onClick = onConnect, enabled = !busy) { Text("Подключить") }
            OutlinedButton(onClick = onCreate, enabled = !busy) { Text("Создать новый") }
        }
    }
}

@Composable
private fun RepoStatusCard(
    probe: KopiaProbe,
    status: KopiaRepoStatus?,
    busy: Boolean,
    onDisconnect: () -> Unit,
) {
    SectionCard(title = "Репозиторий", icon = Icons.Filled.Archive) {
        probe.version?.let { LabeledValue("Версия", it, monospace = true) }
        if (status != null) {
            if (status.storage.isNotBlank()) LabeledValue("Хранилище", status.storage, monospace = true)
            if (status.description.isNotBlank()) LabeledValue("Описание", status.description)
            if (status.apiServerUrl.isNotBlank()) LabeledValue("Сервер API", status.apiServerUrl, monospace = true)
            if (status.username.isNotBlank() || status.hostname.isNotBlank()) {
                LabeledValue("Клиент", "${status.username}@${status.hostname}", monospace = true)
            }
            if (status.encryption.isNotBlank()) {
                val enc = listOf(status.encryption, status.hash).filter { it.isNotBlank() }.joinToString(" / ")
                LabeledValue("Шифрование", enc, monospace = true)
            }
            if (status.configFile.isNotBlank()) LabeledValue("Конфиг", status.configFile, monospace = true)
            if (status.readonly) LabeledValue("Режим", "только чтение")
        }
        Spacer(Modifier.height(8.dp))
        OutlinedButton(onClick = onDisconnect, enabled = !busy) { Text("Отключить репозиторий") }
    }
}

@Composable
private fun MaintenanceCard(
    info: KopiaMaintenanceInfo?,
    busy: Boolean,
    showRaw: Boolean,
    onToggleRaw: () -> Unit,
    onQuick: () -> Unit,
    onFull: () -> Unit,
    onVerify: () -> Unit,
) {
    SectionCard(title = "Обслуживание", icon = Icons.Filled.Build) {
        if (info != null) {
            if (info.owner.isNotBlank()) LabeledValue("Владелец", info.owner, monospace = true)
            info.quickEnabled?.let {
                val label = if (it) "вкл (${info.quickInterval.ifBlank { "авто" }})" else "выкл"
                LabeledValue("Быстрое", label)
            }
            info.fullEnabled?.let {
                val label = if (it) "вкл (${info.fullInterval.ifBlank { "авто" }})" else "выкл"
                LabeledValue("Полное", label)
            }
        }
        Spacer(Modifier.height(8.dp))
        ChipRow {
            Button(onClick = onQuick, enabled = !busy) { Text("Быстрое") }
            OutlinedButton(onClick = onFull, enabled = !busy) { Text("Полное") }
            OutlinedButton(onClick = onVerify, enabled = !busy) { Text("Проверить") }
        }
        if (info != null && info.rawText.isNotBlank()) {
            TextButton(onClick = onToggleRaw) {
                Text(if (showRaw) "Скрыть детали" else "Подробности maintenance info")
            }
            if (showRaw) OutputBlock(info.rawText)
        }
    }
}

@Composable
private fun CronCard(
    cron: KopiaCronConfig?,
    busy: Boolean,
    onConfigure: () -> Unit,
    onViewLog: () -> Unit,
) {
    SectionCard(title = "Автобэкап (cron)", icon = Icons.Filled.Schedule) {
        if (cron == null) {
            Text(
                "Регулярный запуск снапшотов по cron не настроен.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            LabeledValue("Расписание", cron.scheduleLabel)
            if (cron.user.isNotBlank()) LabeledValue("Пользователь", cron.user, monospace = true)
            LabeledValue("Цель", cron.target.ifBlank { "все источники (--all)" }, monospace = true)
        }
        Spacer(Modifier.height(8.dp))
        ChipRow {
            Button(onClick = onConfigure, enabled = !busy) {
                Text(if (cron == null) "Настроить" else "Изменить")
            }
            OutlinedButton(onClick = onViewLog, enabled = !busy) { Text("Журнал") }
        }
    }
}

@Composable
private fun SnapshotRow(snap: KopiaSnapshot, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(
                when {
                    snap.incompleteReason.isNotEmpty() -> StatusColors.warn
                    snap.errors > 0 -> StatusColors.bad
                    else -> StatusColors.ok
                },
            )
            Spacer(Modifier.width(8.dp))
            Text(
                snap.path.ifBlank { snap.sourceLabel },
                style = MaterialTheme.typography.titleSmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                formatBytes(snap.sizeBytes),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.height(2.dp))
        val meta = buildList {
            add(formatIsoTime(snap.startTime))
            add("${snap.files} ф. / ${snap.dirs} пап.")
            if (snap.errors > 0) add("ошибок: ${snap.errors}")
            if (snap.incompleteReason.isNotEmpty()) add("не завершён")
        }.joinToString(" · ")
        Text(
            meta,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (snap.description.isNotBlank()) {
            Text(
                snap.description,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val tags = snap.retention + snap.pins.map { "pin:$it" }
        if (tags.isNotEmpty()) {
            Text(
                tags.joinToString(", "),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.secondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(6.dp))
        HorizontalDivider()
    }
}

@Composable
private fun SnapshotActionsDialog(
    snapshot: KopiaSnapshot,
    busy: Boolean,
    onBrowse: () -> Unit,
    onRestore: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(snapshot.path.ifBlank { "Снапшот" }, fontFamily = FontFamily.Monospace, fontSize = 16.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LabeledValue("ID", snapshot.id.take(16), monospace = true)
                LabeledValue("Источник", snapshot.sourceLabel, monospace = true)
                LabeledValue("Время", formatIsoTime(snapshot.startTime))
                LabeledValue("Размер", "${formatBytes(snapshot.sizeBytes)} (${snapshot.files} ф., ${snapshot.dirs} пап.)")
                if (snapshot.errors > 0) LabeledValue("Ошибки", snapshot.errors.toString())
                if (snapshot.description.isNotBlank()) LabeledValue("Описание", snapshot.description)
                if (snapshot.retention.isNotEmpty()) LabeledValue("Хранение", snapshot.retention.joinToString(", "))
                Spacer(Modifier.height(8.dp))
                ChipRow {
                    if (snapshot.rootObj.isNotBlank()) {
                        Button(onClick = onBrowse, enabled = !busy) { Text("Файлы") }
                        OutlinedButton(onClick = onRestore, enabled = !busy) { Text("Восстановить") }
                    }
                }
                TextButton(onClick = onDelete, enabled = !busy) {
                    Text("Удалить снапшот", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}

@Composable
private fun SnapshotBrowserContent(
    browser: KopiaViewModel.BrowserState,
    busy: Boolean,
    task: BgTask?,
    onDismissTask: () -> Unit,
    onCancelTask: () -> Unit,
    modifier: Modifier,
    onOpenDir: (KopiaDirEntry) -> Unit,
    onRestoreDir: () -> Unit,
    onRestoreEntry: (KopiaDirEntry) -> Unit,
    onRetry: () -> Unit,
) {
    Column(modifier) {
        if (browser.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (task != null) {
            ScopeTaskCard(
                task = task,
                onDismiss = onDismissTask,
                onCancel = onCancelTask,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                browser.currentPath,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = onRestoreDir, enabled = !busy && !browser.loading) {
                Text("Восстановить папку")
            }
        }
        HorizontalDivider()
        browser.error?.let { e ->
            ErrorCard(e, onRetry = onRetry, modifier = Modifier.padding(16.dp))
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        ) {
            if (!browser.loading && browser.error == null && browser.entries.isEmpty()) {
                item { EmptyKopiaText("Каталог пуст") }
            }
            items(browser.entries, key = { "${it.name}-${it.obj}" }) { entry ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { if (entry.isDir) onOpenDir(entry) else onRestoreEntry(entry) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (entry.isDir) Icons.Filled.Folder else Icons.Filled.Description,
                        contentDescription = null,
                        tint = if (entry.isDir) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            entry.name,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val info = if (entry.isDir) "каталог" else formatBytes(entry.size)
                        Text(
                            info,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { onRestoreEntry(entry) }, enabled = !busy) {
                        Icon(Icons.Filled.Restore, contentDescription = "Восстановить")
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun PolicyRow(item: KopiaPolicyItem, onClick: () -> Unit) {
    val s = item.spec
    val retentionSummary = buildList {
        if (s.keepLatest.isNotEmpty()) add("L:${s.keepLatest}")
        if (s.keepHourly.isNotEmpty()) add("H:${s.keepHourly}")
        if (s.keepDaily.isNotEmpty()) add("D:${s.keepDaily}")
        if (s.keepWeekly.isNotEmpty()) add("W:${s.keepWeekly}")
        if (s.keepMonthly.isNotEmpty()) add("M:${s.keepMonthly}")
        if (s.keepAnnual.isNotEmpty()) add("Y:${s.keepAnnual}")
    }.joinToString(" ")

    val extras = buildList {
        if (s.compression.isNotEmpty()) add("сжатие: ${s.compression}")
        if (s.ignoreRules.isNotEmpty()) add("исключений: ${s.ignoreRules.size}")
        if (s.snapshotInterval.isNotEmpty()) add("интервал: ${s.snapshotInterval}")
        if (s.snapshotTime.isNotEmpty()) add("время: ${s.snapshotTime}")
    }.joinToString(" · ")

    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                item.target,
                style = MaterialTheme.typography.titleSmall,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (retentionSummary.isNotEmpty()) {
            Text(
                retentionSummary,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (extras.isNotEmpty()) {
            Text(
                extras,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(6.dp))
        HorizontalDivider()
    }
}

@Composable
private fun ServiceCard(
    unit: KopiaServiceUnit,
    busy: Boolean,
    onAction: (String) -> Unit,
    onInspect: () -> Unit,
) {
    SectionCard(title = unit.name, icon = Icons.Filled.Build) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(if (unit.isActive) StatusColors.ok else StatusColors.bad)
            Spacer(Modifier.width(8.dp))
            Text(
                "Состояние: ${unit.active.ifBlank { "неизвестно" }} · Автозапуск: ${unit.enabled.ifBlank { "неизвестно" }}",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Spacer(Modifier.height(8.dp))
        ChipRow {
            if (!unit.isActive) {
                Button(onClick = { onAction("start") }, enabled = !busy) { Text("Запустить") }
            } else {
                OutlinedButton(onClick = { onAction("restart") }, enabled = !busy) { Text("Перезапустить") }
                OutlinedButton(onClick = { onAction("stop") }, enabled = !busy) { Text("Остановить") }
            }
            if (unit.isEnabled) {
                OutlinedButton(onClick = { onAction("disable") }, enabled = !busy) { Text("Выкл. автозапуск") }
            } else {
                OutlinedButton(onClick = { onAction("enable") }, enabled = !busy) { Text("Вкл. автозапуск") }
            }
            OutlinedButton(onClick = onInspect, enabled = !busy) { Text("Статус и журнал") }
        }
    }
}

@Composable
private fun EmptyKopiaText(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 16.dp),
    )
}

private fun formatIsoTime(iso: String): String {
    if (iso.length < 19) return iso
    return iso.substring(0, 19).replace('T', ' ')
}
