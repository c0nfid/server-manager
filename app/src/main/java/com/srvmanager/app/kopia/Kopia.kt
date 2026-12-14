package com.srvmanager.app.kopia

import com.srvmanager.app.data.AppJson
import com.srvmanager.app.ssh.ExecResult
import com.srvmanager.app.ssh.Scripts
import com.srvmanager.app.ssh.SshManager
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.io.IOException
import java.util.Locale

enum class KopiaStorageType(val cli: String, val label: String, val canCreate: Boolean = true) {
    FILESYSTEM("filesystem", "Локальный каталог"),
    S3("s3", "S3"),
    SFTP("sftp", "SFTP"),
    B2("b2", "Backblaze B2"),
    WEBDAV("webdav", "WebDAV"),
    SERVER("server", "Kopia Server", canCreate = false),
}

data class KopiaRepoParams(
    val type: KopiaStorageType,
    val create: Boolean,
    val repoPassword: String,
    val description: String = "",
    val path: String = "",
    val host: String = "",
    val port: String = "",
    val username: String = "",
    val authPassword: String = "",
    val keyfile: String = "",
    val bucket: String = "",
    val endpoint: String = "",
    val region: String = "",
    val prefix: String = "",
    val accessKey: String = "",
    val secretKey: String = "",
    val disableTls: Boolean = false,
    val url: String = "",
    val certFingerprint: String = "",
    val overrideUser: String = "",
    val overrideHost: String = "",
)

data class KopiaRepoStatus(
    val configFile: String,
    val storage: String,
    val description: String,
    val hostname: String,
    val username: String,
    val encryption: String,
    val hash: String,
    val formatVersion: String,
    val apiServerUrl: String,
    val readonly: Boolean,
)

data class KopiaServiceUnit(
    val name: String,
    val active: String,
    val enabled: String,
) {
    val isActive: Boolean get() = active == "active"
    val isEnabled: Boolean get() = enabled == "enabled"
}

data class KopiaCronConfig(
    val schedule: String,
    val hour: Int,
    val user: String,
    val target: String,
    val rawLine: String,
) {
    val scheduleLabel: String
        get() = when (schedule) {
            "hourly" -> "Каждый час"
            "6h" -> "Каждые 6 часов"
            "daily" -> String.format(Locale.ROOT, "Ежедневно в %02d:00", hour)
            "weekly" -> String.format(Locale.ROOT, "Еженедельно (вс %02d:00)", hour)
            else -> rawLine.ifBlank { schedule }
        }
}

data class KopiaProbe(
    val installed: Boolean,
    val version: String?,
    val user: String,
    val repoConnected: Boolean,
    val repoStatus: KopiaRepoStatus?,
    val repoError: String?,
    val services: List<KopiaServiceUnit>,
    val cron: KopiaCronConfig?,
)

data class KopiaSnapshot(
    val id: String,
    val host: String,
    val userName: String,
    val path: String,
    val description: String,
    val startTime: String,
    val endTime: String,
    val incompleteReason: String,
    val rootObj: String,
    val sizeBytes: Long,
    val files: Long,
    val dirs: Long,
    val errors: Long,
    val retention: List<String>,
    val pins: List<String>,
) {
    val sourceLabel: String
        get() = if (userName.isNotEmpty() && host.isNotEmpty()) "$userName@$host:$path" else path
}

data class KopiaDirEntry(
    val name: String,
    val type: String,
    val size: Long,
    val mtime: String,
    val obj: String,
) {
    val isDir: Boolean get() = type == "d"
}

data class KopiaPolicySpec(
    val keepLatest: String = "",
    val keepHourly: String = "",
    val keepDaily: String = "",
    val keepWeekly: String = "",
    val keepMonthly: String = "",
    val keepAnnual: String = "",
    val compression: String = "",
    val ignoreRules: List<String> = emptyList(),
    val snapshotInterval: String = "",
    val snapshotTime: String = "",
)

data class KopiaPolicyItem(
    val host: String,
    val userName: String,
    val path: String,
    val spec: KopiaPolicySpec,
) {
    val isGlobal: Boolean get() = host.isEmpty() && userName.isEmpty() && path.isEmpty()

    val target: String
        get() = when {
            isGlobal -> "(global)"
            userName.isNotEmpty() && host.isNotEmpty() && path.isNotEmpty() -> "$userName@$host:$path"
            path.isNotEmpty() -> path
            userName.isNotEmpty() && host.isNotEmpty() -> "$userName@$host"
            host.isNotEmpty() -> "@$host"
            else -> "(global)"
        }
}

