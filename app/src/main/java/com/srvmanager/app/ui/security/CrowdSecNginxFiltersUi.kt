package com.srvmanager.app.ui.security

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.srvmanager.app.crowdsec.CrowdSecFilterTemplates
import com.srvmanager.app.crowdsec.CrowdSecStatus
import com.srvmanager.app.crowdsec.CrowdSecValidation
import com.srvmanager.app.crowdsec.CustomFilterEntry
import com.srvmanager.app.crowdsec.DockerContainerRef
import com.srvmanager.app.ui.common.ChipRow
import com.srvmanager.app.ui.common.LabeledValue
import com.srvmanager.app.ui.common.SectionCard
import com.srvmanager.app.ui.common.StatusDot
import com.srvmanager.app.ui.common.formatBytes
import com.srvmanager.app.ui.theme.StatusColors

@Composable
fun NginxDockerCard(
    status: CrowdSecStatus,
    busy: Boolean,
    onFixDockerBouncer: () -> Unit,
    onOpenNginxSetup: () -> Unit,
    onRemoveNginxAcquis: () -> Unit,
    onTogglePreset: (preset: String, label: String, enabled: Boolean) -> Unit,
) {
    val dn = status.nginxDocker
    SectionCard(title = "Nginx в Docker и баунсер Docker", icon = Icons.Filled.Hub) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(
                when {
                    dn.dockerReady && dn.acquisConfigured -> StatusColors.ok
                    dn.dockerReady || dn.acquisConfigured -> StatusColors.warn
                    else -> StatusColors.bad
                },
            )
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    dn.dockerReady && dn.acquisConfigured -> "Баунсер Docker и сбор логов Nginx активны"
                    dn.dockerReady -> "Баунсер блокирует Docker-трафик · логи Nginx не подключены"
                    else -> "Требуется настройка баунсера для Docker (forward / DOCKER-USER)"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Spacer(Modifier.height(6.dp))
        LabeledValue(
            "Перехват Docker",
            if (dn.bouncerDockerOk) "включён (${status.portBind.bouncerMode}: forward / DOCKER-USER)" else "не включён — баны могут не доходить до контейнеров",
        )
        LabeledValue(
            "Whitelist Docker",
            if (dn.dockerWhitelist) "03-docker-whitelist.yaml (RFC1918 / bridge)" else "не настроен",
        )
        LabeledValue(
            "Логи Nginx",
            when (dn.acquisMode) {
                "docker" -> "Docker: ${dn.acquisTarget}"
                "file" -> "Файл: ${dn.acquisTarget}"
                else -> "не подключены"
            },
            monospace = dn.acquisConfigured,
        )

        Spacer(Modifier.height(8.dp))
        ChipRow {
            if (!dn.dockerReady) {
                Button(onClick = onFixDockerBouncer, enabled = !busy) {
                    Text("Настроить баунсер для Docker")
                }
            } else {
                OutlinedButton(onClick = onFixDockerBouncer, enabled = !busy) {
                    Text("Проверить баунсер Docker")
                }
            }
            Button(onClick = onOpenNginxSetup, enabled = !busy) {
                Text(if (dn.acquisConfigured) "Изменить Nginx Docker" else "Подключить Nginx Docker")
            }
            if (dn.acquisConfigured) {
                OutlinedButton(onClick = onRemoveNginxAcquis, enabled = !busy) {
                    Text("Отключить логи")
                }
            }
        }

        Spacer(Modifier.height(10.dp))
        HorizontalDivider()
        Spacer(Modifier.height(8.dp))
        Text("Самописные фильтры для Nginx Docker", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Text(
            "Готовые сценарии поверх логов Nginx (защита сайта, авторизации и бэкенда без ложных срабатываний на статике).",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))

        PresetSwitchRow(
            title = "Сканирование чувствительных путей",
            subtitle = "local/nginx-sensitive-paths — бан за 2 запроса на .env, .git, wp-login, phpmyadmin, actuator, config.php",
            checked = dn.presetSensitive,
            enabled = !busy,
            onCheckedChange = { onTogglePreset("sensitive", "чувствительные пути", it) },
        )
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        PresetSwitchRow(
            title = "Сканеры 400 / 403 / 404 / 444",
            subtitle = "local/nginx-404-403-scanner — 15 разных несуществующих URL за ~60с (без статики)",
            checked = dn.presetScanner,
            enabled = !busy,
            onCheckedChange = { onTogglePreset("scanner", "сканеры 404/403", it) },
        )
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        PresetSwitchRow(
            title = "Брутфорс авторизации и API",
            subtitle = "local/nginx-auth-bf — 8 ответов 401/403/429 на /login, /auth, /oauth, /token, /api, /admin",
            checked = dn.presetAuthBf,
            enabled = !busy,
            onCheckedChange = { onTogglePreset("auth_bf", "брутфорс авторизации", it) },
        )
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        PresetSwitchRow(
            title = "HTTP-флуд динамики (anti-DDoS)",
            subtitle = "local/nginx-http-flood — >80 динамических запросов за 10с (игнорирует .js/.css/.png/.webp)",
            checked = dn.presetFlood,
            enabled = !busy,
            onCheckedChange = { onTogglePreset("flood", "HTTP-флуд", it) },
        )
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        PresetSwitchRow(
            title = "Запрещённые HTTP-методы",
            subtitle = "local/nginx-bad-methods — бан за CONNECT, TRACE, PROPFIND, DEBUG и серию 405",
            checked = dn.presetBadMethods,
            enabled = !busy,
            onCheckedChange = { onTogglePreset("bad_methods", "запрещённые методы", it) },
        )
    }
}

