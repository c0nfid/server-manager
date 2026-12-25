package com.srvmanager.app.crowdsec

import com.srvmanager.app.portbind.PortBindValidation
import com.srvmanager.app.ssh.ExecResult
import com.srvmanager.app.ssh.Scripts
import com.srvmanager.app.ssh.SshManager
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.IOException

data class CrowdSecBouncer(
    val name: String,
    val ip: String,
    val status: String,
    val lastPull: String,
    val type: String,
    val version: String,
)

data class CrowdSecCollection(
    val name: String,
    val status: String,
    val version: String,
    val description: String,
)

data class CrowdSecDecision(
    val id: String,
    val source: String,
    val scopeValue: String,
    val reason: String,
    val action: String,
    val country: String,
    val autonomousSystem: String,
    val events: String,
    val expiration: String,
) {
    val target: String
        get() = scopeValue.removePrefix("Ip:").removePrefix("Range:").trim()
}

data class CrowdSecAlert(
    val id: String,
    val scope: String,
    val value: String,
    val reason: String,
    val country: String,
    val decisions: String,
    val createdAt: String,
)

data class TimelinePoint(val label: String, val count: Int)

data class CountEntry(val label: String, val count: Int)

data class TopIpEntry(
    val ip: String,
    val country: String,
    val count: Int,
    val lastScenario: String,
    val asName: String = "",
)

data class HistoryAlert(
    val id: String,
    val createdAt: String,
    val ip: String,
    val scenario: String,
    val country: String,
    val events: Int,
    val decisionsCount: Int,
    val asName: String,
)

data class NftDrops(
    val v4ProcessedPkts: Long = 0,
    val v4ProcessedBytes: Long = 0,
    val v4CapiPkts: Long = 0,
    val v4CapiBytes: Long = 0,
    val v4LocalPkts: Long = 0,
    val v4LocalBytes: Long = 0,
    val v6ProcessedPkts: Long = 0,
    val v6ProcessedBytes: Long = 0,
    val v6CapiPkts: Long = 0,
    val v6CapiBytes: Long = 0,
    val v6LocalPkts: Long = 0,
    val v6LocalBytes: Long = 0,
) {
    val totalCapiPkts: Long get() = v4CapiPkts + v6CapiPkts
    val totalCapiBytes: Long get() = v4CapiBytes + v6CapiBytes
    val totalLocalPkts: Long get() = v4LocalPkts + v6LocalPkts
    val totalLocalBytes: Long get() = v4LocalBytes + v6LocalBytes
    val totalDroppedPkts: Long get() = totalCapiPkts + totalLocalPkts
    val totalDroppedBytes: Long get() = totalCapiBytes + totalLocalBytes
    val totalProcessedPkts: Long get() = v4ProcessedPkts + v6ProcessedPkts
    val totalProcessedBytes: Long get() = v4ProcessedBytes + v6ProcessedBytes
}

data class CrowdSecAnalytics(
    val source: String,
    val days: Int,
    val totalAlerts: Int,
    val uniqueIps: Int,
    val timeline: List<TimelinePoint>,
    val topScenarios: List<CountEntry>,
    val topCountries: List<CountEntry>,
    val topIps: List<TopIpEntry>,
    val history: List<HistoryAlert>,
    val nftDrops: NftDrops,
)

data class CrowdSecLookupResult(
    val target: String,
    val decisions: List<CrowdSecDecision>,
    val inLocalWhitelist: Boolean,
    val inPortBindWhitelist: Boolean,
    val alerts: List<HistoryAlert>,
)