data class KopiaMaintenanceInfo(
    val owner: String,
    val quickEnabled: Boolean?,
    val quickInterval: String,
    val fullEnabled: Boolean?,
    val fullInterval: String,
    val rawText: String,
)

object KopiaValidation {
    private val unitName = Regex("^[A-Za-z0-9@._:-]+\\.service$")
    private val objectId = Regex("^[A-Za-z0-9._:/@-]+$")
    private val userName = Regex("^[A-Za-z0-9._-]+$")

    fun isUnit(v: String) = unitName.matches(v)
    fun isObjectId(v: String) = objectId.matches(v)
    fun isUser(v: String) = userName.matches(v)
    fun isValidPath(v: String) = v.isNotBlank() && !v.contains('\n') && !v.contains('\r')
}

class KopiaClient(private val serverId: String) {
    /** false — работа от имени SSH-пользователя, true — через root (elevation). */
    @Volatile
    var useRoot: Boolean = false

    private suspend fun run(script: String, asRoot: Boolean = useRoot, timeoutMs: Long = 120_000): ExecResult =
        SshManager.withConnection(serverId) { it.runScript(script, asRoot = asRoot, timeoutMs = timeoutMs) }

    private fun requireOk(r: ExecResult): String {
        if (!r.ok) throw IOException(r.stderr.trim().ifBlank { r.stdout.trim() }.ifBlank { "код ${r.exitCode}" })
        return r.stdout
    }

    suspend fun probe(): KopiaProbe {
        val r = run(Scripts.build("kopia_probe.sh"), asRoot = useRoot, timeoutMs = 45_000)
        return parseProbe(r.stdout)
    }

    suspend fun install(): ExecResult = withContext(NonCancellable) {
        run(Scripts.build("kopia_install.sh"), asRoot = true, timeoutMs = 300_000)
    }

    suspend fun connectOrCreateRepo(params: KopiaRepoParams): ExecResult = withContext(NonCancellable) {
        val vars = buildMap {
            put("ACTION", if (params.create) "create" else "connect")
            put("STORAGE", params.type.cli)
            put("REPO_PASSWORD", params.repoPassword)
            put("DESCRIPTION", params.description.trim())
            put("PATH_ARG", params.path.trim())
            put("HOST", params.host.trim())
            put("PORT", params.port.trim())
            put("USERNAME", params.username.trim())
            put("PASSWORD", params.authPassword)
            put("KEYFILE", params.keyfile.trim())
            put("BUCKET", params.bucket.trim())
            put("ENDPOINT", params.endpoint.trim())
            put("REGION", params.region.trim())
            put("PREFIX", params.prefix.trim())
            put("ACCESS_KEY", params.accessKey.trim())
            put("SECRET_KEY", params.secretKey)
            put("DISABLE_TLS", if (params.disableTls) "1" else "0")
            put("URL", params.url.trim())
            put("CERT_FP", params.certFingerprint.trim())
            put("OVERRIDE_USER", params.overrideUser.trim())
            put("OVERRIDE_HOST", params.overrideHost.trim())
        }
        run(Scripts.build("kopia_repo.sh", vars), asRoot = useRoot, timeoutMs = 180_000)
    }

    suspend fun disconnectRepo(): ExecResult = withContext(NonCancellable) {
        run(Scripts.build("kopia_repo.sh", mapOf("ACTION" to "disconnect")), asRoot = useRoot, timeoutMs = 60_000)
    }

    suspend fun snapshots(): List<KopiaSnapshot> {
        val out = requireOk(run(Scripts.build("kopia_snapshots.sh", mapOf("ACTION" to "list")), timeoutMs = 90_000)).trim()
        if (out.isEmpty()) return emptyList()
        return parseSnapshots(out)
    }

    suspend fun createSnapshot(target: String?, allSources: Boolean, description: String): ExecResult =
        withContext(NonCancellable) {
            if (!allSources) require(KopiaValidation.isValidPath(target.orEmpty())) { "Укажите корректный путь" }
            val vars = buildMap {
                put("ACTION", "create")
                put("ALL_SOURCES", if (allSources) "1" else "0")
                put("TARGET", target.orEmpty().trim())
                put("DESCRIPTION", description.trim())
            }
            run(Scripts.build("kopia_snapshots.sh", vars), asRoot = useRoot, timeoutMs = 1_800_000)
        }

