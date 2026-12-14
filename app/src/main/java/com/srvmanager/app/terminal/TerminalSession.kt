package com.srvmanager.app.terminal

import androidx.compose.runtime.mutableStateOf
import com.jcraft.jsch.ChannelShell
import com.srvmanager.app.ssh.SshManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Интерактивная SSH-сессия (канал shell с PTY), связанная с эмулятором. */
/** [initialCommand] — команда, которая вводится сразу после открытия shell (например, docker exec). */
class TerminalSession(
    val serverId: String,
    val sessionKey: String = serverId,
    private val initialCommand: String? = null,
) {
    enum class Status { IDLE, CONNECTING, CONNECTED, CLOSED, ERROR }

    val emulator = TerminalEmulator(80, 24)
    val status = MutableStateFlow(Status.IDLE)
    val error = MutableStateFlow<Throwable?>(null)
    val detectedPrompt = MutableStateFlow<PasswordPrompt?>(null)
    val promptBannerDismissed = MutableStateFlow(false)

    /** «Залипающие» модификаторы с панели дополнительных клавиш. */
    val ctrl = mutableStateOf(false)
    val alt = mutableStateOf(false)

    @Volatile
    var onScreenUpdate: (() -> Unit)? = null

    @Volatile
    var isReleased: Boolean = false
        private set

    val isKeepAliveNeeded: Boolean
        get() = !isReleased && (status.value == Status.CONNECTING || status.value == Status.CONNECTED)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writer: ExecutorService = Executors.newSingleThreadExecutor()
    private var readerJob: Job? = null
    private var resumeCheckJob: Job? = null

    @Volatile
    private var channel: ChannelShell? = null

    @Volatile
    private var output: OutputStream? = null

    @Volatile
    private var cols = 80

    @Volatile
    private var rows = 24

    @Volatile
    private var widthPx = 0

    @Volatile
    private var heightPx = 0

    @Volatile
    private var everConnected = false

    @Volatile
    private var droppedUnexpectedly = false

    init {
        emulator.responder = { bytes -> write(bytes) }
    }

    private fun setStatus(next: Status) {
        if (status.value != next) {
            status.value = next
            TerminalSessionManager.notifyStatusChanged()
        }
    }

    /** Вызывается View при изменении размера; первое измерение запускает подключение. */
    fun onViewSize(newCols: Int, newRows: Int, width: Int, height: Int) {
        cols = newCols
        rows = newRows
        widthPx = width
        heightPx = height
        emulator.resize(newCols, newRows)
        onScreenUpdate?.invoke()
        when (status.value) {
            Status.IDLE -> connect()
            Status.CONNECTED -> execute { channel?.setPtySize(newCols, newRows, width, height) }
            else -> Unit
        }
    }

    /** Номер текущего подключения: устаревшие корутины чтения не трогают состояние. */
    @Volatile
    private var generation = 0

    fun connect() {
        if (isReleased) return
        val current = status.value
        if (current == Status.CONNECTING || current == Status.CONNECTED) return
        droppedUnexpectedly = false
        setStatus(Status.CONNECTING)
        error.value = null
        val gen = ++generation
        readerJob = scope.launch {
            var opened: ChannelShell? = null
            var readIoError = false
            try {
                val (shell, input) = SshManager.withConnection(serverId) { it.openShell(cols, rows, widthPx, heightPx) }
                opened = shell
                if (gen != generation) return@launch
                channel = shell
                output = shell.outputStream
                everConnected = true
                setStatus(Status.CONNECTED)
                // Размер View мог измениться, пока открывался канал (анимация клавиатуры).
                execute { shell.setPtySize(cols, rows, widthPx, heightPx) }
                if (!initialCommand.isNullOrBlank()) writeText(initialCommand + "\r")
                val buffer = ByteArray(16 * 1024)
                while (isActive) {
                    val n = try {
                        input.read(buffer)
                    } catch (e: IOException) {
                        readIoError = true
                        -1
                    }
                    if (n < 0) break
                    if (n > 0) {
                        var hasNewline = false
                        for (i in 0 until n) {
                            if (buffer[i] == '\n'.code.toByte()) {
                                hasNewline = true
                                break
                            }
                        }
                        emulator.append(buffer, 0, n)
                        updatePasswordPrompt(hasNewline)
                        onScreenUpdate?.invoke()
                    }
                }
                if (gen == generation) {
                    val transportAlive = runCatching { shell.session?.isConnected == true }.getOrDefault(false)
                    droppedUnexpectedly = readIoError || !transportAlive
                    setStatus(Status.CLOSED)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == generation) {
                    droppedUnexpectedly = everConnected
                    error.value = e
                    setStatus(Status.ERROR)
                }
            } finally {
                if (gen == generation) {
                    output = null
                    channel = null
                    detectedPrompt.value = null
                    promptBannerDismissed.value = false
                }
                opened?.disconnect()
                onScreenUpdate?.invoke()
            }
        }
    }

    /**
     * Вызывается при возврате приложения на передний план (ON_RESUME):
     * проверяет живость соединения и автоматически переподключается при сетевом обрыве.
     */
    fun onAppResumed() {
        if (isReleased) return
        when (status.value) {
            Status.CONNECTED -> {
                if (resumeCheckJob?.isActive == true) return
                resumeCheckJob = scope.launch {
                    val alive = SshManager.pingConnection(serverId) && (channel?.isConnected == true)
                    if (!alive && !isReleased && status.value == Status.CONNECTED) {
                        appendSystemNotice("[соединение потеряно, переподключение…]")
                        reconnect(resetTransport = true)
                    } else if (alive) {
                        execute { channel?.setPtySize(cols, rows, widthPx, heightPx) }
                        onScreenUpdate?.invoke()
                    }
                }
            }
            Status.CLOSED, Status.ERROR -> {
                if (everConnected && droppedUnexpectedly) {
                    appendSystemNotice("[переподключение…]")
                    reconnect(resetTransport = true)
                }
            }
            else -> Unit
        }
    }

    private fun appendSystemNotice(text: String) {
        val bytes = "\r\n\u001b[90m$text\u001b[0m\r\n".toByteArray(Charsets.UTF_8)
        emulator.append(bytes, 0, bytes.size)
        onScreenUpdate?.invoke()
    }

    fun reconnect(resetTransport: Boolean = false) {
        if (isReleased) return
        generation++
        readerJob?.cancel()
        val old = channel
        channel = null
        output = null
        detectedPrompt.value = null
        promptBannerDismissed.value = false
        runCatching { old?.disconnect() }
        if (resetTransport) SshManager.dropTransport(serverId)
        setStatus(Status.IDLE)
        connect()
    }

    private fun updatePasswordPrompt(hasNewline: Boolean) {
        val (cur, prev) = emulator.cursorLines()
        val detected = SudoPromptDetector.detect(cur, prev)
        if (detected == null) {
            detectedPrompt.value = null
            promptBannerDismissed.value = false
        } else {
            val previous = detectedPrompt.value
            detectedPrompt.value = detected
            if (previous == null || hasNewline || detected != previous) {
                promptBannerDismissed.value = false
            }
        }
    }

    fun dismissPromptBanner() {
        promptBannerDismissed.value = true
    }

    /**
     * Отправляет пароль напрямую в поток терминала с переводом строки (без bracketed paste),
     * сбрасывая залипшие модификаторы Ctrl/Alt и скрывая баннер до следующего вывода сервера.
     */
    fun sendPassword(password: String) {
        ctrl.value = false
        alt.value = false
        promptBannerDismissed.value = true
        val clean = password.replace("\r", "").replace("\n", "")
        writeText(clean + "\r")
    }

    private fun execute(task: () -> Unit) {
        if (writer.isShutdown) return
        try {
            writer.execute {
                try {
                    task()
                } catch (e: Exception) {
                    // Канал закрыт — ошибка отобразится через статус сессии.
                }
            }
        } catch (e: Exception) {
            // Исполнитель уже остановлен.
        }
    }

    fun write(bytes: ByteArray) {
        execute {
            val out = output ?: return@execute
            out.write(bytes)
            out.flush()
        }
    }

    fun writeText(text: String) = write(text.toByteArray(Charsets.UTF_8))

    fun paste(text: String) {
        val normalized = text.replace("\r\n", "\r").replace('\n', '\r')
        if (emulator.bracketedPaste) writeText("\u001b[200~$normalized\u001b[201~") else writeText(normalized)
    }

    fun close() {
        TerminalSessionManager.closeSession(sessionKey)
    }

    internal fun closeInternal() {
        if (isReleased) return
        isReleased = true
        resumeCheckJob?.cancel()
        readerJob?.cancel()
        val old = channel
        channel = null
        output = null
        runCatching { old?.disconnect() }
        status.value = Status.CLOSED
        writer.shutdownNow()
        scope.cancel()
    }
}