data class CrowdSecServerSummary(
    val installed: Boolean,
    val version: String = "",
    val engineState: String = "inactive",
    val bouncerState: String = "none",
    val localBans: Int = 0,
    val capiDecisions: Int = 0,
    val alerts24h: Int = 0,
    val uniqueIps24h: Int = 0,
    val timeline: List<TimelinePoint> = emptyList(),
    val topScenarios: List<CountEntry> = emptyList(),
    val topCountries: List<CountEntry> = emptyList(),
    val topIps: List<TopIpEntry> = emptyList(),
    val capiPkts: Long = 0,
    val capiBytes: Long = 0,
    val localPkts: Long = 0,
    val localBytes: Long = 0,
    val processedPkts: Long = 0,
    val processedBytes: Long = 0,
) {
    val running: Boolean get() = installed && engineState == "active"
    val bouncerRunning: Boolean get() = installed && bouncerState == "active"
    val totalDroppedPkts: Long get() = capiPkts + localPkts
    val totalDroppedBytes: Long get() = capiBytes + localBytes
}

data class CrowdSecPortBindCompat(
    val pb4Version: String,
    val pb4Rules: Int,
    val pb6Version: String,
    val pb6Rules: Int,
    val nftPortBind: Boolean,
    val nftCrowdSec: Boolean,
    val nftCrowdSec6: Boolean,
    val syncHook: Boolean,
    /** yes / no / na */
    val serviceAfterOk: String,
    val bouncerMode: String,
    val bouncerSetOnly: Boolean,
    val hookInput: Boolean,
    val hookForward: Boolean,
) {
    val hasAnyPortBind: Boolean
        get() = pb4Version.isNotEmpty() || pb6Version.isNotEmpty() || pb4Rules > 0 || pb6Rules > 0

    val bouncerNftOk: Boolean get() = bouncerMode == "nftables" && !bouncerSetOnly

    val coordinated: Boolean
        get() = (!hasAnyPortBind || syncHook) &&
            serviceAfterOk != "no" &&
            (pb4Rules == 0 || (bouncerNftOk && hookForward)) &&
            (pb6Rules == 0 || (bouncerNftOk && hookInput))
}

data class CrowdSecStatus(
    val installed: Boolean,
    val version: String,
    val engineState: String,
    val bouncerService: String,
    val capiOk: Boolean,
    val capiDecisions: Int,
    val banDuration: String,
    val sshEscalation: Boolean,
    val bouncers: List<CrowdSecBouncer>,
    val collections: List<CrowdSecCollection>,
    val decisions: List<CrowdSecDecision>,
    val alerts: List<CrowdSecAlert>,
    val whitelistLocal: List<String>,
    val whitelistPortBind: List<String>,
    val metrics: String,
    val portBind: CrowdSecPortBindCompat,
    val packageManager: String?,
    val hasNft: Boolean,
    val longBfEnabled: Boolean = false,
    val ipv6ToRangeEnabled: Boolean = false,
    val dockerLogsEnabled: Boolean = false,
) {
    val running: Boolean get() = engineState == "active"
    val bouncerRunning: Boolean get() = bouncerService == "active"
}

/** Преобразует двухбуквенный код страны (ISO-3166) в эмодзи-флаг. */
fun countryFlag(iso2: String): String {
    val code = iso2.trim().uppercase()
    if (code.length != 2 || !code.all { it in 'A'..'Z' }) return ""
    val first = Character.toChars(0x1F1E6 + (code[0] - 'A'))
    val second = Character.toChars(0x1F1E6 + (code[1] - 'A'))
    return String(first) + String(second)
}

fun shortScenario(scenario: String): String =
    scenario.removePrefix("crowdsecurity/").removePrefix("local/")

object CrowdSecValidation {
    private val ipv6Chars = Regex("^[0-9a-fA-F:]+$")
    private val collectionName = Regex("^[a-zA-Z0-9._-]+/[a-zA-Z0-9._-]+$")
    private val durationRegex = Regex("^[1-9][0-9]{0,3}[mhd]$")
    private val enrollKeyRegex = Regex("^[A-Za-z0-9._-]{8,128}$")