@Composable
private fun PresetSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

@Composable
fun CustomFiltersCard(
    filters: List<CustomFilterEntry>,
    busy: Boolean,
    onNewFilter: () -> Unit,
    onEditFilter: (CustomFilterEntry) -> Unit,
    onDeleteFilter: (CustomFilterEntry) -> Unit,
) {
    SectionCard(
        title = "Самописные YAML-фильтры и баунсер (${filters.size})",
        icon = Icons.Filled.Code,
        trailing = {
            TextButton(onClick = onNewFilter, enabled = !busy) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.width(4.dp))
                Text("Новый")
            }
        },
    ) {
        Text(
            "Нажмите на файл, чтобы просмотреть или отредактировать YAML. Перед применением запускается проверка crowdsec -t / bouncer -t с автооткатом при ошибке.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        if (filters.isEmpty()) {
            Text("Самописных фильтров пока нет. Включите пресеты выше или нажмите «Новый».", style = MaterialTheme.typography.bodyMedium)
        } else {
            filters.forEachIndexed { idx, entry ->
                if (idx > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !busy) { onEditFilter(entry) }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(entry.name, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${entry.kindLabel} · ${formatBytes(entry.sizeBytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (entry.deletable) {
                        IconButton(onClick = { onDeleteFilter(entry) }, enabled = !busy) {
                            Icon(Icons.Filled.Delete, contentDescription = "Удалить")
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun NginxDockerSetupDialog(
    containers: List<DockerContainerRef>,
    currentMode: String,
    currentTarget: String,
    onDismiss: () -> Unit,
    onConfirm: (mode: String, target: String) -> Unit,
) {
    val defaultContainer = remember(containers, currentMode, currentTarget) {
        if (currentMode == "docker" && currentTarget.isNotBlank()) {
            currentTarget
        } else {
            containers.firstOrNull { it.looksLikeWebProxy }?.name ?: ".*nginx.*"
        }
    }
    var mode by remember { mutableStateOf(if (currentMode == "file") "file" else "docker") }
    var target by remember {
        mutableStateOf(
            if (mode == "file") currentTarget.ifBlank { "/var/log/nginx/*.log" } else defaultContainer,
        )
    }
    val valid = CrowdSecValidation.isValidNginxTarget(target)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Логи Nginx в Docker") },
        text = {
            Column(
                Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Источник логов", style = MaterialTheme.typography.labelMedium)
                ChipRow {
                    FilterChip(
                        selected = mode == "docker",
                        onClick = {
                            mode = "docker"
                            if (target.startsWith("/")) target = defaultContainer
                        },
                        label = { Text("Docker-контейнер") },
                    )
                    FilterChip(
                        selected = mode == "file",
                        onClick = {
                            mode = "file"
                            if (!target.startsWith("/")) target = "/var/log/nginx/*.log"
                        },
                        label = { Text("Файлы на хосте") },
                    )
                }

                if (mode == "docker" && containers.isNotEmpty()) {
                    val sorted = remember(containers) {
                        containers.sortedByDescending { it.looksLikeWebProxy }
                    }
                    Text("Запущенные контейнеры (нажмите для выбора):", style = MaterialTheme.typography.labelSmall)
                    ChipRow {
                        sorted.forEach { c ->
                            FilterChip(
                                selected = target == c.name,
                                onClick = { target = c.name },
                                label = { Text(c.name) },
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = target,
                    onValueChange = { target = it.trim() },
                    label = { Text(if (mode == "docker") "Имя контейнера или regex" else "Путь / маска логов") },
                    placeholder = { Text(if (mode == "docker") "nginx или .*nginx.*" else "/var/log/nginx/*.log") },
                    singleLine = true,
                    isError = target.isNotEmpty() && !valid,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    if (mode == "docker") {
                        "Установит crowdsecurity/docker-logs, nginx, http-cve, http-dos и создаст /etc/crowdsec/acquis.d/20-nginx-docker.yaml. Убедитесь, что Nginx пишет access/error логи в stdout/stderr контейнера."
                    } else {
                        "Если логи контейнера примонтированы на хост (volume), укажите путь вида /var/log/nginx/*.log или /srv/nginx/logs/*.log."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    onDismiss()
                    onConfirm(mode, target.trim())
                },
            ) { Text("Подключить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
fun NewCustomFilterDialog(
    onDismiss: () -> Unit,
    onCreate: (kind: String, name: String, templateYaml: String) -> Unit,
) {
    var selectedTemplate by remember { mutableStateOf(CrowdSecFilterTemplates.ALL.first()) }
    var fileName by remember { mutableStateOf(selectedTemplate.defaultFile) }
    val validName = CrowdSecValidation.isValidFilterFileName(selectedTemplate.kind, fileName)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Новый самописный фильтр") },
        text = {
            Column(
                Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Шаблон", style = MaterialTheme.typography.labelMedium)
                CrowdSecFilterTemplates.ALL.forEach { tpl ->
                    FilterChip(
                        selected = selectedTemplate == tpl,
                        onClick = {
                            selectedTemplate = tpl
                            fileName = tpl.defaultFile
                        },
                        label = { Text(tpl.title) },
                    )
                }
                OutlinedTextField(
                    value = fileName,
                    onValueChange = { fileName = it.trim() },
                    label = { Text("Имя файла (local-*.yaml)") },
                    singleLine = true,
                    isError = fileName.isNotEmpty() && !validName,
                    supportingText = {
                        if (!validName) Text("Имя должно начинаться с local- и заканчиваться на .yaml")
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = validName,
                onClick = {
                    onDismiss()
                    onCreate(selectedTemplate.kind, fileName.trim(), selectedTemplate.yaml)
                },
            ) { Text("Открыть редактор") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
fun FilterEditorDialog(
    editor: FilterEditorState,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (kind: String, name: String, content: String) -> Unit,
) {
    var text by remember(editor.kind, editor.name, editor.content, editor.loading) {
        mutableStateOf(editor.content)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text(editor.name, fontFamily = FontFamily.Monospace, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (editor.path.isNotBlank()) {
                    Text(editor.path, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        text = {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    editor.loading -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                            Text("Загрузка файла с сервера…")
                        }
                    }
                    editor.error != null -> {
                        Text(editor.error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                    else -> {
                        Text(
                            if (editor.kind == "bouncer") {
                                "После сохранения конфиг проверится через crowdsec-firewall-bouncer -t (при ошибке выполнится откат), затем баунсер перезапустится."
                            } else {
                                "После сохранения выполнится crowdsec -t (при ошибке файл откатится) и systemctl reload crowdsec."
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = text,
                            onValueChange = { text = it },
                            textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 16.sp),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp, max = 380.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && !editor.loading && editor.error == null && text.isNotBlank(),
                onClick = { onSave(editor.kind, editor.name, text) },
            ) { Text("Сохранить и проверить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}
