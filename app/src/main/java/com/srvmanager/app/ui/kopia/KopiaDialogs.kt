package com.srvmanager.app.ui.kopia

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.srvmanager.app.kopia.KopiaClient
import com.srvmanager.app.kopia.KopiaCronConfig
import com.srvmanager.app.kopia.KopiaPolicyItem
import com.srvmanager.app.kopia.KopiaPolicySpec
import com.srvmanager.app.kopia.KopiaRepoParams
import com.srvmanager.app.kopia.KopiaStorageType
import com.srvmanager.app.kopia.KopiaValidation
import com.srvmanager.app.ui.common.ChipRow

@Composable
internal fun RepoConnectDialog(
    initialCreate: Boolean,
    onConfirm: (KopiaRepoParams) -> Unit,
    onDismiss: () -> Unit,
) {
    var create by remember { mutableStateOf(initialCreate) }
    var type by remember { mutableStateOf(KopiaStorageType.FILESYSTEM) }
    var repoPassword by remember { mutableStateOf("") }
    var showRepoPwd by remember { mutableStateOf(false) }
    var description by remember { mutableStateOf("") }
    var path by remember { mutableStateOf("/var/backups/kopia") }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf("22") }
    var username by remember { mutableStateOf("") }
    var authPassword by remember { mutableStateOf("") }
    var showAuthPwd by remember { mutableStateOf(false) }
    var keyfile by remember { mutableStateOf("") }
    var bucket by remember { mutableStateOf("") }
    var endpoint by remember { mutableStateOf("") }
    var region by remember { mutableStateOf("") }
    var prefix by remember { mutableStateOf("") }
    var accessKey by remember { mutableStateOf("") }
    var secretKey by remember { mutableStateOf("") }
    var showSecret by remember { mutableStateOf(false) }
    var disableTls by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf("") }
    var certFp by remember { mutableStateOf("") }
    var overrideUser by remember { mutableStateOf("") }
    var overrideHost by remember { mutableStateOf("") }

    val availableTypes = remember(create) {
        KopiaStorageType.entries.filter { !create || it.canCreate }
    }
    if (type !in availableTypes) type = availableTypes.first()

    val valid = repoPassword.isNotEmpty() && when (type) {
        KopiaStorageType.FILESYSTEM -> path.isNotBlank()
        KopiaStorageType.S3 -> bucket.isNotBlank() && accessKey.isNotBlank() && secretKey.isNotBlank()
        KopiaStorageType.SFTP -> host.isNotBlank() && path.isNotBlank()
        KopiaStorageType.B2 -> bucket.isNotBlank() && accessKey.isNotBlank() && secretKey.isNotBlank()
        KopiaStorageType.WEBDAV -> url.isNotBlank()
        KopiaStorageType.SERVER -> url.isNotBlank()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (create) "Создать репозиторий" else "Подключить репозиторий") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ChipRow {
                    FilterChip(selected = !create, onClick = { create = false }, label = { Text("Подключить") })
                    FilterChip(selected = create, onClick = { create = true }, label = { Text("Создать новый") })
                }
                ChipRow {
                    availableTypes.forEach { t ->
                        FilterChip(selected = type == t, onClick = { type = t }, label = { Text(t.label) })
                    }
                }

                when (type) {
                    KopiaStorageType.FILESYSTEM -> {
                        OutlinedTextField(
                            value = path,
                            onValueChange = { path = it },
                            label = { Text("Путь к каталогу") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    KopiaStorageType.S3 -> {
                        OutlinedTextField(
                            value = bucket,
                            onValueChange = { bucket = it },
                            label = { Text("Bucket") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = endpoint,
                            onValueChange = { endpoint = it },
                            label = { Text("Endpoint (напр. s3.amazonaws.com)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = region,
                                onValueChange = { region = it },
                                label = { Text("Region") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = prefix,
                                onValueChange = { prefix = it },
                                label = { Text("Prefix") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        OutlinedTextField(
                            value = accessKey,
                            onValueChange = { accessKey = it },
                            label = { Text("Access Key") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        PasswordField(
                            value = secretKey,
                            onValueChange = { secretKey = it },
                            label = "Secret Key",
                            visible = showSecret,
                            onToggleVisible = { showSecret = !showSecret },
                        )
                        CheckboxRow(
                            checked = disableTls,
                            onCheckedChange = { disableTls = it },
                            label = "Отключить TLS (HTTP)",
                        )
                    }
                    KopiaStorageType.SFTP -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = host,
                                onValueChange = { host = it },
                                label = { Text("Хост") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = port,
                                onValueChange = { port = it.filter(Char::isDigit).take(5) },
                                label = { Text("Порт") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(0.45f),
                            )
                        }
                        OutlinedTextField(
                            value = path,
                            onValueChange = { path = it },
                            label = { Text("Путь на SFTP-сервере") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it },
                            label = { Text("Пользователь SFTP") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        PasswordField(
                            value = authPassword,
                            onValueChange = { authPassword = it },
                            label = "Пароль SFTP (или оставьте пустым для ключа)",
                            visible = showAuthPwd,
                            onToggleVisible = { showAuthPwd = !showAuthPwd },
                        )
                        OutlinedTextField(
                            value = keyfile,
                            onValueChange = { keyfile = it },
                            label = { Text("Путь к SSH-ключу на сервере (необяз.)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    KopiaStorageType.B2 -> {
                        OutlinedTextField(
                            value = bucket,
                            onValueChange = { bucket = it },
                            label = { Text("Bucket") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = accessKey,
                            onValueChange = { accessKey = it },
                            label = { Text("Key ID") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        PasswordField(
                            value = secretKey,
                            onValueChange = { secretKey = it },
                            label = "Application Key",
                            visible = showSecret,
                            onToggleVisible = { showSecret = !showSecret },
                        )
                        OutlinedTextField(
                            value = prefix,
                            onValueChange = { prefix = it },
                            label = { Text("Prefix (необязательно)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    KopiaStorageType.WEBDAV -> {
                        OutlinedTextField(
                            value = url,
                            onValueChange = { url = it },
                            label = { Text("URL WebDAV") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it },
                            label = { Text("Пользователь (необязательно)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        PasswordField(
                            value = authPassword,
                            onValueChange = { authPassword = it },
                            label = "Пароль WebDAV (необязательно)",
                            visible = showAuthPwd,
                            onToggleVisible = { showAuthPwd = !showAuthPwd },
                        )
                    }
                    KopiaStorageType.SERVER -> {
                        OutlinedTextField(
                            value = url,
                            onValueChange = { url = it },
                            label = { Text("URL сервера (https://host:51515)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = certFp,
                            onValueChange = { certFp = it },
                            label = { Text("SHA-256 сертификата (необязательно)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = overrideUser,
                                onValueChange = { overrideUser = it },
                                label = { Text("Пользователь") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = overrideHost,
                                onValueChange = { overrideHost = it },
                                label = { Text("Хост") },
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                PasswordField(
                    value = repoPassword,
                    onValueChange = { repoPassword = it },
                    label = if (type == KopiaStorageType.SERVER) "Пароль пользователя сервера" else "Пароль репозитория",
                    visible = showRepoPwd,
                    onToggleVisible = { showRepoPwd = !showRepoPwd },
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Описание (необязательно)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    onConfirm(
                        KopiaRepoParams(
                            type = type,
                            create = create,
                            repoPassword = repoPassword,
                            description = description,
                            path = path,
                            host = host,
                            port = port,
                            username = username,
                            authPassword = authPassword,
                            keyfile = keyfile,
                            bucket = bucket,
                            endpoint = endpoint,
                            region = region,
                            prefix = prefix,
                            accessKey = accessKey,
                            secretKey = secretKey,
                            disableTls = disableTls,
                            url = url,
                            certFingerprint = certFp,
                            overrideUser = overrideUser,
                            overrideHost = overrideHost,
                        ),
                    )
                },
            ) { Text(if (create) "Создать" else "Подключить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
internal fun CreateSnapshotDialog(
    hasExistingSources: Boolean,
    defaultTarget: String,
    onConfirm: (target: String?, allSources: Boolean, description: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var allSources by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf(defaultTarget) }
    var description by remember { mutableStateOf("") }
    val valid = allSources || KopiaValidation.isValidPath(target)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Создать снапшот") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hasExistingSources) {
                    ChipRow {
                        FilterChip(selected = !allSources, onClick = { allSources = false }, label = { Text("Указать путь") })
                        FilterChip(selected = allSources, onClick = { allSources = true }, label = { Text("Все источники") })
                    }
                }
                if (!allSources) {
                    OutlinedTextField(
                        value = target,
                        onValueChange = { target = it },
                        label = { Text("Путь каталога или файла") },
                        placeholder = { Text("/etc или /var/www") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Описание (необязательно)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onConfirm(if (allSources) null else target.trim(), allSources, description.trim()) }) {
                Text("Создать")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
internal fun RestoreDialog(
    title: String,
    defaultDest: String,
    onConfirm: (dest: String, overwrite: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var dest by remember { mutableStateOf(defaultDest) }
    var overwrite by remember { mutableStateOf(false) }
    val valid = KopiaValidation.isValidPath(dest)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Восстановление") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = dest,
                    onValueChange = { dest = it },
                    label = { Text("Путь назначения на сервере") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                CheckboxRow(
                    checked = overwrite,
                    onCheckedChange = { overwrite = it },
                    label = "Перезаписывать существующие файлы",
                )
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onConfirm(dest.trim(), overwrite) }) {
                Text("Восстановить")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
internal fun VerifyDialog(
    sources: List<String>,
    onConfirm: (target: String?, percent: Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedSource by remember { mutableStateOf<String?>(null) }
    var percent by remember { mutableStateOf(0) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Проверка целостности") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (sources.isNotEmpty()) {
                    Text("Область проверки", style = MaterialTheme.typography.labelMedium)
                    ChipRow {
                        FilterChip(
                            selected = selectedSource == null,
                            onClick = { selectedSource = null },
                            label = { Text("Все источники") },
                        )
                        sources.forEach { src ->
                            FilterChip(
                                selected = selectedSource == src,
                                onClick = { selectedSource = src },
                                label = { Text(src) },
                            )
                        }
                    }
                }
                Text("Проверка содержимого файлов (%)", style = MaterialTheme.typography.labelMedium)
                ChipRow {
                    listOf(0 to "Метаданные (0%)", 1 to "1%", 10 to "10%", 100 to "Полная (100%)").forEach { (p, label) ->
                        FilterChip(selected = percent == p, onClick = { percent = p }, label = { Text(label) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selectedSource, percent) }) { Text("Проверить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
internal fun PolicyEditDialog(
    existing: KopiaPolicyItem?,
    onSave: (target: String, spec: KopiaPolicySpec) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var target by remember { mutableStateOf(existing?.target ?: "") }
    var keepLatest by remember { mutableStateOf(existing?.spec?.keepLatest.orEmpty()) }
    var keepHourly by remember { mutableStateOf(existing?.spec?.keepHourly.orEmpty()) }
    var keepDaily by remember { mutableStateOf(existing?.spec?.keepDaily.orEmpty()) }
    var keepWeekly by remember { mutableStateOf(existing?.spec?.keepWeekly.orEmpty()) }
    var keepMonthly by remember { mutableStateOf(existing?.spec?.keepMonthly.orEmpty()) }
    var keepAnnual by remember { mutableStateOf(existing?.spec?.keepAnnual.orEmpty()) }
    var compression by remember { mutableStateOf(existing?.spec?.compression.orEmpty()) }
    var ignoreText by remember { mutableStateOf(existing?.spec?.ignoreRules?.joinToString("\n").orEmpty()) }
    var snapInterval by remember { mutableStateOf(existing?.spec?.snapshotInterval.orEmpty()) }
    var snapTime by remember { mutableStateOf(existing?.spec?.snapshotTime.orEmpty()) }

    val valid = target.isNotBlank()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Новая политика" else "Политика: ${existing.target}") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (existing == null) {
                    OutlinedTextField(
                        value = target,
                        onValueChange = { target = it },
                        label = { Text("Цель (путь или (global))") },
                        placeholder = { Text("/etc или (global)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Text(
                    "Хранение (пусто = наследовать)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("Последние", keepLatest, { keepLatest = it }, Modifier.weight(1f))
                    NumField("Почасовые", keepHourly, { keepHourly = it }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("Ежедневные", keepDaily, { keepDaily = it }, Modifier.weight(1f))
                    NumField("Еженедельные", keepWeekly, { keepWeekly = it }, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumField("Ежемесячные", keepMonthly, { keepMonthly = it }, Modifier.weight(1f))
                    NumField("Ежегодные", keepAnnual, { keepAnnual = it }, Modifier.weight(1f))
                }
                Text("Сжатие", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ChipRow {
                    KopiaClient.COMPRESSION_OPTIONS.forEach { (value, label) ->
                        FilterChip(selected = compression == value, onClick = { compression = value }, label = { Text(label) })
                    }
                }
                Text(
                    "Встроенное расписание (для kopia server)",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = snapInterval,
                        onValueChange = { snapInterval = it },
                        label = { Text("Интервал") },
                        placeholder = { Text("1h, 24h, none") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = snapTime,
                        onValueChange = { snapTime = it },
                        label = { Text("Время") },
                        placeholder = { Text("03:00") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                OutlinedTextField(
                    value = ignoreText,
                    onValueChange = { ignoreText = it },
                    label = { Text("Исключения (по одному на строку)") },
                    placeholder = { Text("*.tmp\n.cache/\nnode_modules/") },
                    minLines = 2,
                    maxLines = 5,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text("Удалить политику", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    val rules = ignoreText.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    onSave(
                        target.trim(),
                        KopiaPolicySpec(
                            keepLatest = keepLatest.trim(),
                            keepHourly = keepHourly.trim(),
                            keepDaily = keepDaily.trim(),
                            keepWeekly = keepWeekly.trim(),
                            keepMonthly = keepMonthly.trim(),
                            keepAnnual = keepAnnual.trim(),
                            compression = compression,
                            ignoreRules = rules,
                            snapshotInterval = snapInterval.trim(),
                            snapshotTime = snapTime.trim(),
                        ),
                    )
                },
            ) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
internal fun CronDialog(
    current: KopiaCronConfig?,
    defaultUser: String,
    onSave: (schedule: String, hour: Int, user: String, target: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var schedule by remember { mutableStateOf(current?.schedule?.ifBlank { "daily" } ?: "daily") }
    var hourText by remember { mutableStateOf((current?.hour ?: 3).toString()) }
    var runUser by remember { mutableStateOf(current?.user?.ifBlank { defaultUser } ?: defaultUser) }
    var target by remember { mutableStateOf(current?.target.orEmpty()) }

    val hour = hourText.toIntOrNull()?.coerceIn(0, 23) ?: 3
    val valid = schedule == "off" || KopiaValidation.isUser(runUser.trim())

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Автобэкап по cron") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChipRow {
                    listOf(
                        "off" to "Отключить",
                        "hourly" to "Каждый час",
                        "6h" to "Каждые 6 ч",
                        "daily" to "Ежедневно",
                        "weekly" to "Еженедельно",
                    ).forEach { (id, label) ->
                        FilterChip(selected = schedule == id, onClick = { schedule = id }, label = { Text(label) })
                    }
                }
                if (schedule == "daily" || schedule == "weekly") {
                    OutlinedTextField(
                        value = hourText,
                        onValueChange = { hourText = it.filter(Char::isDigit).take(2) },
                        label = { Text("Час запуска (0–23)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (schedule != "off") {
                    OutlinedTextField(
                        value = runUser,
                        onValueChange = { runUser = it },
                        label = { Text("Пользователь запуска") },
                        singleLine = true,
                        isError = !KopiaValidation.isUser(runUser.trim()),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = target,
                        onValueChange = { target = it },
                        label = { Text("Путь (пусто — все источники --all)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onSave(schedule, hour, runUser.trim(), target.trim()) }) {
                Text("Сохранить")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    visible: Boolean,
    onToggleVisible: () -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton(onClick = onToggleVisible) {
                Icon(
                    if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = if (visible) "Скрыть" else "Показать",
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun NumField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter(Char::isDigit).take(4)) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}

@Composable
private fun CheckboxRow(checked: Boolean, onCheckedChange: (Boolean) -> Unit, label: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(label, style = MaterialTheme.typography.bodyMedium)
    }
}
