package com.srvmanager.app.ssh

import android.os.SystemClock
import android.util.Base64
import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.jcraft.jsch.SocketFactory
import com.jcraft.jsch.UserInfo
import com.srvmanager.app.Graph
import com.srvmanager.app.data.AuthType
import com.srvmanager.app.data.Elevation
import com.srvmanager.app.data.Server
import com.srvmanager.app.data.SshKey
import com.srvmanager.app.tasks.TaskOutputSink
import com.srvmanager.app.terminal.TerminalSessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

data class ExecResult(val exitCode: Int, val stdout: String, val stderr: String) {
    val ok: Boolean get() = exitCode == 0

    val combined: String
        get() = listOf(stdout.trimEnd(), stderr.trimEnd()).filter { it.isNotEmpty() }.joinToString("\n")
}

/** Ключ хоста не совпадает с сохранённым: возможна переустановка сервера или MITM. */
class HostKeyMismatchException(
    val serverId: String,
    val keyBase64: String,
    val keyType: String,
    val fingerprint: String,
    val expectedFingerprint: String?,
) : Exception("Ключ хоста изменился")

class SudoException(message: String) : Exception(message)

enum class AuthMode { AUTO, PASSWORD_ONLY, KEY_ONLY }

data class HostKeyInfo(val base64: String, val type: String, val fingerprint: String)

object HostKeys {
    fun fingerprint(blob: ByteArray): String =
        "SHA256:" + Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(blob),
            Base64.NO_WRAP or Base64.NO_PADDING,
        )

    /** Тип ключа — первая строка SSH-blob, например "ssh-ed25519". */
    fun keyType(blob: ByteArray): String {
        if (blob.size < 4) return "unknown"
        val len = ((blob[0].toInt() and 0xFF) shl 24) or ((blob[1].toInt() and 0xFF) shl 16) or
            ((blob[2].toInt() and 0xFF) shl 8) or (blob[3].toInt() and 0xFF)
        if (len <= 0 || 4 + len > blob.size) return "unknown"
        return String(blob, 4, len, Charsets.US_ASCII)
    }

    fun info(blob: ByteArray) = HostKeyInfo(
        base64 = Base64.encodeToString(blob, Base64.NO_WRAP),
        type = keyType(blob),
        fingerprint = fingerprint(blob),
    )

    /** Пользователь подтвердил новый ключ хоста. */
    fun trust(e: HostKeyMismatchException) {
        Graph.repo.updateServer(e.serverId) {
            it.copy(hostKey = e.keyBase64, hostKeyType = e.keyType, hostKeyFingerprint = e.fingerprint)
        }
        SshManager.disconnect(e.serverId)
    }
}

/**
 * Trust-on-first-use: при отсутствии сохранённого ключа принимает любой и запоминает его,
 * иначе требует точного совпадения. Проверка выполняется до аутентификации,
 * поэтому пароль не уходит на подменённый сервер.
 */
private class TofuHostKeyRepository(private val expected: String?) : HostKeyRepository {
    @Volatile
    var presentedKey: ByteArray? = null

    @Volatile
    var mismatch = false

    override fun check(host: String?, key: ByteArray?): Int {
        if (key == null) return HostKeyRepository.NOT_INCLUDED
        presentedKey = key.copyOf()
        val b64 = Base64.encodeToString(key, Base64.NO_WRAP)
        return if (expected.isNullOrEmpty() || expected == b64) {
            HostKeyRepository.OK
        } else {
            mismatch = true
            HostKeyRepository.CHANGED
        }
    }

    override fun add(hostkey: HostKey?, ui: UserInfo?) {}
    override fun remove(host: String?, type: String?) {}
    override fun remove(host: String?, type: String?, key: ByteArray?) {}
    override fun getKnownHostsRepositoryID(): String = "srvmanager"
    override fun getHostKey(): Array<HostKey> = emptyArray()
    override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
}

/**
 * Дублирует байты в буфер результата и построчно отправляет готовые UTF-8 строки в колбэк [onLine],
 * чтобы фоновые задачи видели живой вывод команды в реальном времени.
 */