    fun isValidTarget(input: String): Boolean {
        val v = input.trim()
        if (v.isEmpty() || v.any { it.isWhitespace() }) return false
        val slash = v.indexOf('/')
        val addr = if (slash >= 0) v.substring(0, slash) else v
        val prefix = if (slash >= 0) v.substring(slash + 1).toIntOrNull() ?: return false else null
        return if (':' in addr) {
            addr.length in 2..45 && ipv6Chars.matches(addr) && (prefix == null || prefix in 1..128)
        } else {
            PortBindValidation.isIpv4(addr) && (prefix == null || prefix in 1..32)
        }
    }

    fun isValidCollection(input: String): Boolean = collectionName.matches(input.trim())

    fun isValidDuration(input: String): Boolean = durationRegex.matches(input.trim())

    fun isValidEnrollKey(input: String): Boolean = enrollKeyRegex.matches(input.trim())
}

class CrowdSecClient(private val serverId: String) {

    private suspend fun root(script: String, timeoutMs: Long = 180_000): ExecResult =
        withContext(NonCancellable) {
            SshManager.withConnection(serverId) { it.runScript(script, asRoot = true, timeoutMs = timeoutMs) }
        }

    suspend fun status(): CrowdSecStatus {
        val r = root(Scripts.build("crowdsec_status.sh"), 60_000)
        if (!r.stdout.contains("@@END")) {
            throw IOException(r.combined.ifBlank { "Нет ответа от сервера (код ${r.exitCode})" })
        }
        return parseStatus(r.stdout)
    }

    suspend fun analytics(days: Int = 1): CrowdSecAnalytics {
        val d = if (days in listOf(1, 7, 30)) days else 1
        val r = root(Scripts.build("crowdsec_analytics.sh", mapOf("DAYS" to d.toString())), 60_000)
        if (!r.stdout.contains("@@END")) {
            throw IOException(r.combined.ifBlank { "Нет ответа аналитики (код ${r.exitCode})" })
        }
        return parseAnalytics(r.stdout)
    }

    suspend fun lookup(target: String): CrowdSecLookupResult {
        val clean = target.trim()
        require(CrowdSecValidation.isValidTarget(clean)) { "Некорректный IP или подсеть" }
        val r = root(Scripts.build("crowdsec_lookup.sh", mapOf("TARGET" to clean)), 60_000)
        if (!r.stdout.contains("@@END")) {
            throw IOException(r.combined.ifBlank { "Нет ответа поиска (код ${r.exitCode})" })
        }
        return parseLookup(clean, r.stdout)
    }

    suspend fun summary(): CrowdSecServerSummary {
        val r = root(Scripts.build("crowdsec_summary.sh"), 40_000)
        if (!r.stdout.contains("@@END")) {
            throw IOException(r.combined.ifBlank { "Нет ответа от сервера (код ${r.exitCode})" })
        }
        return parseSummary(r.stdout)
    }

    suspend fun install(
        banHours: Int,
        escalate: Boolean,
        syncPortBind: Boolean,
        longBf: Boolean = true,
        ipv6Range: Boolean = true,
    ): ExecResult = root(
        Scripts.build(
            "crowdsec_install.sh",
            mapOf(
                "BAN_HOURS" to banHours.coerceIn(1, 8760).toString(),
                "ESCALATE" to if (escalate) "1" else "0",
                "SYNC_PORTBIND" to if (syncPortBind) "1" else "0",
                "LONG_BF" to if (longBf) "1" else "0",
                "IPV6_RANGE" to if (ipv6Range) "1" else "0",
            ),
        ),
        900_000,
    )

    suspend fun action(action: String, vars: Map<String, String> = emptyMap(), timeoutMs: Long = 180_000): ExecResult =
        root(Scripts.build("crowdsec_action.sh", mapOf("ACTION" to action) + vars), timeoutMs)

    suspend fun ban(target: String, duration: String, reason: String): ExecResult {
        require(CrowdSecValidation.isValidTarget(target)) { "Некорректный IP или подсеть" }
        require(CrowdSecValidation.isValidDuration(duration)) { "Некорректный срок бана (например 24h)" }
        val cleanReason = reason.trim().ifEmpty { "Manual ban (Server Manager)" }.take(120)
        return action("ban", mapOf("TARGET" to target.trim(), "DURATION" to duration.trim(), "REASON" to cleanReason))
    }

