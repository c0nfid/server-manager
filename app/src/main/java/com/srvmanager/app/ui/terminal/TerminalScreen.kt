package com.srvmanager.app.ui.terminal

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.srvmanager.app.Graph
import com.srvmanager.app.Prefs
import com.srvmanager.app.ssh.SshManager
import com.srvmanager.app.terminal.PasswordPrompt
import com.srvmanager.app.terminal.TerminalColors
import com.srvmanager.app.terminal.TerminalSession
import com.srvmanager.app.terminal.TerminalSessionManager
import com.srvmanager.app.terminal.TerminalView
import com.srvmanager.app.ui.common.AppScaffold
import com.srvmanager.app.ui.common.ConfirmDialog
import com.srvmanager.app.ui.common.ErrorCard
import com.srvmanager.app.ui.common.copyToClipboard

class TerminalViewModel(serverId: String, private val initialCommand: String?) : ViewModel() {
    val session: TerminalSession = TerminalSessionManager.acquire(serverId, initialCommand)

    override fun onCleared() {
        // Разовые сессии (например, docker exec) закрываются при уходе с экрана;
        // основная консоль сервера продолжает жить в фоне через TerminalSessionManager.
        if (!initialCommand.isNullOrBlank()) session.close()
    }
}

/** Ссылка на View без участия в рекомпозиции. */
private class ViewRef {
    var view: TerminalView? = null
}

private sealed interface ExtraKey {
    val label: String

    data class Special(override val label: String, val keyCode: Int) : ExtraKey
    data class Chars(override val label: String, val text: String) : ExtraKey
    data object Ctrl : ExtraKey {
        override val label = "CTRL"
    }
    data object Alt : ExtraKey {
        override val label = "ALT"
    }
}

private val EXTRA_KEYS: List<ExtraKey> = listOf(
    ExtraKey.Special("ESC", KeyEvent.KEYCODE_ESCAPE),
    ExtraKey.Ctrl,
    ExtraKey.Alt,
    ExtraKey.Special("TAB", KeyEvent.KEYCODE_TAB),
    ExtraKey.Special("←", KeyEvent.KEYCODE_DPAD_LEFT),
    ExtraKey.Special("↓", KeyEvent.KEYCODE_DPAD_DOWN),
    ExtraKey.Special("↑", KeyEvent.KEYCODE_DPAD_UP),
    ExtraKey.Special("→", KeyEvent.KEYCODE_DPAD_RIGHT),
    ExtraKey.Chars("-", "-"),
    ExtraKey.Chars("/", "/"),
    ExtraKey.Chars("|", "|"),
    ExtraKey.Chars("~", "~"),
    ExtraKey.Special("HOME", KeyEvent.KEYCODE_MOVE_HOME),
    ExtraKey.Special("END", KeyEvent.KEYCODE_MOVE_END),
    ExtraKey.Special("PGUP", KeyEvent.KEYCODE_PAGE_UP),
    ExtraKey.Special("PGDN", KeyEvent.KEYCODE_PAGE_DOWN),
    ExtraKey.Special("DEL", KeyEvent.KEYCODE_FORWARD_DEL),
    ExtraKey.Special("F1", KeyEvent.KEYCODE_F1),
    ExtraKey.Special("F2", KeyEvent.KEYCODE_F2),
    ExtraKey.Special("F3", KeyEvent.KEYCODE_F3),
    ExtraKey.Special("F4", KeyEvent.KEYCODE_F4),
    ExtraKey.Special("F5", KeyEvent.KEYCODE_F5),
    ExtraKey.Special("F6", KeyEvent.KEYCODE_F6),
    ExtraKey.Special("F7", KeyEvent.KEYCODE_F7),
    ExtraKey.Special("F8", KeyEvent.KEYCODE_F8),
    ExtraKey.Special("F9", KeyEvent.KEYCODE_F9),
    ExtraKey.Special("F10", KeyEvent.KEYCODE_F10),
    ExtraKey.Special("F11", KeyEvent.KEYCODE_F11),
    ExtraKey.Special("F12", KeyEvent.KEYCODE_F12),
)

