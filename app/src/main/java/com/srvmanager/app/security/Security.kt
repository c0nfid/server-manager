package com.srvmanager.app.security

import com.srvmanager.app.ssh.ExecResult
import com.srvmanager.app.ssh.Scripts
import com.srvmanager.app.ssh.SshManager
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.IOException

data class CrowdSecSummary(
    val installed: Boolean = false,
    val engineState: String = "inactive",
    val bouncerState: String = "none",
    val activeBans: Int = 0,
) {
    val active: Boolean get() = installed && engineState == "active" && bouncerState == "active"
}

data class UnattendedStatus(
    val distroId: String,
    val distroCodename: String,
    val distroPretty: String,
    /** apt / dnf / unsupported */
    val backend: String,
    val installed: Boolean,
    val enabled: Boolean,
    val autoReboot: Boolean,
    val rebootTime: String,
    val crowdSecOrigin: Boolean,
    val cleanUnused: Boolean,
    val rebootRequired: Boolean,
    val nextRun: String,
    val lastLog: String,
) {
    val supported: Boolean get() = backend == "apt" || backend == "dnf"
}

data class UnattendedConfig(
    val includeUpdates: Boolean = true,
    val includeCrowdSec: Boolean = true,
    val cleanUnused: Boolean = true,
    val autoReboot: Boolean = false,
    val rebootTime: String = "04:00",
)

data class SecurityStatus(
    /** null — значение не удалось прочитать. */
    val pingDisabled: Boolean?,
    /** null — IPv6 недоступен на сервере. */
    val ping6Disabled: Boolean?,
    /** Другие файлы sysctl, где задан icmp_echo_ignore_all. */
    val pingOtherFiles: List<String>,
    val sshPorts: List<Int>,
    val socketActivated: Boolean,
    /** active / inactive / none */
    val ufw: String,
    /** running / not running / none */
    val firewalld: String,
    /** Enforcing / Permissive / Disabled / none */
    val selinux: String,
    val crowdSec: CrowdSecSummary = CrowdSecSummary(),
)

/** Результат первого шага переноса порта: старые порты и копия sshd_config для отката. */
data class SshPortAdded(val oldPorts: List<Int>, val backup: String, val result: ExecResult)

class SecurityClient(private val serverId: String) {

    /** Обычная root-команда (отменяется только при явной отмене фоновой задачи). */
    private suspend fun root(script: String, timeoutMs: Long = 120_000): ExecResult =
        SshManager.withConnection(serverId) { it.runScript(script, asRoot = true, timeoutMs = timeoutMs) }

    /** Критические операции смены SSH-порта не прерываются посередине. */
    private suspend fun rootAtomic(script: String, timeoutMs: Long = 180_000): ExecResult =
        withContext(NonCancellable) {
            SshManager.withConnection(serverId) { it.runScript(script, asRoot = true, timeoutMs = timeoutMs) }
        }

    suspend fun status(): SecurityStatus {
        val r = root(Scripts.build("security_status.sh"), 60_000)
        if (!r.stdout.contains("@@END")) throw IOException(r.combined.ifBlank { "Нет ответа от сервера (код ${r.exitCode})" })
        return parseStatus(r.stdout)
    }

    suspend fun unattendedStatus(): UnattendedStatus {
        val r = root(Scripts.build("unattended_status.sh"), 60_000)
        if (!r.stdout.contains("@@END")) throw IOException(r.combined.ifBlank { "Нет ответа от сервера (код ${r.exitCode})" })
        return parseUnattendedStatus(r.stdout)
    }

    suspend fun configureUnattended(config: UnattendedConfig): ExecResult {
        require(config.rebootTime.matches(Regex("^[0-2][0-9]:[0-5][0-9]$"))) { "Неверный формат времени ЧЧ:ММ" }
        return root(
            Scripts.build(
                "unattended_setup.sh",
                mapOf(
                    "ACTION" to "configure",
                    "INCLUDE_UPDATES" to if (config.includeUpdates) "1" else "0",
                    "INCLUDE_CROWDSEC" to if (config.includeCrowdSec) "1" else "0",
                    "CLEAN_UNUSED" to if (config.cleanUnused) "1" else "0",
                    "AUTO_REBOOT" to if (config.autoReboot) "1" else "0",
                    "REBOOT_TIME" to config.rebootTime,
                ),
            ),
            600_000,
        )
    }

    suspend fun disableUnattended(): ExecResult = root(
        Scripts.build("unattended_setup.sh", mapOf("ACTION" to "disable")),
        120_000,
    )

    suspend fun dryRunUnattended(): ExecResult = root(
        Scripts.build("unattended_setup.sh", mapOf("ACTION" to "dry_run")),
        300_000,
    )

    suspend fun runUnattendedNow(): ExecResult = root(
        Scripts.build("unattended_setup.sh", mapOf("ACTION" to "run_now")),
        900_000,
    )