    suspend fun unban(target: String): ExecResult {
        require(CrowdSecValidation.isValidTarget(target)) { "Некорректный IP или подсеть" }
        return action("unban", mapOf("TARGET" to target.trim()))
    }

    suspend fun whitelistAdd(target: String): ExecResult {
        require(CrowdSecValidation.isValidTarget(target)) { "Некорректный IP или подсеть" }
        return action("whitelist_add", mapOf("TARGET" to target.trim()))
    }

    suspend fun whitelistRemove(target: String): ExecResult {
        require(CrowdSecValidation.isValidTarget(target)) { "Некорректный IP или подсеть" }
        return action("whitelist_del", mapOf("TARGET" to target.trim()))
    }

    suspend fun installCollection(name: String): ExecResult {
        require(CrowdSecValidation.isValidCollection(name)) { "Некорректное имя коллекции (например crowdsecurity/nginx)" }
        return action("collection_install", mapOf("NAME" to name.trim()), 300_000)
    }

    suspend fun removeCollection(name: String): ExecResult {
        require(CrowdSecValidation.isValidCollection(name)) { "Некорректное имя коллекции" }
        return action("collection_remove", mapOf("NAME" to name.trim()), 180_000)
    }

    suspend fun setLongBf(enabled: Boolean): ExecResult =
        action(if (enabled) "long_bf_enable" else "long_bf_disable")

    suspend fun setPostoverflow(name: String, enabled: Boolean): ExecResult {
        require(CrowdSecValidation.isValidCollection(name)) { "Некорректное имя postoverflow" }
        return action(if (enabled) "postoverflow_install" else "postoverflow_remove", mapOf("NAME" to name.trim()), 240_000)
    }

    suspend fun setParser(name: String, enabled: Boolean): ExecResult {
        require(CrowdSecValidation.isValidCollection(name)) { "Некорректное имя парсера" }
        return action(if (enabled) "parser_install" else "parser_remove", mapOf("NAME" to name.trim()), 240_000)
    }

    suspend fun setProfile(banHours: Int, escalate: Boolean): ExecResult = action(
        "set_profile",
        mapOf(
            "BAN_HOURS" to banHours.coerceIn(1, 8760).toString(),
            "ESCALATE" to if (escalate) "1" else "0",
        ),
    )

    suspend fun enroll(key: String): ExecResult {
        require(CrowdSecValidation.isValidEnrollKey(key)) { "Некорректный ключ подключения" }
        return action("enroll", mapOf("KEY" to key.trim()))
    }

    suspend fun syncPortBind(): ExecResult = action("sync_portbind")

    companion object {
        val POPULAR_COLLECTIONS = listOf(
            "crowdsecurity/http-dos",
            "crowdsecurity/linux-lpe",
            "crowdsecurity/auditd",
            "crowdsecurity/sshd-impossible-travel",
            "crowdsecurity/wireguard",
            "crowdsecurity/iptables",
            "crowdsecurity/sshd",
            "crowdsecurity/linux",
            "crowdsecurity/nginx",
            "crowdsecurity/caddy",
            "crowdsecurity/apache2",
            "crowdsecurity/http-cve",
        )

        /** Разбор строки CSV с поддержкой кавычек (RFC 4180). */
        fun parseCsvRow(line: String): List<String> {
            val out = mutableListOf<String>()
            val cur = StringBuilder()
            var inQuotes = false
            var i = 0
            while (i < line.length) {
                val c = line[i]
                when {
                    c == '"' && inQuotes && i + 1 < line.length && line[i + 1] == '"' -> {
                        cur.append('"')
                        i++
                    }
                    c == '"' -> inQuotes = !inQuotes
                    c == ',' && !inQuotes -> {
                        out.add(cur.toString())
                        cur.clear()
                    }
                    else -> cur.append(c)
                }
                i++
            }
            out.add(cur.toString())
            return out
        }

        private fun parseSections(output: String, keepBlankFor: Set<String> = emptySet()): Map<String, List<String>> {
            val sections = HashMap<String, MutableList<String>>()
            var current: MutableList<String>? = null
            var keepBlank = false
            for (raw in output.lines()) {
                val trimmed = raw.trim()
                if (trimmed.startsWith("@@")) {
                    val name = trimmed.removePrefix("@@")
                    val list = mutableListOf<String>()
                    sections[name] = list
                    current = list
                    keepBlank = name in keepBlankFor
                } else if (keepBlank || trimmed.isNotEmpty()) {
                    current?.add(if (keepBlank) raw else trimmed)
                }
            }
            return sections
        }

        private fun parseKv(lines: List<String>): Map<String, String> =
            lines.filter { '=' in it }.associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }

        private fun parseDecisionsCsv(lines: List<String>): List<CrowdSecDecision> =
            lines.drop(1).mapNotNull { line ->
                val f = parseCsvRow(line)
                if (f.size < 9 || f[2].isBlank()) null else CrowdSecDecision(
                    id = f[0],
                    source = f[1],
                    scopeValue = f[2],
                    reason = f[3],
                    action = f[4],
                    country = f[5],
                    autonomousSystem = f[6],
                    events = f[7],
                    expiration = f[8],
                )
            }

        private fun parseHistoryTsv(lines: List<String>): List<HistoryAlert> =
            lines.mapNotNull { line ->
                val f = line.split('\t')
                if (f.size < 7 || f[2].isBlank()) null else HistoryAlert(
                    id = f[0],
                    createdAt = f[1],
                    ip = f[2],
                    scenario = f[3],
                    country = f[4],
                    events = f[5].toIntOrNull() ?: 0,
                    decisionsCount = f[6].toIntOrNull() ?: 0,
                    asName = f.getOrElse(7) { "" },
                )
            }

        private fun parseTimelineTsv(lines: List<String>): List<TimelinePoint> =
            lines.mapNotNull { line ->
                val f = line.split('\t')
                if (f.size < 2) null else TimelinePoint(f[0], f[1].toIntOrNull() ?: 0)
            }

        private fun parseCountTsv(lines: List<String>): List<CountEntry> =
            lines.mapNotNull { line ->
                val f = line.split('\t')
                if (f.size < 2 || f[0].isBlank()) null else CountEntry(f[0], f[1].toIntOrNull() ?: 0)
            }

        private fun parseTopIpsTsv(lines: List<String>): List<TopIpEntry> =
            lines.mapNotNull { line ->
                val f = line.split('\t')
                if (f.size < 4 || f[0].isBlank()) null else TopIpEntry(
                    ip = f[0],
                    country = f[1],
                    count = f[2].toIntOrNull() ?: 0,
                    lastScenario = f[3],
                    asName = f.getOrElse(4) { "" },
                )
            }