private class LineForwardingOutputStream(
    private val raw: ByteArrayOutputStream?,
    private val onLine: (String) -> Unit,
) : OutputStream() {
    private val lineBuf = ByteArrayOutputStream(256)

    @Synchronized
    override fun write(b: Int) {
        raw?.write(b)
        if (b == '\n'.code || b == '\r'.code) {
            flushLine()
        } else {
            lineBuf.write(b)
            if (lineBuf.size() >= 2048) flushLine()
        }
    }

    @Synchronized
    override fun write(b: ByteArray, off: Int, len: Int) {
        if (len <= 0) return
        raw?.write(b, off, len)
        var start = off
        val end = off + len
        var i = off
        while (i < end) {
            val v = b[i].toInt()
            if (v == '\n'.code || v == '\r'.code) {
                if (i > start) lineBuf.write(b, start, i - start)
                flushLine()
                start = i + 1
            }
            i++
        }
        if (start < end) {
            lineBuf.write(b, start, end - start)
            if (lineBuf.size() >= 2048) flushLine()
        }
    }

    @Synchronized
    override fun flush() {
        raw?.flush()
    }

    @Synchronized
    override fun close() {
        flushLine()
        raw?.close()
    }

    private fun flushLine() {
        if (lineBuf.size() == 0) return
        val text = String(lineBuf.toByteArray(), Charsets.UTF_8)
        lineBuf.reset()
        onLine(text)
    }
}

class SshConnection internal constructor(@Volatile var server: Server, internal val session: Session) {
    val isConnected: Boolean get() = session.isConnected

    val serverVersion: String? get() = session.serverVersion

    /** Выполняет команду через exec-канал и собирает stdout/stderr/код выхода (стримит строки в [TaskOutputSink]). */
    suspend fun exec(command: String, stdin: ByteArray? = null, timeoutMs: Long = 120_000): ExecResult =
        withContext(Dispatchers.IO) {
            val sink = currentCoroutineContext()[TaskOutputSink]
            val channel = session.openChannel("exec") as ChannelExec
            val out = ByteArrayOutputStream()
            val err = ByteArrayOutputStream()
            val outTarget: OutputStream = if (sink != null) LineForwardingOutputStream(out, sink.append) else out
            val errTarget: OutputStream = if (sink != null) LineForwardingOutputStream(err, sink.append) else err
            try {
                channel.setCommand(command)
                channel.setOutputStream(outTarget, true)
                channel.setErrStream(errTarget, true)
                channel.connect(15_000)
                try {
                    // Закрытие потока отправляет EOF, команды не будут ждать ввода.
                    channel.outputStream.use { os ->
                        if (stdin != null) {
                            os.write(stdin)
                            os.flush()
                        }
                    }
                } catch (e: IOException) {
                    // Команда могла завершиться раньше, чем мы успели записать stdin.
                }
                val deadline = SystemClock.elapsedRealtime() + timeoutMs
                while (!channel.isClosed) {
                    if (SystemClock.elapsedRealtime() > deadline) {
                        throw IOException("Команда не завершилась за ${timeoutMs / 1000} с")
                    }
                    delay(40)
                }
                runCatching { outTarget.close() }
                runCatching { errTarget.close() }
                ExecResult(
                    exitCode = channel.exitStatus,
                    stdout = String(out.toByteArray(), Charsets.UTF_8),
                    stderr = String(err.toByteArray(), Charsets.UTF_8),
                )
            } finally {
                channel.disconnect()
            }
        }