    suspend fun setPing(disabled: Boolean, ipv6: Boolean): ExecResult = root(
        Scripts.build("ping_set.sh", mapOf("DISABLE" to if (disabled) "1" else "0", "IPV6" to if (ipv6) "1" else "0")),
        60_000,
    )

    suspend fun addSshPort(newPort: Int): SshPortAdded {
        val r = rootAtomic(Scripts.build("ssh_port.sh", mapOf("ACTION" to "add", "NEW" to newPort.toString())), 180_000)
        val lines = r.stdout.lines().map { it.trim() }
        val backup = lines.firstOrNull { it.startsWith("BACKUP=") }?.removePrefix("BACKUP=").orEmpty()
        val old = lines.firstOrNull { it.startsWith("OLD=") }?.removePrefix("OLD=").orEmpty()
            .split(' ').mapNotNull { it.toIntOrNull() }
        return SshPortAdded(old, backup, r)
    }

    suspend fun finalizeSshPort(newPort: Int, oldPorts: List<Int>, closeOld: Boolean): ExecResult = rootAtomic(
        Scripts.build(
            "ssh_port.sh",
            mapOf(
                "ACTION" to "finalize",
                "NEW" to newPort.toString(),
                "OLD" to oldPorts.joinToString(" "),
                "CLOSE_OLD" to if (closeOld) "1" else "0",
            ),
        ),
        180_000,
    )

    suspend fun revertSshPort(newPort: Int, backup: String): ExecResult {
        require(backup.matches(Regex("^/etc/ssh/sshd_config\\.srvmanager\\.[0-9]{14}$"))) { "Некорректный путь резервной копии" }
        return rootAtomic(
            Scripts.build("ssh_port.sh", mapOf("ACTION" to "revert", "NEW" to newPort.toString(), "BACKUP" to backup)),
            180_000,
        )
    }

    companion object {
        private fun parseSections(output: String): Map<String, List<String>> {
            val sections = HashMap<String, MutableList<String>>()
            var current: MutableList<String>? = null
            for (raw in output.lines()) {
                val line = raw.trim()
                if (line.startsWith("@@")) {
                    val list = mutableListOf<String>()
                    sections[line.removePrefix("@@")] = list
                    current = list
                } else if (line.isNotEmpty()) {
                    current?.add(line)
                }
            }
            return sections
        }

        private fun parseKv(lines: List<String>): Map<String, String> =
            lines.filter { '=' in it }.associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }

        fun parseStatus(output: String): SecurityStatus {
            val sections = parseSections(output)
            fun first(name: String) = sections[name]?.firstOrNull()
            val ufwLine = first("UFW").orEmpty()
            val csKv = parseKv(sections["CROWDSEC"].orEmpty())
            return SecurityStatus(
                pingDisabled = first("PING4")?.let { it == "1" },
                ping6Disabled = first("PING6")?.let { it == "1" },
                pingOtherFiles = sections["PINGOTHER"].orEmpty(),
                sshPorts = sections["SSHPORTS"].orEmpty().mapNotNull { it.toIntOrNull() }.ifEmpty { listOf(22) },
                socketActivated = first("SOCKET") == "active",
                ufw = when {
                    ufwLine == "none" -> "none"
                    ufwLine.contains("inactive") -> "inactive"
                    ufwLine.contains("active") -> "active"
                    else -> "none"
                },
                firewalld = first("FIREWALLD") ?: "none",
                selinux = first("SELINUX") ?: "none",
                crowdSec = CrowdSecSummary(
                    installed = csKv["installed"] == "yes",
                    engineState = csKv["engine"] ?: "inactive",
                    bouncerState = csKv["bouncer"] ?: "none",
                    activeBans = csKv["bans"]?.toIntOrNull() ?: 0,
                ),
            )
        }

        fun parseUnattendedStatus(output: String): UnattendedStatus {
            val sections = parseSections(output)
            val distro = parseKv(sections["DISTRO"].orEmpty())
            val st = parseKv(sections["STATUS"].orEmpty())
            return UnattendedStatus(
                distroId = distro["id"].orEmpty(),
                distroCodename = distro["codename"].orEmpty(),
                distroPretty = distro["pretty"].orEmpty(),
                backend = sections["BACKEND"]?.firstOrNull() ?: "unsupported",
                installed = st["installed"] == "yes",
                enabled = st["enabled"] == "yes",
                autoReboot = st["auto_reboot"] == "yes",
                rebootTime = st["reboot_time"].orEmpty().ifEmpty { "04:00" },
                crowdSecOrigin = st["crowdsec_origin"] == "yes",
                cleanUnused = st["clean_unused"] == "yes",
                rebootRequired = st["reboot_required"] == "yes",
                nextRun = st["next_run"].orEmpty(),
                lastLog = sections["LASTLOG"].orEmpty().joinToString("\n"),
            )
        }
    }
}