        fun parseStatus(output: String): CrowdSecStatus {
            val sections = parseSections(output, keepBlankFor = setOf("METRICS"))
            fun first(name: String) = sections[name]?.firstOrNull().orEmpty()
            val bouncerCfg = parseKv(sections["BOUNCER_CFG"].orEmpty())
            val capiKv = parseKv(sections["CAPI"].orEmpty())
            val profKv = parseKv(sections["PROFILE"].orEmpty())
            val pbKv = parseKv(sections["PORTBIND"].orEmpty())
            val modKv = parseKv(sections["MODULES"].orEmpty())

            val bouncers = sections["BOUNCERS"].orEmpty().drop(1).mapNotNull { line ->
                val f = parseCsvRow(line)
                if (f.size < 6 || f[0].isBlank()) null else CrowdSecBouncer(
                    name = f[0],
                    ip = f[1],
                    status = f[2],
                    lastPull = f[3],
                    type = f[4],
                    version = f[5],
                )
            }

            val collections = sections["COLLECTIONS"].orEmpty().drop(1).mapNotNull { line ->
                val f = parseCsvRow(line)
                if (f.size < 3 || f[0].isBlank()) null else CrowdSecCollection(
                    name = f[0],
                    status = f[1],
                    version = f[2],
                    description = f.getOrElse(3) { "" },
                )
            }

            val decisions = parseDecisionsCsv(sections["DECISIONS"].orEmpty())

            val alerts = sections["ALERTS"].orEmpty().drop(1).mapNotNull { line ->
                val f = parseCsvRow(line)
                if (f.size < 8 || f[2].isBlank()) null else CrowdSecAlert(
                    id = f[0],
                    scope = f[1],
                    value = f[2],
                    reason = f[3],
                    country = f[4],
                    decisions = f[6],
                    createdAt = f[7],
                )
            }

            val compat = CrowdSecPortBindCompat(
                pb4Version = pbKv["pb4_version"].orEmpty(),
                pb4Rules = pbKv["pb4_rules"]?.toIntOrNull() ?: 0,
                pb6Version = pbKv["pb6_version"].orEmpty(),
                pb6Rules = pbKv["pb6_rules"]?.toIntOrNull() ?: 0,
                nftPortBind = pbKv["nft_portbind"] == "yes",
                nftCrowdSec = pbKv["nft_crowdsec"] == "yes",
                nftCrowdSec6 = pbKv["nft_crowdsec6"] == "yes",
                syncHook = pbKv["sync_hook"] == "yes",
                serviceAfterOk = pbKv["service_after_ok"] ?: "na",
                bouncerMode = bouncerCfg["mode"].orEmpty(),
                bouncerSetOnly = bouncerCfg["set_only"] == "true",
                hookInput = bouncerCfg["hook_input"] == "yes",
                hookForward = bouncerCfg["hook_forward"] == "yes",
            )

            return CrowdSecStatus(
                installed = first("INSTALLED") == "yes",
                version = first("VERSION"),
                engineState = first("ENGINE").ifEmpty { "inactive" },
                bouncerService = first("BOUNCER_SVC").ifEmpty { "none" },
                capiOk = capiKv["status"] == "ok",
                capiDecisions = capiKv["decisions"]?.toIntOrNull() ?: 0,
                banDuration = profKv["duration"].orEmpty().ifEmpty { "4h" },
                sshEscalation = profKv["escalate"] == "yes",
                bouncers = bouncers,
                collections = collections,
                decisions = decisions,
                alerts = alerts,
                whitelistLocal = sections["WHITELIST_LOCAL"].orEmpty(),
                whitelistPortBind = sections["WHITELIST_PB"].orEmpty(),
                metrics = sections["METRICS"].orEmpty().joinToString("\n").trim(),
                portBind = compat,
                packageManager = first("PKG").ifEmpty { null },
                hasNft = first("NFT") == "yes",
                longBfEnabled = modKv["long_bf"] == "yes",
                ipv6ToRangeEnabled = modKv["ipv6_to_range"] == "yes",
                dockerLogsEnabled = modKv["docker_logs"] == "yes",
            )
        }