@Composable
fun TerminalScreen(serverId: String, onBack: () -> Unit, initialCommand: String? = null) {
    val vm: TerminalViewModel = viewModel(key = "terminal-$serverId-${initialCommand.hashCode()}") {
        TerminalViewModel(serverId, initialCommand)
    }
    val session = vm.session
    val status by session.status.collectAsStateWithLifecycle()
    val error by session.error.collectAsStateWithLifecycle()
    val detectedPrompt by session.detectedPrompt.collectAsStateWithLifecycle()
    val promptBannerDismissed by session.promptBannerDismissed.collectAsStateWithLifecycle()
    val data by Graph.repo.data.collectAsStateWithLifecycle()
    val server = remember(data, serverId) { data.servers.firstOrNull { it.id == serverId } }
    val context = LocalContext.current
    val viewRef = remember { ViewRef() }
    var menu by remember { mutableStateOf(false) }
    var showManualConfirm by remember { mutableStateOf(false) }
    var showPasswordDialog by remember { mutableStateOf(false) }
    var passwordDialogWarnNoPrompt by remember { mutableStateOf(false) }
    var passwordDialogAfterFailure by remember { mutableStateOf(false) }
    var lastPrompt by remember { mutableStateOf<PasswordPrompt?>(null) }
    if (detectedPrompt != null) lastPrompt = detectedPrompt
    var selectedText by remember { mutableStateOf<String?>(null) }
    val hasSelection = selectedText != null

    BackHandler(enabled = hasSelection) { viewRef.view?.clearSelection() }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, session) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) session.onAppResumed()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !Prefs.notifPermissionAsked) {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            if (!granted) {
                Prefs.notifPermissionAsked = true
                notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val canUseElevation = server != null && !server.isRoot
    val savedPassword = server?.effectiveElevationPassword.orEmpty()
    val passwordTarget = server?.elevationPasswordLabel ?: "sudo"
    val showPromptBanner = canUseElevation &&
        status == TerminalSession.Status.CONNECTED &&
        detectedPrompt != null &&
        !promptBannerDismissed

    val statusText = when (status) {
        TerminalSession.Status.IDLE, TerminalSession.Status.CONNECTING -> "подключение…"
        TerminalSession.Status.CONNECTED -> server?.address.orEmpty()
        TerminalSession.Status.CLOSED -> "сессия завершена"
        TerminalSession.Status.ERROR -> "ошибка"
    }

    fun paste() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val text = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
        if (!text.isNullOrEmpty()) session.paste(text)
    }

    fun changeFont(delta: Float) {
        val view = viewRef.view ?: return
        view.setFontSize(view.fontSizeSp + delta)
        Prefs.terminalFontSp = view.fontSizeSp
    }

    fun sendPasswordToTerminal(pwd: String) {
        viewRef.view?.scrollToBottom()
        session.sendPassword(pwd)
    }

    fun openPasswordDialog(warnNoPrompt: Boolean, afterFailure: Boolean) {
        passwordDialogWarnNoPrompt = warnNoPrompt
        passwordDialogAfterFailure = afterFailure
        showPasswordDialog = true
    }

    AppScaffold(
        title = server?.displayName ?: "Терминал",
        subtitle = statusText,
        onBack = onBack,
        actions = {
            IconButton(onClick = { paste() }) { Icon(Icons.Filled.ContentPaste, contentDescription = "Вставить") }
            IconButton(onClick = { viewRef.view?.showKeyboard() }) {
                Icon(Icons.Filled.Keyboard, contentDescription = "Клавиатура")
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Ещё") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (canUseElevation) {
                        DropdownMenuItem(
                            text = { Text("Ввести пароль $passwordTarget") },
                            enabled = status == TerminalSession.Status.CONNECTED,
                            onClick = {
                                menu = false
                                val hasPrompt = detectedPrompt != null
                                if (savedPassword.isNotEmpty()) {
                                    if (hasPrompt) {
                                        sendPasswordToTerminal(savedPassword)
                                    } else {
                                        showManualConfirm = true
                                    }
                                } else {
                                    openPasswordDialog(
                                        warnNoPrompt = !hasPrompt,
                                        afterFailure = detectedPrompt?.retryAfterFailure == true,
                                    )
                                }
                            },
                        )
                    }
                    DropdownMenuItem(text = { Text("Выделить текст") }, onClick = {
                        menu = false
                        viewRef.view?.startSelection()
                    })
                    DropdownMenuItem(text = { Text("Крупнее шрифт") }, onClick = { changeFont(1f) })
                    DropdownMenuItem(text = { Text("Мельче шрифт") }, onClick = { changeFont(-1f) })
                    DropdownMenuItem(text = { Text("Копировать экран") }, onClick = {
                        menu = false
                        copyToClipboard(context, "terminal", session.emulator.screenText())
                    })
                    DropdownMenuItem(text = { Text("Копировать весь вывод") }, onClick = {
                        menu = false
                        copyToClipboard(context, "terminal", session.emulator.fullText())
                    })
                    DropdownMenuItem(text = { Text("Переподключиться") }, onClick = {
                        menu = false
                        session.reconnect(resetTransport = true)
                    })
                    DropdownMenuItem(text = { Text("Завершить сессию") }, onClick = {
                        menu = false
                        session.close()
                        onBack()
                    })
                    DropdownMenuItem(text = { Text("Скрыть клавиатуру") }, onClick = {
                        menu = false
                        viewRef.view?.hideKeyboard()
                    })
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).background(Color(TerminalColors.BACKGROUND))) {
            if (status == TerminalSession.Status.CONNECTING || status == TerminalSession.Status.IDLE) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            val err = error
            if (status == TerminalSession.Status.ERROR && err != null) {
                ErrorCard(err, onRetry = { session.reconnect(resetTransport = true) }, modifier = Modifier.padding(8.dp))
            }
            if (status == TerminalSession.Status.CLOSED) {
                Row(
                    Modifier.fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Сессия завершена", color = Color(TerminalColors.FOREGROUND))
                    Button(onClick = { session.reconnect(resetTransport = true) }) { Text("Переподключиться") }
                }
            }
            AndroidView(
                factory = { ctx ->
                    TerminalView(ctx).apply {
                        setFontSize(Prefs.terminalFontSp)
                        onFontSizeChanged = { Prefs.terminalFontSp = it }
                        onSelectionChanged = { selectedText = it }
                        attach(session)
                        viewRef.view = this
                        post { showKeyboard() }
                    }
                },
                update = {
                    it.onSelectionChanged = { text -> selectedText = text }
                    it.attach(session)
                },
                onRelease = {
                    it.onSelectionChanged = null
                    it.detach()
                    if (viewRef.view === it) viewRef.view = null
                },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
            AnimatedVisibility(visible = hasSelection) {
                val text = selectedText.orEmpty()
                SelectionActionBar(
                    selectedText = text,
                    onSelectLine = { viewRef.view?.expandSelectionToLines() },
                    onCopy = {
                        if (text.isNotEmpty()) copyToClipboard(context, "terminal", text)
                        viewRef.view?.clearSelection()
                    },
                    onDismiss = { viewRef.view?.clearSelection() },
                )
            }
            AnimatedVisibility(visible = !hasSelection && showPromptBanner) {
                val prompt = lastPrompt
                if (prompt != null) {
                    SudoPromptBanner(
                        prompt = prompt,
                        passwordTarget = passwordTarget,
                        hasSavedPassword = savedPassword.isNotEmpty(),
                        onSendSaved = { sendPasswordToTerminal(savedPassword) },
                        onEnterCustom = {
                            openPasswordDialog(warnNoPrompt = false, afterFailure = prompt.retryAfterFailure)
                        },
                        onDismiss = { session.dismissPromptBanner() },
                    )
                }
            }
            ExtraKeysBar(
                session = session,
                onSpecial = { code -> viewRef.view?.sendKey(code, ctrl = false, alt = false, shift = false) },
                onText = { text -> viewRef.view?.inputText(text) },
            )
        }
    }

    if (showManualConfirm && status == TerminalSession.Status.CONNECTED) {
        ConfirmDialog(
            title = "Запрос пароля не обнаружен",
            text = "На экране терминала не найдено приглашение ввода пароля. " +
                "Если сейчас открыта командная строка или редактор, " +
                "пароль $passwordTarget напечатается открытым текстом. Отправить всё равно?",
            confirmText = "Отправить",
            destructive = true,
            onConfirm = { sendPasswordToTerminal(savedPassword) },
            onDismiss = { showManualConfirm = false },
        )
    }

    if (showPasswordDialog && status == TerminalSession.Status.CONNECTED) {
        SudoPasswordDialog(
            passwordTarget = passwordTarget,
            hasSavedPassword = savedPassword.isNotEmpty(),
            warnNoPrompt = passwordDialogWarnNoPrompt,
            afterFailure = passwordDialogAfterFailure,
            onSubmit = { pwd, save ->
                if (save) {
                    Graph.repo.updateServer(serverId) { it.copy(elevationPassword = pwd) }
                    SshManager.refreshCachedServer(serverId)
                }
                sendPasswordToTerminal(pwd)
                showPasswordDialog = false
            },
            onDismiss = { showPasswordDialog = false },
        )
    }
}