    suspend fun deleteSnapshot(id: String): ExecResult = withContext(NonCancellable) {
        require(KopiaValidation.isObjectId(id)) { "Неверный ID снапшота" }
        run(Scripts.build("kopia_snapshots.sh", mapOf("ACTION" to "delete", "SNAP_ID" to id)), asRoot = useRoot, timeoutMs = 120_000)
    }

    suspend fun restore(objId: String, dest: String, overwrite: Boolean): ExecResult = withContext(NonCancellable) {
        require(KopiaValidation.isObjectId(objId)) { "Неверный ID объекта" }
        require(KopiaValidation.isValidPath(dest)) { "Укажите корректный путь восстановления" }
        val vars = mapOf(
            "ACTION" to "restore",
            "OBJ_ID" to objId,
            "DEST" to dest.trim(),
            "OVERWRITE" to if (overwrite) "1" else "0",
        )
        run(Scripts.build("kopia_snapshots.sh", vars), asRoot = useRoot, timeoutMs = 1_800_000)
    }

    suspend fun verify(target: String?, percent: Int?): ExecResult = withContext(NonCancellable) {
        val vars = buildMap {
            put("ACTION", "verify")
            put("TARGET", target.orEmpty().trim())
            if (percent != null) put("VERIFY_PERCENT", percent.coerceIn(0, 100).toString())
        }
        run(Scripts.build("kopia_snapshots.sh", vars), asRoot = useRoot, timeoutMs = 1_800_000)
    }

    suspend fun listDir(objId: String): List<KopiaDirEntry> {
        require(KopiaValidation.isObjectId(objId)) { "Неверный ID объекта" }
        val out = requireOk(run(Scripts.build("kopia_snapshots.sh", mapOf("ACTION" to "show", "OBJ_ID" to objId)), timeoutMs = 60_000)).trim()
        return parseDirEntries(out)
    }

    suspend fun policies(): List<KopiaPolicyItem> {
        val out = requireOk(run(Scripts.build("kopia_policy.sh", mapOf("ACTION" to "list")), timeoutMs = 60_000)).trim()
        if (out.isEmpty()) return emptyList()
        return parsePolicies(out)
    }