    /**
     * Запускает POSIX-скрипт независимо от login shell пользователя: текст передаётся в base64
     * и исполняется через `sh -c 'eval ...'` со stdin=/dev/null. При [asRoot] root получается
     * способом из настроек сервера ([Server.elevation]): sudo (пароль через stdin) или su (через PTY).
     */
    suspend fun runScript(script: String, asRoot: Boolean = false, timeoutMs: Long = 120_000): ExecResult {
        val b64 = Base64.encodeToString(script.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        val inner = Sh.quote("eval \"\$(echo $b64 | base64 -d)\" </dev/null")
        if (!asRoot || server.isRoot) return exec("sh -c $inner", null, timeoutMs)
        return when (server.elevation) {
            Elevation.SUDO_SU -> runSudoSu(inner, timeoutMs)
            Elevation.SUDO -> runSudo(inner, timeoutMs)
            Elevation.SU -> runSu(inner, timeoutMs)
        }
    }

    /**
     * `sudo su`, затем команда от root. Скрипт подаётся root-оболочке через stdin,
     * поэтому подходит даже правило sudoers, разрешающее только `su` без аргументов.
     * Сначала без пароля (NOPASSWD); если sudo попросит пароль — с паролем sudo/входа.
     */
    private suspend fun runSudoSu(inner: String, timeoutMs: Long): ExecResult {
        val payload = "exec sh -c $inner\n"
        var result = exec("env LC_ALL=C sudo -n su", payload.toByteArray(Charsets.UTF_8), timeoutMs)
        if (!result.ok && result.stderr.contains("password is required")) {
            val password = server.effectiveElevationPassword
            if (password.isEmpty()) {
                throw SudoException("sudo su запросил пароль: укажите пароль sudo в настройках сервера (раздел «Права root»)")
            }
            // sudo -S читает из stdin ровно одну строку с паролем, остальное получает оболочка root.
            result = exec("env LC_ALL=C sudo -S -p '' su", (password + "\n" + payload).toByteArray(Charsets.UTF_8), timeoutMs)
        }
        checkSudo(result)
        return result
    }

    private suspend fun runSudo(inner: String, timeoutMs: Long): ExecResult {
        val password = server.effectiveElevationPassword
        val result = if (password.isNotEmpty()) {
            exec("env LC_ALL=C sudo -S -p '' sh -c $inner", (password + "\n").toByteArray(Charsets.UTF_8), timeoutMs)
        } else {
            exec("env LC_ALL=C sudo -n sh -c $inner", null, timeoutMs)
        }
        if (!result.ok && result.stderr.contains("not allowed to execute")) {
            // Прямой sudo запрещён правилами sudoers — пробуем `sudo su`.
            return runSudoSu(inner, timeoutMs)
        }
        if (!result.ok && password.isNotEmpty() && result.stderr.requiresTty()) {
            // sudo с requiretty: повторяем в терминале с уникальным приглашением.
            val retry = execWithPassword(
                command = "env LC_ALL=C sudo -p ${Sh.quote(SUDO_PROMPT)} sh -c $inner",
                password = password,
                requirePrompt = false,
                isPrompt = { it.contains(SUDO_PROMPT) },
                timeoutMs = timeoutMs,
            )
            checkSudo(retry.copy(stderr = retry.stdout))
            return retry
        }
        checkSudo(result)
        return result
    }

    /** su читает пароль только с терминала, поэтому команда выполняется в PTY. */
    private suspend fun runSu(inner: String, timeoutMs: Long): ExecResult {
        val rootPassword = server.effectiveElevationPassword
        if (rootPassword.isEmpty()) {
            throw SudoException("Для su нужен пароль root: укажите его в настройках сервера (раздел «Права root»)")
        }
        val result = execWithPassword(
            command = "env LC_ALL=C su -c ${Sh.quote("sh -c $inner")} root",
            password = rootPassword,
            requirePrompt = true,
            isPrompt = { it.trimEnd().endsWith(":") },
            timeoutMs = timeoutMs,
        )
        checkSu(result)
        return result
    }

    /**
     * Выполняет команду в PTY: ждёт приглашение пароля ([isPrompt]), один раз отправляет [password]
     * и собирает вывод. В PTY stdout и stderr объединены, поэтому весь вывод попадает в stdout.
     */
    private suspend fun execWithPassword(
        command: String,
        password: String,
        requirePrompt: Boolean,
        isPrompt: (String) -> Boolean,
        timeoutMs: Long,
    ): ExecResult = withContext(Dispatchers.IO) {
        val sink = currentCoroutineContext()[TaskOutputSink]
        val channel = session.openChannel("exec") as ChannelExec
        try {
            channel.setCommand(command)
            channel.setPty(true)
            channel.setPtyType("dumb", 512, 50, 0, 0)
            val input = channel.inputStream
            channel.connect(15_000)
            val output = channel.outputStream
            val collected = ByteArrayOutputStream()
            val liveStream = sink?.let { LineForwardingOutputStream(null, it.append) }
            val chunk = ByteArray(8192)
            var sent = false
            fun drain() {
                while (input.available() > 0) {
                    val n = input.read(chunk)
                    if (n <= 0) break
                    collected.write(chunk, 0, n)
                    if (sent) liveStream?.write(chunk, 0, n)
                }
            }

            val promptDeadline = SystemClock.elapsedRealtime() + 15_000
            while (!sent && !channel.isClosed && SystemClock.elapsedRealtime() < promptDeadline) {
                drain()
                if (isPrompt(String(collected.toByteArray(), Charsets.UTF_8))) {
                    output.write((password + "\n").toByteArray(Charsets.UTF_8))
                    output.flush()
                    collected.reset()
                    sent = true
                } else {
                    delay(30)
                }
            }
            if (!sent && requirePrompt && !channel.isClosed) {
                throw IOException("Не дождались запроса пароля: ${String(collected.toByteArray(), Charsets.UTF_8).takeLast(200)}")
            }

            val deadline = SystemClock.elapsedRealtime() + timeoutMs
            while (!channel.isClosed) {
                drain()
                if (SystemClock.elapsedRealtime() > deadline) {
                    throw IOException("Команда не завершилась за ${timeoutMs / 1000} с")
                }
                delay(40)
            }
            drain()
            runCatching { liveStream?.close() }
            val text = String(collected.toByteArray(), Charsets.UTF_8)
                .replace("\r\n", "\n")
                .replace('\r', '\n')
                .trimStart('\n')
            ExecResult(channel.exitStatus, text, "")
        } finally {
            channel.disconnect()
        }
    }

    private fun String.requiresTty(): Boolean =
        contains("a terminal is required") || contains("must have a tty") || contains("no tty present")

    private fun checkSudo(result: ExecResult) {
        if (result.ok) return
        val err = result.stderr
        val user = server.username
        val message = when {
            result.exitCode == 127 && err.contains("sudo") ->
                "На сервере нет sudo. В настройках сервера выберите «su» и укажите пароль root."
            err.contains("incorrect password", ignoreCase = true) || err.contains("Sorry, try again") ->
                "sudo: неверный пароль пользователя $user. Укажите пароль sudo в настройках сервера."
            err.contains("a password is required") || err.contains("no password was provided") ->
                "sudo требует пароль: сохраните пароль пользователя $user в настройках сервера"
            err.contains("is not in the sudoers") || err.contains("not allowed to execute") ||
                err.contains("may not run sudo") ->
                "Пользователь $user не имеет прав sudo. Выберите «su» и укажите пароль root, " +
                    "либо добавьте пользователя в группу sudo (usermod -aG sudo $user)."
            err.requiresTty() -> "sudo требует терминал (requiretty) и пароль"
            else -> null
        }
        if (message != null) throw SudoException(message)
    }

    private fun checkSu(result: ExecResult) {
        if (result.ok) return
        val out = result.stdout
        val message = when {
            out.contains("Authentication failure", ignoreCase = true) || out.contains("incorrect password", ignoreCase = true) ->
                "su: неверный пароль root. На Ubuntu у root по умолчанию нет пароля — там используйте sudo."
            out.contains("does not exist") || out.contains("unknown user", ignoreCase = true) -> "su: пользователь root не найден"
            out.contains("Permission denied") && out.contains("su") -> "su: запуск запрещён для пользователя ${server.username}"
            result.exitCode == 127 && out.contains("su") -> "На сервере нет su"
            else -> null
        }
        if (message != null) throw SudoException(message)
    }

    /** Проверяет, что выбранный способ действительно даёт root. */
    suspend fun checkRoot(): String {
        val r = runScript("id -u", asRoot = true, timeoutMs = 30_000)
        val uid = r.stdout.lines().map { it.trim() }.lastOrNull { it.isNotEmpty() }
        if (!r.ok || uid != "0") {
            throw SudoException("Права root не получены (код ${r.exitCode}): ${r.combined.take(300).ifBlank { "нет вывода" }}")
        }
        return "Права root получены: ${server.elevationLabel}"
    }

    suspend fun openSftp(): ChannelSftp = withContext(Dispatchers.IO) {
        (session.openChannel("sftp") as ChannelSftp).also { it.connect(15_000) }
    }

    suspend fun openShell(cols: Int, rows: Int, widthPx: Int, heightPx: Int): Pair<ChannelShell, InputStream> =
        withContext(Dispatchers.IO) {
            val channel = session.openChannel("shell") as ChannelShell
            channel.setPtyType("xterm-256color", cols, rows, widthPx, heightPx)
            // Поток нужно получить до connect(), иначе начало вывода будет потеряно.
            val input = channel.inputStream
            channel.connect(15_000)
            channel to input
        }

    suspend fun sendKeepAlive(): Boolean = withContext(Dispatchers.IO) {
        if (!session.isConnected) return@withContext false
        try {
            session.sendKeepAliveMsg()
            session.isConnected
        } catch (e: Exception) {
            false
        }
    }

    fun disconnect() {
        runCatching { session.disconnect() }
    }
}

/** Включает TCP SO_KEEPALIVE и TCP_NODELAY на SSH-сокетах для устойчивости в фоне и мобильных сетях. */
private object KeepAliveSocketFactory : SocketFactory {
    override fun createSocket(host: String, port: Int): Socket =
        Socket(host, port).apply {
            keepAlive = true
            tcpNoDelay = true
        }

