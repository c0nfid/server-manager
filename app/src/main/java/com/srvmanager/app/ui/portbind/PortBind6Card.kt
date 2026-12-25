package com.srvmanager.app.ui.portbind

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Router
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.srvmanager.app.portbind.Port6Rule
import com.srvmanager.app.portbind.PortBind6Client
import com.srvmanager.app.portbind.PortBindValidation
import com.srvmanager.app.ui.common.ChipRow
import com.srvmanager.app.ui.common.ConfirmDialog
import com.srvmanager.app.ui.common.OutputBlock
import com.srvmanager.app.ui.common.SectionCard
import com.srvmanager.app.ui.common.StatusDot
import com.srvmanager.app.ui.tasks.ScopeTaskCard
import com.srvmanager.app.ui.theme.StatusColors

@Composable
fun PortBind6Card(serverId: String) {
    val vm: PortBind6ViewModel = viewModel(key = "portbind6-$serverId") { PortBind6ViewModel(serverId) }
    val state by vm.state.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Port6Rule?>(null) }
    val status = state.status

    SectionCard(title = "IPv4 → IPv6 (realm)", icon = Icons.Filled.Router) {
        if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state.task != null) {
            ScopeTaskCard(
                task = state.task,
                onDismiss = { vm.dismissTask() },
                onCancel = { vm.cancelTask() },
            )
            Spacer(Modifier.height(8.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(
                when (status?.status) {
                    "ok" -> StatusColors.ok
                    "none" -> StatusColors.bad
                    else -> StatusColors.warn
                },
            )
            Spacer(Modifier.width(8.dp))
            Text(status?.summary ?: "IPv6 ещё не проверен", style = MaterialTheme.typography.bodyMedium)
        }
        if (status != null && status.moduleVersion.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                "Модуль v${status.moduleVersion} · realm: ${if (status.realm) "установлен" else "нет"}" +
                    if (status.legacyUnits > 0) " · устаревших socat-юнитов: ${status.legacyUnits}" else "",
                style = MaterialTheme.typography.bodySmall,
                color = if (status.legacyUnits > 0 || !status.realm) StatusColors.warn else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        ChipRow {
            OutlinedButton(onClick = { vm.check() }, enabled = !state.busy) { Text("Проверить IPv6") }
            if (status?.available == true) {
                if (status.ready) {
                    Button(onClick = { adding = true }, enabled = !state.busy) { Text("Добавить") }
                }
                if (status.ready && status.legacyUnits > 0 && !status.updateAvailable) {
                    OutlinedButton(onClick = { vm.migrate() }, enabled = !state.busy) { Text("Мигрировать на realm") }
                }
                OutlinedButton(onClick = { vm.install() }, enabled = !state.busy) {
                    Text(
                        when {
                            !status.ready -> "Установить модуль (realm)"
                            status.updateAvailable -> "Обновить до ${PortBind6Client.bundledVersion}"
                            else -> "Переустановить"
                        },
                    )
                }
            }
        }
        state.rules.forEach { rule ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(":${rule.inPort}  →  ${rule.targetLabel}", fontFamily = FontFamily.Monospace)
                    Text(
                        "${rule.protocol.uppercase()} · вход ${if (rule.bind == "*") "все IPv4" else rule.bind} · ${rule.state}",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (rule.state == "active") MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                }
                IconButton(onClick = { deleting = rule }, enabled = !state.busy) {
                    Icon(Icons.Filled.Delete, contentDescription = "Удалить")
                }
            }
        }
        if (state.output.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            OutputBlock(state.output, maxLines = 20)
        }
    }

    if (adding) {
        Rule6Dialog(onDismiss = { adding = false }) { p, h, o, proto, b -> vm.add(p, h, o, proto, b) }
    }
    deleting?.let { rule ->
        ConfirmDialog(
            title = "Удалить перенаправление?",
            text = "Порт ${rule.inPort} → ${rule.targetLabel}. Активные соединения через него будут разорваны.",
            confirmText = "Удалить",
            destructive = true,
            onConfirm = { vm.delete(rule) },
            onDismiss = { deleting = null },
        )
    }
}

@Composable
private fun Rule6Dialog(onDismiss: () -> Unit, onSubmit: (Int, String, Int, String, String) -> Unit) {
    var inPort by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var outPort by remember { mutableStateOf("") }
    var protocol by remember { mutableStateOf("tcp") }
    var bind by remember { mutableStateOf("*") }

    val inPortValue = PortBindValidation.port(inPort)
    val outPortValue = PortBindValidation.port(outPort)
    val targetValue = PortBind6Client.target(target)
    val bindValue = bind.trim().takeIf { it == "*" || PortBindValidation.isIpv4(it) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("IPv4 → IPv6") },
        text = {
            Column(
                Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = inPort,
                    onValueChange = { inPort = it.filter(Char::isDigit).take(5) },
                    label = { Text("Входной порт (IPv4)") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = target,
                    onValueChange = { target = it.trim() },
                    label = { Text("IPv6-адрес или домен с AAAA") },
                    singleLine = true,
                    isError = target.isNotEmpty() && targetValue == null,
                )
                OutlinedTextField(
                    value = outPort,
                    onValueChange = { outPort = it.filter(Char::isDigit).take(5) },
                    label = { Text("Выходной порт") },
                    singleLine = true,
                )
                ChipRow {
                    listOf("tcp", "udp", "both").forEach { p ->
                        FilterChip(selected = protocol == p, onClick = { protocol = p }, label = { Text(p) })
                    }
                }
                OutlinedTextField(
                    value = bind,
                    onValueChange = { bind = it.trim() },
                    label = { Text("Входной IPv4 (* = все)") },
                    singleLine = true,
                    isError = bindValue == null,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = inPortValue != null && outPortValue != null && targetValue != null && bindValue != null,
                onClick = {
                    if (inPortValue != null && outPortValue != null && targetValue != null && bindValue != null) {
                        onDismiss()
                        onSubmit(inPortValue, targetValue, outPortValue, protocol, bindValue)
                    }
                },
            ) { Text("Добавить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
