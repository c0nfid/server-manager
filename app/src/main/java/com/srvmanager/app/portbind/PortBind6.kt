package com.srvmanager.app.portbind

import android.util.Base64
import com.srvmanager.app.Graph
import com.srvmanager.app.ssh.ExecResult
import com.srvmanager.app.ssh.Scripts
import com.srvmanager.app.ssh.Sh
import com.srvmanager.app.ssh.SshManager
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Результат assets/scripts/ipv6_check.sh. */
data class Ipv6Status(
    val kernel: Boolean,
    val address: String,
    val defaultRoute: Boolean,
    /** ok / local / none */
    val status: String,
    val moduleVersion: String,
    val realm: Boolean,
    val socat: Boolean,
    val legacyUnits: Int = 0,
) {
    val available: Boolean get() = status == "ok" || status == "local"
    val ready: Boolean get() = moduleVersion.isNotEmpty() && realm
    val updateAvailable: Boolean
        get() = moduleVersion.isNotEmpty() && moduleVersion != PortBind6Client.bundledVersion

    val summary: String
        get() = when {
            status == "ok" -> "IPv6 доступен ($address)"
            status == "local" -> "IPv6 только локальный ($address): интернет по IPv6 недоступен"
            !kernel -> "IPv6 отключён или не поддерживается ядром"
            else -> "IPv6 недоступен: у сервера нет глобального IPv6-адреса"
        }
}

data class Port6Rule(
    val inPort: Int,
    val protocol: String,
    val bind: String,
    val target: String,
    val targetPort: Int,
    val state: String,
) {
    val targetLabel: String get() = if (':' in target) "[$target]:$targetPort" else "$target:$targetPort"
}

class PortBind6Client(private val serverId: String) {

    private suspend fun root(script: String, timeoutMs: Long = 120_000): ExecResult =
        withContext(NonCancellable) {
            SshManager.withConnection(serverId) { it.runScript(script, asRoot = true, timeoutMs = timeoutMs) }
        }

    private suspend fun cli(vararg args: String): ExecResult = root("$BINARY ${Sh.join(args.toList())}")

    suspend fun check(): Ipv6Status {
        val r = SshManager.withConnection(serverId) { it.runScript(Scripts.build("ipv6_check.sh"), timeoutMs = 30_000) }
        check(r.stdout.contains("STATUS=")) { r.combined.ifBlank { "Нет ответа от сервера (код ${r.exitCode})" } }
        return parseStatus(r.stdout)
    }

    suspend fun install(): ExecResult {
        val bytes = Graph.app.assets.open("portbind/portbind6.sh").use { it.readBytes() }
        val vars = mapOf("PB6_B64" to Base64.encodeToString(bytes, Base64.NO_WRAP))
        return root(Scripts.build("portbind6_install.sh", vars), 900_000)
    }

    suspend fun list(): List<Port6Rule> {
        val r = cli("list")
        check(r.ok) { r.combined.ifBlank { "код ${r.exitCode}" } }
        return parseList(r.stdout)
    }

    suspend fun add(inPort: Int, target: String, outPort: Int, protocol: String, bind: String): ExecResult =
        cli("add", inPort.toString(), target, outPort.toString(), protocol, bind)

    suspend fun delete(inPort: Int): ExecResult = cli("delete", inPort.toString())

    suspend fun migrate(): ExecResult = cli("migrate")

    companion object {
        const val BINARY = "/usr/local/sbin/portbind6"

        val bundledVersion: String by lazy {
            val text = Graph.app.assets.open("portbind/portbind6.sh").use { String(it.readBytes(), Charsets.UTF_8) }
            Regex("^VERSION=(\\d+\\.\\d+\\.\\d+)", RegexOption.MULTILINE).find(text)?.groupValues?.get(1) ?: "2.0.0"
        }

        fun parseStatus(output: String): Ipv6Status {
            val kv = output.lines().filter { '=' in it }.associate { it.substringBefore('=') to it.substringAfter('=').trim() }
            return Ipv6Status(
                kernel = kv["KERNEL"] == "yes",
                address = kv["ADDR"].orEmpty(),
                defaultRoute = kv["ROUTE"] == "yes",
                status = kv["STATUS"] ?: "none",
                moduleVersion = kv["MODULE"].orEmpty(),
                realm = kv["REALM"] == "yes",
                socat = kv["SOCAT"] == "yes",
                legacyUnits = kv["LEGACY"]?.toIntOrNull() ?: 0,
            )
        }

        fun parseList(output: String): List<Port6Rule> = output.lines().mapNotNull { line ->
            val f = line.split('\t')
            if (f.size < 6) return@mapNotNull null
            Port6Rule(
                inPort = f[0].toIntOrNull() ?: return@mapNotNull null,
                protocol = f[1],
                bind = f[2],
                target = f[3],
                targetPort = f[4].toIntOrNull() ?: return@mapNotNull null,
                state = f[5].trim(),
            )
        }

        /** IPv6-адрес (в том числе в скобках) или домен; окончательная проверка — на сервере. */
        fun target(input: String): String? {
            val v = input.trim().lowercase().removePrefix("[").removeSuffix("]")
            if (':' in v) return v.takeIf { it.all { c -> c in "0123456789abcdef:" } }
            return PortBindValidation.host(v)?.takeUnless { PortBindValidation.isIpv4(it) }
        }
    }
}