    override fun getInputStream(socket: Socket): InputStream = socket.getInputStream()

    override fun getOutputStream(socket: Socket): OutputStream = socket.getOutputStream()
}

data class ConnectionTest(val latencyMs: Long, val serverVersion: String?, val hostKey: HostKeyInfo?)

/** Уникальное приглашение sudo в режиме PTY — не спутать с выводом команды. */
private const val SUDO_PROMPT = "[srvmanager-sudo-password]:"

object SshManager {
    private val connections = ConcurrentHashMap<String, SshConnection>()
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val _active = MutableStateFlow<Set<String>>(emptySet())

    /** Идентификаторы серверов с открытой SSH-сессией. */
    val active: StateFlow<Set<String>> = _active.asStateFlow()

    /** Общая (переиспользуемая) сессия для сервера из репозитория. */
    suspend fun connection(serverId: String): SshConnection {
        val mutex = locks.getOrPut(serverId) { Mutex() }
        return mutex.withLock {
            val existing = connections[serverId]
            if (existing != null && existing.isConnected) {
                existing
            } else {
                markDisconnected(serverId)
                val server = Graph.repo.server(serverId) ?: throw IllegalStateException("Сервер не найден")
                val opened = openSession(server, AuthMode.AUTO)
                SshConnection(server, opened.session).also {
                    connections[serverId] = it
                    _active.update { set -> set + serverId }
                }
            }
        }
    }