    suspend fun setPolicy(target: String, spec: KopiaPolicySpec): ExecResult = withContext(NonCancellable) {
        require(KopiaValidation.isValidPath(target)) { "Укажите цель политики" }
        val vars = buildMap {
            put("ACTION", "set")
            put("TARGET", target.trim())
            put("KEEP_LATEST", spec.keepLatest.trim().ifEmpty { "inherit" })
            put("KEEP_HOURLY", spec.keepHourly.trim().ifEmpty { "inherit" })
            put("KEEP_DAILY", spec.keepDaily.trim().ifEmpty { "inherit" })
            put("KEEP_WEEKLY", spec.keepWeekly.trim().ifEmpty { "inherit" })
            put("KEEP_MONTHLY", spec.keepMonthly.trim().ifEmpty { "inherit" })
            put("KEEP_ANNUAL", spec.keepAnnual.trim().ifEmpty { "inherit" })
            put("COMPRESSION", spec.compression.trim().ifEmpty { "inherit" })
            put("CLEAR_IGNORE", "1")
            put("IGNORE_RULES", spec.ignoreRules.map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n"))
            put("SNAP_INTERVAL", spec.snapshotInterval.trim().ifEmpty { "inherit" })
            put("SNAP_TIME", spec.snapshotTime.trim().ifEmpty { "inherit" })
        }
        run(Scripts.build("kopia_policy.sh", vars), asRoot = useRoot, timeoutMs = 60_000)
    }

    suspend fun removePolicy(target: String): ExecResult = withContext(NonCancellable) {
        require(KopiaValidation.isValidPath(target)) { "Укажите цель политики" }
        run(Scripts.build("kopia_policy.sh", mapOf("ACTION" to "remove", "TARGET" to target.trim())), asRoot = useRoot, timeoutMs = 60_000)
    }

    suspend fun maintenanceInfo(): KopiaMaintenanceInfo {
        val r = run(Scripts.build("kopia_maint.sh", mapOf("ACTION" to "info")), timeoutMs = 60_000)
        return parseMaintenance(r.stdout)
    }

    suspend fun runMaintenance(full: Boolean): ExecResult = withContext(NonCancellable) {
        val vars = mapOf("ACTION" to "run", "FULL" to if (full) "1" else "0")
        run(Scripts.build("kopia_maint.sh", vars), asRoot = useRoot, timeoutMs = 1_800_000)
    }

    suspend fun setCron(schedule: String, hour: Int, runUser: String, target: String): ExecResult =
        withContext(NonCancellable) {
            if (schedule != "off") require(KopiaValidation.isUser(runUser)) { "Недопустимое имя пользователя" }
            val vars = mapOf(
                "ACTION" to "set",
                "SCHEDULE" to schedule,
                "HOUR" to hour.coerceIn(0, 23).toString(),
                "RUN_USER" to runUser.trim(),
                "TARGET" to target.trim(),
            )
            run(Scripts.build("kopia_cron.sh", vars), asRoot = true, timeoutMs = 60_000)
        }

    suspend fun cronLog(): String {
        val r = run(Scripts.build("kopia_cron.sh", mapOf("ACTION" to "log")), asRoot = true, timeoutMs = 30_000)
        return r.combined
    }

    suspend fun serviceAction(unit: String, action: String): ExecResult = withContext(NonCancellable) {
        require(KopiaValidation.isUnit(unit)) { "Ожидается имя службы вида kopia.service" }
        run(Scripts.build("svc_action.sh", mapOf("UNIT" to unit, "ACTION" to action)), asRoot = true, timeoutMs = 60_000)
    }

    suspend fun serviceStatus(unit: String, lines: Int = 120): String {
        require(KopiaValidation.isUnit(unit)) { "Ожидается имя службы вида kopia.service" }
        val r = run(
            Scripts.build("svc_status.sh", mapOf("UNIT" to unit, "LINES" to lines.toString())),
            asRoot = true,
            timeoutMs = 45_000,
        )
        val sections = parseSections(r.stdout)
        val st = sections["STATUS"]?.joinToString("\n").orEmpty().trim()
        val log = sections["LOG"]?.joinToString("\n").orEmpty().trim()
        return buildString {
            if (st.isNotEmpty()) append("=== Статус ===\n").append(st)
            if (log.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                append("=== Журнал ===\n").append(log)
            }
        }.ifBlank { r.combined }
    }

    companion object {
        val COMPRESSION_OPTIONS = listOf(
            "" to "Наследовать",
            "none" to "Без сжатия",
            "zstd" to "zstd",
            "zstd-fastest" to "zstd-fastest",
            "zstd-better-compression" to "zstd-better",
            "gzip" to "gzip",
            "s2-default" to "s2-default",
            "lz4" to "lz4",
        )

        private fun parseSections(output: String): Map<String, List<String>> {
            val sections = HashMap<String, MutableList<String>>()
            var current: MutableList<String>? = null
            for (raw in output.lines()) {
                val trimmed = raw.trim()
                if (trimmed.startsWith("@@")) {
                    val list = mutableListOf<String>()
                    sections[trimmed.removePrefix("@@")] = list
                    current = list
                } else {
                    current?.add(raw)
                }
            }
            return sections
        }

        private fun parseObj(text: String): JsonObject? {
            val idx = text.indexOf('{')
            if (idx < 0) return null
            return try {
                AppJson.parseToJsonElement(text.substring(idx)) as? JsonObject
            } catch (e: Exception) {
                null
            }
        }

        private fun parseArray(text: String): JsonArray? {
            val idx = text.indexOf('[')
            if (idx < 0) return null
            return try {
                AppJson.parseToJsonElement(text.substring(idx)) as? JsonArray
            } catch (e: Exception) {
                null
            }
        }

        private fun JsonObject.str(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
        private fun JsonObject.long(key: String): Long = (this[key] as? JsonPrimitive)?.longOrNull ?: 0L
        private fun JsonObject.intOrNull(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
        private fun JsonObject.boolOrNull(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
        private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
        private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

        fun parseProbe(output: String): KopiaProbe {
            val sections = parseSections(output)
            val user = sections["USER"]?.firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            val installed = sections["INSTALLED"]?.firstOrNull { it.isNotBlank() }?.trim() == "yes"
            val version = sections["VERSION"]?.firstOrNull { it.isNotBlank() }?.trim()

            var repoConnected = false
            var repoStatus: KopiaRepoStatus? = null
            var repoError: String? = null
            val repoLines = sections["REPO_STATUS"].orEmpty()
            if (repoLines.isNotEmpty()) {
                val marker = repoLines.first().trim()
                val body = repoLines.drop(1).joinToString("\n").trim()
                if (marker == "OK") {
                    repoConnected = true
                    repoStatus = parseObj(body)?.let { o ->
                        KopiaRepoStatus(
                            configFile = o.str("configFile"),
                            storage = o.str("storage").ifBlank { o.obj("storageConfig")?.str("type").orEmpty() },
                            description = o.str("description"),
                            hostname = o.str("hostname"),
                            username = o.str("username"),
                            encryption = o.str("encryption"),
                            hash = o.str("hash"),
                            formatVersion = o.str("formatVersion"),
                            apiServerUrl = o.str("apiServerURL"),
                            readonly = o.boolOrNull("readonly") == true,
                        )
                    }
                } else if (body.isNotEmpty()) {
                    repoError = body
                }
            }

            val services = sections["SERVICES"].orEmpty().mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.isEmpty() || parts[0].isBlank()) return@mapNotNull null
                KopiaServiceUnit(
                    name = parts[0].trim(),
                    active = parts.getOrNull(1)?.trim().orEmpty(),
                    enabled = parts.getOrNull(2)?.trim().orEmpty(),
                )
            }

            val cronLines = sections["CRON"].orEmpty().filter { it.isNotBlank() }
            val cron = if (cronLines.isEmpty()) null else parseCron(cronLines)

            return KopiaProbe(
                installed = installed,
                version = version,
                user = user,
                repoConnected = repoConnected,
                repoStatus = repoStatus,
                repoError = repoError,
                services = services,
                cron = cron,
            )
        }

        private fun parseCron(lines: List<String>): KopiaCronConfig {
            var schedule = ""
            var hour = 3
            var user = ""
            var target = ""
            val meta = lines.firstOrNull { it.startsWith("# meta:") }
            if (meta != null) {
                val body = meta.removePrefix("# meta:").trim()
                val targetIdx = body.indexOf("target=")
                val beforeTarget = if (targetIdx >= 0) body.substring(0, targetIdx).trim() else body
                if (targetIdx >= 0) target = body.substring(targetIdx + "target=".length).trim()
                for (tok in beforeTarget.split(' ')) {
                    val eq = tok.indexOf('=')
                    if (eq <= 0) continue
                    val k = tok.substring(0, eq)
                    val v = tok.substring(eq + 1)
                    when (k) {
                        "schedule" -> schedule = v
                        "hour" -> hour = v.toIntOrNull() ?: 3
                        "user" -> user = v
                    }
                }
            }
            val rawLine = lines.firstOrNull { !it.trimStart().startsWith('#') && !it.contains('=') }.orEmpty().trim()
            return KopiaCronConfig(schedule, hour, user, target, rawLine)
        }

        fun parseSnapshots(jsonText: String): List<KopiaSnapshot> {
            val arr = parseArray(jsonText) ?: return emptyList()
            return arr.mapNotNull { elem ->
                val o = elem as? JsonObject ?: return@mapNotNull null
                val src = o.obj("source")
                val root = o.obj("rootEntry")
                val summ = root?.obj("summ")
                KopiaSnapshot(
                    id = o.str("id"),
                    host = src?.str("host").orEmpty(),
                    userName = src?.str("userName").orEmpty(),
                    path = src?.str("path").orEmpty(),
                    description = o.str("description"),
                    startTime = o.str("startTime"),
                    endTime = o.str("endTime"),
                    incompleteReason = o.str("incompleteReason"),
                    rootObj = root?.str("obj").orEmpty(),
                    sizeBytes = summ?.long("size") ?: 0L,
                    files = summ?.long("files") ?: 0L,
                    dirs = summ?.long("dirs") ?: 0L,
                    errors = summ?.long("errors") ?: 0L,
                    retention = o.arr("retention")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                    pins = o.arr("pins")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                )
            }.sortedByDescending { it.startTime }
        }

        fun parseDirEntries(jsonText: String): List<KopiaDirEntry> {
            val root = parseObj(jsonText) ?: return emptyList()
            val entries = root.arr("entries") ?: return emptyList()
            return entries.mapNotNull { elem ->
                val o = elem as? JsonObject ?: return@mapNotNull null
                KopiaDirEntry(
                    name = o.str("name"),
                    type = o.str("type"),
                    size = o.long("size"),
                    mtime = o.str("mtime"),
                    obj = o.str("obj"),
                )
            }.sortedWith(compareByDescending<KopiaDirEntry> { it.isDir }.thenBy { it.name.lowercase() })
        }

        fun parsePolicies(jsonText: String): List<KopiaPolicyItem> {
            val arr = parseArray(jsonText) ?: return emptyList()
            return arr.mapNotNull { elem ->
                val o = elem as? JsonObject ?: return@mapNotNull null
                val t = o.obj("target")
                val p = o.obj("policy")
                val ret = p?.obj("retention")
                val files = p?.obj("files")
                val comp = p?.obj("compression")
                val sched = p?.obj("scheduling")
                val intervalSec = sched?.intOrNull("intervalSeconds")
                val intervalText = intervalSec?.let { formatIntervalSeconds(it) }.orEmpty()
                val timeObj = sched?.arr("timeOfDay")?.firstOrNull() as? JsonObject
                val timeText = if (timeObj != null) {
                    val h = timeObj.intOrNull("hour") ?: 0
                    val m = timeObj.intOrNull("min") ?: 0
                    String.format(Locale.ROOT, "%02d:%02d", h, m)
                } else {
                    ""
                }
                KopiaPolicyItem(
                    host = t?.str("host").orEmpty(),
                    userName = t?.str("userName").orEmpty(),
                    path = t?.str("path").orEmpty(),
                    spec = KopiaPolicySpec(
                        keepLatest = ret?.intOrNull("keepLatest")?.toString().orEmpty(),
                        keepHourly = ret?.intOrNull("keepHourly")?.toString().orEmpty(),
                        keepDaily = ret?.intOrNull("keepDaily")?.toString().orEmpty(),
                        keepWeekly = ret?.intOrNull("keepWeekly")?.toString().orEmpty(),
                        keepMonthly = ret?.intOrNull("keepMonthly")?.toString().orEmpty(),
                        keepAnnual = ret?.intOrNull("keepAnnual")?.toString().orEmpty(),
                        compression = comp?.str("compressorName").orEmpty(),
                        ignoreRules = files?.arr("ignore")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                        snapshotInterval = intervalText,
                        snapshotTime = timeText,
                    ),
                )
            }.sortedWith(compareByDescending<KopiaPolicyItem> { it.isGlobal }.thenBy { it.target })
        }

        private fun formatIntervalSeconds(seconds: Int): String = when {
            seconds <= 0 -> ""
            seconds % 3600 == 0 -> "${seconds / 3600}h"
            seconds % 60 == 0 -> "${seconds / 60}m"
            else -> "${seconds}s"
        }

        private fun parseDurationField(obj: JsonObject?, key: String): String {
            val prim = obj?.get(key) as? JsonPrimitive ?: return ""
            val n = prim.longOrNull
            if (n != null) {
                val secs = if (n >= 1_000_000_000L) (n / 1_000_000_000L).toInt() else n.toInt()
                return formatIntervalSeconds(secs)
            }
            return prim.contentOrNull.orEmpty()
        }

        fun parseMaintenance(output: String): KopiaMaintenanceInfo {
            val sections = parseSections(output)
            val jsonText = sections["JSON"]?.joinToString("\n").orEmpty().trim()
            val rawText = sections["TEXT"]?.joinToString("\n").orEmpty().trim()
            val o = parseObj(jsonText)
            val quick = o?.obj("quick")
            val full = o?.obj("full")
            return KopiaMaintenanceInfo(
                owner = o?.str("owner").orEmpty(),
                quickEnabled = quick?.boolOrNull("enabled"),
                quickInterval = parseDurationField(quick, "interval"),
                fullEnabled = full?.boolOrNull("enabled"),
                fullInterval = parseDurationField(full, "interval"),
                rawText = rawText,
            )
        }
    }
}