        fun parseAnalytics(output: String): CrowdSecAnalytics {
            val sections = parseSections(output)
            val sum = parseKv(sections["SUMMARY"].orEmpty())
            val nft = parseKv(sections["NFT_DROPS"].orEmpty())
            return CrowdSecAnalytics(
                source = sum["source"].orEmpty().ifEmpty { "none" },
                days = sum["days"]?.toIntOrNull() ?: 1,
                totalAlerts = sum["total_alerts"]?.toIntOrNull() ?: 0,
                uniqueIps = sum["unique_ips"]?.toIntOrNull() ?: 0,
                timeline = parseTimelineTsv(sections["TIMELINE"].orEmpty()),
                topScenarios = parseCountTsv(sections["TOP_SCENARIOS"].orEmpty()),
                topCountries = parseCountTsv(sections["TOP_COUNTRIES"].orEmpty()),
                topIps = parseTopIpsTsv(sections["TOP_IPS"].orEmpty()),
                history = parseHistoryTsv(sections["HISTORY"].orEmpty()),
                nftDrops = NftDrops(
                    v4ProcessedPkts = nft["v4_processed_pkts"]?.toLongOrNull() ?: 0L,
                    v4ProcessedBytes = nft["v4_processed_bytes"]?.toLongOrNull() ?: 0L,
                    v4CapiPkts = nft["v4_capi_pkts"]?.toLongOrNull() ?: 0L,
                    v4CapiBytes = nft["v4_capi_bytes"]?.toLongOrNull() ?: 0L,
                    v4LocalPkts = nft["v4_local_pkts"]?.toLongOrNull() ?: 0L,
                    v4LocalBytes = nft["v4_local_bytes"]?.toLongOrNull() ?: 0L,
                    v6ProcessedPkts = nft["v6_processed_pkts"]?.toLongOrNull() ?: 0L,
                    v6ProcessedBytes = nft["v6_processed_bytes"]?.toLongOrNull() ?: 0L,
                    v6CapiPkts = nft["v6_capi_pkts"]?.toLongOrNull() ?: 0L,
                    v6CapiBytes = nft["v6_capi_bytes"]?.toLongOrNull() ?: 0L,
                    v6LocalPkts = nft["v6_local_pkts"]?.toLongOrNull() ?: 0L,
                    v6LocalBytes = nft["v6_local_bytes"]?.toLongOrNull() ?: 0L,
                ),
            )
        }

        fun parseLookup(target: String, output: String): CrowdSecLookupResult {
            val sections = parseSections(output)
            val wl = parseKv(sections["WHITELIST"].orEmpty())
            return CrowdSecLookupResult(
                target = target,
                decisions = parseDecisionsCsv(sections["DECISIONS"].orEmpty()),
                inLocalWhitelist = wl["local"] == "yes",
                inPortBindWhitelist = wl["portbind"] == "yes",
                alerts = parseHistoryTsv(sections["ALERTS"].orEmpty()),
            )
        }

        fun parseSummary(output: String): CrowdSecServerSummary {
            val sections = parseSections(output)
            val installed = sections["INSTALLED"]?.firstOrNull() == "yes"
            if (!installed) return CrowdSecServerSummary(installed = false)
            val st = parseKv(sections["STATE"].orEmpty())
            val nft = parseKv(sections["NFT_DROPS"].orEmpty())
            return CrowdSecServerSummary(
                installed = true,
                version = st["version"].orEmpty(),
                engineState = st["engine"].orEmpty().ifEmpty { "inactive" },
                bouncerState = st["bouncer"].orEmpty().ifEmpty { "none" },
                localBans = st["local_bans"]?.toIntOrNull() ?: 0,
                capiDecisions = st["capi_decisions"]?.toIntOrNull() ?: 0,
                alerts24h = st["alerts_24h"]?.toIntOrNull() ?: 0,
                uniqueIps24h = st["unique_ips_24h"]?.toIntOrNull() ?: 0,
                timeline = parseTimelineTsv(sections["TIMELINE"].orEmpty()),
                topScenarios = parseCountTsv(sections["TOP_SCENARIOS"].orEmpty()),
                topCountries = parseCountTsv(sections["TOP_COUNTRIES"].orEmpty()),
                topIps = parseTopIpsTsv(sections["TOP_IPS"].orEmpty()),
                capiPkts = nft["capi_pkts"]?.toLongOrNull() ?: 0L,
                capiBytes = nft["capi_bytes"]?.toLongOrNull() ?: 0L,
                localPkts = nft["local_pkts"]?.toLongOrNull() ?: 0L,
                localBytes = nft["local_bytes"]?.toLongOrNull() ?: 0L,
                processedPkts = nft["processed_pkts"]?.toLongOrNull() ?: 0L,
                processedBytes = nft["processed_bytes"]?.toLongOrNull() ?: 0L,
            )
        }
    }
}