    /** Выполняет блок с общей сессией; если сессия успела оборваться, переподключается один раз. */
    suspend fun <T> withConnection(serverId: String, block: suspend (SshConnection) -> T): T {
        val conn = connection(serverId)
        return try {
            block(conn)
        } catch (e: JSchException) {
            if (!conn.isConnected && e.message?.contains("session is down") == true) {
                markDisconnected(serverId)
                block(connection(serverId))
            } else {
                if (!conn.isConnected) markDisconnected(serverId)
                throw e
            }
        }
    }

    private fun markDisconnected(serverId: String) {
        connections.remove(serverId)?.disconnect()
        _active.update { it - serverId }
    }

    fun disconnect(serverId: String) {
        TerminalSessionManager.closeForServer(serverId)
        markDisconnected(serverId)
    }

    /** Сбрасывает только SSH-транспорт без закрытия объекта TerminalSession (для переподключения). */
    fun dropTransport(serverId: String) = markDisconnected(serverId)

    /** Проверяет, жива ли кэшированная SSH-сессия, отправкой keep-alive. */
    suspend fun pingConnection(serverId: String): Boolean {
        val conn = connections[serverId] ?: return false
        val alive = conn.sendKeepAlive()
        if (!alive) markDisconnected(serverId)
        return alive
    }

    /** Обновляет данные сервера в активной сессии без разрыва соединения (например, после сохранения пароля sudo). */
    fun refreshCachedServer(serverId: String) {
        val fresh = Graph.repo.server(serverId) ?: return
        connections[serverId]?.server = fresh
    }