@Composable
private fun SelectionActionBar(
    selectedText: String,
    onSelectLine: () -> Unit,
    onCopy: () -> Unit,
    onDismiss: () -> Unit,
) {
    val preview = selectedText.replace('\n', ' ').trim()
    Surface(color = Color(0xFF232A36)) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                Icons.Filled.ContentCopy,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Выделено: ${selectedText.length} симв.",
                    color = Color(0xFFE6E6E6),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (preview.isNotEmpty()) {
                    Text(
                        text = preview,
                        color = Color(0xFFA8B0BC),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            TextButton(
                onClick = onSelectLine,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                modifier = Modifier.height(34.dp),
            ) {
                Text("Строка", fontSize = 13.sp, color = Color(0xFFC5C8C6))
            }
            Button(
                onClick = onCopy,
                enabled = selectedText.isNotEmpty(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(34.dp),
            ) {
                Text("Копировать", fontSize = 13.sp)
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "Снять выделение",
                    tint = Color(0xFFA8B0BC),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun SudoPromptBanner(
    prompt: PasswordPrompt,
    passwordTarget: String,
    hasSavedPassword: Boolean,
    onSendSaved: () -> Unit,
    onEnterCustom: () -> Unit,
    onDismiss: () -> Unit,
) {
    val failed = prompt.retryAfterFailure
    val bgColor = if (failed) Color(0xFF3B2426) else Color(0xFF232A36)
    val accentColor = if (failed) Color(0xFFFFB4AB) else MaterialTheme.colorScheme.primary
    Surface(color = bgColor) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                Icons.Filled.VpnKey,
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(18.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (failed) "Пароль не подошёл" else "Запрос пароля $passwordTarget",
                    color = if (failed) Color(0xFFFFB4AB) else Color(0xFFE6E6E6),
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = prompt.line,
                    color = Color(0xFFA8B0BC),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (hasSavedPassword && !failed) {
                IconButton(onClick = onEnterCustom, modifier = Modifier.size(34.dp)) {
                    Icon(
                        Icons.Filled.Edit,
                        contentDescription = "Ввести другой пароль",
                        tint = Color(0xFFC5C8C6),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            Button(
                onClick = { if (hasSavedPassword && !failed) onSendSaved() else onEnterCustom() },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(34.dp),
            ) {
                Text(
                    when {
                        failed -> "Другой"
                        hasSavedPassword -> "Ввести"
                        else -> "Задать"
                    },
                    fontSize = 13.sp,
                )
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "Скрыть",
                    tint = Color(0xFFA8B0BC),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun SudoPasswordDialog(
    passwordTarget: String,
    hasSavedPassword: Boolean,
    warnNoPrompt: Boolean,
    afterFailure: Boolean,
    onSubmit: (password: String, save: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var saveToServer by remember { mutableStateOf(!hasSavedPassword || afterFailure) }

    fun submit() {
        if (password.isNotEmpty()) onSubmit(password, saveToServer)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Пароль $passwordTarget") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (warnNoPrompt) {
                    Text(
                        "Запрос пароля на экране не обнаружен. Если сейчас открыта командная строка или редактор, " +
                            "пароль напечатается открытым текстом.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else if (afterFailure) {
                    Text(
                        "Предыдущий пароль не подошёл. Введите другой пароль.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Пароль $passwordTarget") },
                    singleLine = true,
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    trailingIcon = {
                        IconButton(onClick = { showPassword = !showPassword }) {
                            Icon(
                                if (showPassword) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (showPassword) "Скрыть" else "Показать",
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { saveToServer = !saveToServer },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = saveToServer,
                        onCheckedChange = { saveToServer = it },
                    )
                    Text(
                        "Сохранить в настройках сервера",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = password.isNotEmpty(), onClick = { submit() }) {
                Text("Отправить")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        },
    )
}

@Composable
private fun ExtraKeysBar(session: TerminalSession, onSpecial: (Int) -> Unit, onText: (String) -> Unit) {
    val ctrl by session.ctrl
    val alt by session.alt
    Surface(color = Color(0xFF22252B)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            EXTRA_KEYS.forEach { key ->
                val active = (key is ExtraKey.Ctrl && ctrl) || (key is ExtraKey.Alt && alt)
                Box(
                    Modifier
                        .padding(horizontal = 2.dp, vertical = 4.dp)
                        .widthIn(min = 44.dp)
                        .height(36.dp)
                        .background(
                            if (active) MaterialTheme.colorScheme.primary else Color(0xFF30343B),
                            MaterialTheme.shapes.small,
                        )
                        .clickable {
                            when (key) {
                                is ExtraKey.Special -> onSpecial(key.keyCode)
                                is ExtraKey.Chars -> onText(key.text)
                                ExtraKey.Ctrl -> {
                                    session.ctrl.value = !session.ctrl.value
                                }
                                ExtraKey.Alt -> {
                                    session.alt.value = !session.alt.value
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        key.label,
                        color = if (active) MaterialTheme.colorScheme.onPrimary else Color(0xFFE6E6E6),
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                }
            }
        }
    }
}