    fun disconnectAll() {
        TerminalSessionManager.closeAll()
        connections.keys.toList().forEach { markDisconnected(it) }
    }

    class OpenedSession(val session: Session, val hostKey: HostKeyInfo?)

    /**
     * Открывает новую сессию (не кэшируется). При первом подключении к сохранённому серверу
     * запоминает ключ хоста.
     */
    suspend fun openSession(
        server: Server,
        mode: AuthMode = AuthMode.AUTO,
        keyOverride: SshKey? = null,
        persistHostKey: Boolean = true,
    ): OpenedSession = withContext(Dispatchers.IO) {
        val jsch = JSch()
        val key = keyOverride ?: if (server.authType == AuthType.KEY) Graph.repo.key(server.keyId) else null
        if (mode == AuthMode.KEY_ONLY && key == null) throw IllegalStateException("SSH-ключ не выбран")
        if (mode != AuthMode.PASSWORD_ONLY && key != null) {
            jsch.addIdentity(
                key.name.ifBlank { key.id },
                key.privateKey.toByteArray(Charsets.UTF_8),
                null,
                key.passphrase.takeIf { it.isNotEmpty() }?.toByteArray(Charsets.UTF_8),
            )
        }
        if (mode == AuthMode.PASSWORD_ONLY && server.password.isEmpty()) {
            throw IllegalStateException("Для этого действия нужен пароль сервера")
        }
        val repo = TofuHostKeyRepository(server.hostKey)
        val session = jsch.getSession(server.username.trim(), server.host.trim(), server.port)
        session.setHostKeyRepository(repo)
        if (mode != AuthMode.KEY_ONLY && server.password.isNotEmpty()) session.setPassword(server.password)
        session.setConfig("StrictHostKeyChecking", "yes")
        session.setConfig(
            "PreferredAuthentications",
            when (mode) {
                AuthMode.KEY_ONLY -> "publickey"
                AuthMode.PASSWORD_ONLY -> "keyboard-interactive,password"
                AuthMode.AUTO -> "publickey,keyboard-interactive,password"
            },
        )
        session.setSocketFactory(KeepAliveSocketFactory)
        session.setServerAliveInterval(20_000)
        session.setServerAliveCountMax(15)
        try {
            session.connect(15_000)
        } catch (e: JSchException) {
            val presented = repo.presentedKey
            if (repo.mismatch && presented != null) {
                val info = HostKeys.info(presented)
                throw HostKeyMismatchException(server.id, info.base64, info.type, info.fingerprint, server.hostKeyFingerprint)
            }
            throw e
        }
        val hostKey = repo.presentedKey?.let { HostKeys.info(it) }
        if (persistHostKey && server.hostKey.isNullOrEmpty() && hostKey != null) {
            Graph.repo.updateServer(server.id) {
                it.copy(hostKey = hostKey.base64, hostKeyType = hostKey.type, hostKeyFingerprint = hostKey.fingerprint)
            }
        }
        OpenedSession(session, hostKey)
    }

    /** Проверка прав root для черновика сервера (в т.ч. не сохранённого), отдельной сессией. */
    suspend fun testRoot(server: Server): String {
        val opened = openSession(server, AuthMode.AUTO, persistHostKey = false)
        try {
            return SshConnection(server, opened.session).checkRoot()
        } finally {
            opened.session.disconnect()
        }
    }

    /**
     * Проверка подключения с отдельной сессией (подходит и для ещё не сохранённого сервера).
     * Ключ хоста не сохраняется: при необходимости его запоминает вызывающий экран.
     */
    suspend fun test(server: Server, persistHostKey: Boolean = false): ConnectionTest {
        val start = SystemClock.elapsedRealtime()
        val opened = openSession(server, AuthMode.AUTO, persistHostKey = persistHostKey)
        try {
            val conn = SshConnection(server, opened.session)
            val r = conn.exec("echo ok", timeoutMs = 20_000)
            if (!r.stdout.contains("ok")) throw IOException("Сервер не выполнил тестовую команду: ${r.combined}")
            return ConnectionTest(SystemClock.elapsedRealtime() - start, conn.serverVersion, opened.hostKey)
        } finally {
            opened.session.disconnect()
        }
    }
}
