package app.strategyforge.engine.operations

import app.strategyforge.engine.common.AuditCategory
import app.strategyforge.engine.common.AuditOutcome
import app.strategyforge.engine.common.AuditService
import app.strategyforge.engine.common.EngineJson
import app.strategyforge.engine.common.Hashing
import app.strategyforge.engine.common.Problems
import app.strategyforge.engine.common.RecentAuth
import app.strategyforge.engine.db.Db
import app.strategyforge.engine.db.str
import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.core.JsonToken
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.security.MessageDigest
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

data class BackupFileView(
    val name: String,
    val sizeBytes: Long,
    val modifiedAt: Instant,
)

data class BackupResult(
    val file: BackupFileView,
    val sha256: String,
    val schemaVersion: String,
    val tables: Int,
    val rows: Long,
)

data class BackupVerification(
    val name: String,
    val valid: Boolean,
    val schemaVersion: String?,
    val createdAt: Instant?,
    val tables: Int,
    val rows: Long,
    val error: String?,
)

data class RestoreResult(
    val restoredFrom: String,
    val safetyBackup: String,
    val tables: Int,
    val rows: Long,
)

/**
 * Whole-database backups of the on-device engine (FR-112, D-031). A backup is a gzip'd JSON copy
 * of every table with a SHA-256 over the table data, written to the app's private storage.
 * Backups hold no credentials: AI keys live in the Android Keystore, never in the database.
 * Restoring requires a recent device unlock and first writes a safety backup of the current state.
 */
class BackupService(
    private val db: Db,
    private val dir: () -> File?,
    private val audit: AuditService,
    private val auth: RecentAuth,
    private val clock: Clock,
) {
    fun list(): List<BackupFileView> =
        folder(create = false)
            ?.listFiles { f -> f.isFile && NAME.matches(f.name) }
            .orEmpty()
            .sortedByDescending { it.name }
            .map { view(it) }

    /**
     * [tag] (up to 4 lowercase letters) marks the file's kind in its name, for example "auto" for daily backups (D-069).
     * The file is written one row at a time (D-082): holding a copy of every table in memory ran the phone out of
     * memory once downloaded price history made the data large.
     */
    fun create(tag: String = ""): BackupResult {
        require(Regex("^[a-z]{0,4}$").matches(tag)) { "Invalid backup tag" }
        val folder = folder(create = true) ?: throw Problems.unavailable("backups-unavailable", "Backup storage is not available on this device")
        val now = clock.instant()
        val name = "strategyforge-${STAMP.format(now)}-$tag${UUID.randomUUID().toString().take(if (tag.isEmpty()) 6 else 4)}.sfbk"
        val tmp = File(folder, "$name.tmp")
        val digest = MessageDigest.getInstance("SHA-256")
        var rows = 0L
        try {
            BufferedOutputStream(GZIPOutputStream(tmp.outputStream()), BUFFER).use { out ->
                fun put(
                    text: String,
                    hashed: Boolean = true,
                ) {
                    val bytes = text.toByteArray(Charsets.UTF_8)
                    out.write(bytes)
                    if (hashed) digest.update(bytes)
                }
                put("""{"format":${quoted(FORMAT)},"schemaVersion":${quoted(SCHEMA_VERSION)},"createdAt":${quoted(now.toString())},"tables":""", hashed = false)
                // The same text JsonObject.toString() gives, so the checksum matches what every app version computes.
                put("{")
                TABLES.forEachIndexed { t, table ->
                    if (t > 0) put(",")
                    val columns = tableColumns(table)
                    put("${quoted(table)}:{\"columns\":${columns.joinToString(",", "[", "]") { quoted(it) }},\"rows\":[")
                    var first = true
                    db.sql("select ${columns.joinToString()} from $table").list { r ->
                        val row = StringBuilder(if (first) "[" else ",[")
                        first = false
                        columns.indices.forEach { i ->
                            if (i > 0) row.append(',')
                            row.append(
                                when (val v = r.valueAt(i)) {
                                    null -> "null"
                                    is Long -> v.toString()
                                    else -> quoted(v.toString())
                                },
                            )
                        }
                        put(row.append(']').toString())
                        rows++
                    }
                    put("]}")
                }
                put("}")
                put(""","sha256":${quoted(Hashing.hex(digest.digest()))}}""", hashed = false)
            }
        } catch (e: Throwable) {
            tmp.delete()
            throw e
        }
        val sha =
            try {
                verifyFile(tmp).sha256
            } catch (e: BackupInvalid) {
                tmp.delete()
                error("The new backup could not be read back: ${e.message}")
            }
        val file = File(folder, name)
        check(tmp.renameTo(file)) { "Could not finalise backup $name" }
        audit.record(AuditCategory.OPERATIONS, "BACKUP_CREATED", details = mapOf("name" to name, "sha256" to sha, "rows" to rows))
        return BackupResult(view(file), sha, SCHEMA_VERSION, TABLES.size, rows)
    }

    /** Deletes the oldest backups whose name carries [tag], keeping the newest [keep] (D-069). */
    fun prune(
        tag: String,
        keep: Int,
    ) {
        folder(create = false)
            ?.listFiles { f -> f.isFile && NAME.matches(f.name) && f.name.substringAfterLast('-').startsWith(tag) }
            .orEmpty()
            .sortedByDescending { it.name }
            .drop(keep)
            .forEach { it.delete() }
    }

    /** The backup file itself, for copying it elsewhere (D-069). */
    fun fileOf(name: String): File = file(name)

    fun verify(name: String): BackupVerification =
        try {
            val doc = read(name)
            BackupVerification(name, true, doc.schemaVersion, doc.createdAt, doc.tables.size, doc.rows, null)
        } catch (e: BackupInvalid) {
            BackupVerification(name, false, null, null, 0, 0, e.message)
        }

    /** Replaces every table with the backup's contents. The engine should be restarted afterwards. */
    fun restore(name: String): RestoreResult {
        auth.require("restore a backup")
        val doc =
            try {
                read(name)
            } catch (e: BackupInvalid) {
                throw Problems.unprocessable("backup-invalid", e.message ?: "The backup is not valid")
            }
        val backupVersion = doc.schemaVersion.removePrefix("engine-").toIntOrNull()
        if (backupVersion == null || backupVersion > Db.SCHEMA_VERSION) {
            throw Problems.unprocessable("backup-schema-mismatch", "This backup was made by a newer app version (${doc.schemaVersion}); update the app first")
        }
        val safety = create().file.name
        db.tx {
            // Foreign keys are checked once at commit, after every table is back in place.
            db.sql("PRAGMA defer_foreign_keys = ON").update()
            // Append-only guards (ledger, audit) are lifted only inside this transaction.
            val triggers = db.sql("select name from sqlite_master where type = 'trigger'").list { it.str("name") }
            triggers.forEach { db.sql("drop trigger $it").update() }
            // A table added after the backup was made (for example TSX plans before 1.24.0) is left as it is.
            val present = TABLES.filter { it in doc.tables }
            // Slot portfolios point at portfolios, which the backup replaces: rebuilt at the next start (D-079).
            if ("slot_portfolios" !in present) db.sql("delete from slot_portfolios").update()
            present.asReversed().forEach { db.sql("delete from $it").update() }
            // Read the file again, inserting each row as it is read (D-082); the checksum is checked again at the end.
            val loader = Loader()
            val again =
                try {
                    scan(file(name), loader)
                } catch (e: BackupInvalid) {
                    throw Problems.unprocessable("backup-invalid", e.message ?: "The backup is not valid")
                }
            if (again.sha256 != doc.sha256) throw Problems.unprocessable("backup-invalid", "The backup changed while it was being restored")
            Db.schemaStatements().filter { it.trimStart().startsWith("create trigger", ignoreCase = true) }.forEach { db.sql(it).update() }
            // Older backups load into the current tables (new columns stay empty); keep the current version.
            db.setSchemaVersion(Db.SCHEMA_VERSION)
        }
        audit.record(AuditCategory.OPERATIONS, "BACKUP_RESTORED", AuditOutcome.SUCCESS, details = mapOf("name" to name, "safetyBackup" to safety, "rows" to doc.rows))
        return RestoreResult(name, safety, doc.tables.size, doc.rows)
    }

    // ------------------------------------------------------------------ internals

    private class BackupInvalid(
        message: String,
    ) : Exception(message)

    private class Parsed(
        val schemaVersion: String,
        val createdAt: Instant,
        val sha256: String,
        /** Table name to its row count, for the tables this app version knows. */
        val tables: Map<String, Long>,
    ) {
        val rows: Long get() = tables.values.sum()
    }

    /** Receives a backup's tables and rows while [scan] reads the file. */
    private interface TableSink {
        fun table(
            name: String,
            columns: List<String>,
        ) {}

        fun row(
            table: String,
            row: JsonArray,
        ) {}
    }

    private inner class Loader : TableSink {
        private var sql: String? = null

        override fun table(
            name: String,
            columns: List<String>,
        ) {
            sql = null
            if (name !in TABLES) return
            val known = tableColumns(name).toSet()
            val unknown = columns.filterNot { it in known }
            if (unknown.isNotEmpty()) throw Problems.unprocessable("backup-schema-mismatch", "Backup table $name has unknown columns: ${unknown.joinToString()}")
            if (columns.isEmpty()) return
            sql = "insert into $name(${columns.joinToString()}) values (${columns.indices.joinToString { ":p$it" }})"
        }

        override fun row(
            table: String,
            row: JsonArray,
        ) {
            val stmt = db.sql(sql ?: return)
            row.forEachIndexed { i, v -> stmt.param("p$i", value(v)) }
            stmt.update()
        }
    }

    private fun folder(create: Boolean): File? = dir()?.also { if (create) it.mkdirs() }?.takeIf { it.isDirectory }

    private fun file(name: String): File {
        if (!NAME.matches(name)) throw Problems.badRequest("invalid-backup-name", "Invalid backup name")
        val f = folder(create = false)?.let { File(it, name) }
        if (f == null || !f.isFile) throw Problems.notFound("Backup", name)
        return f
    }

    private fun view(f: File) = BackupFileView(f.name, f.length(), Instant.ofEpochMilli(f.lastModified()))

    private fun read(name: String): Parsed = verifyFile(file(name))

    private fun verifyFile(f: File): Parsed = scan(f, object : TableSink {})

    /**
     * Reads a backup without holding it in memory (D-082): every row goes to [sink] as it is read, and the
     * checksum is computed over the same text JsonObject.toString() gives for the tables, as older versions did.
     */
    private fun scan(
        f: File,
        sink: TableSink,
    ): Parsed {
        val digest = MessageDigest.getInstance("SHA-256")
        val fields = mutableMapOf<String, String?>()
        val counts = linkedMapOf<String, Long>()
        try {
            BufferedInputStream(GZIPInputStream(f.inputStream()), BUFFER).use { input ->
                JACKSON.createParser(input).use { p ->
                    if (p.nextToken() != JsonToken.START_OBJECT) throw BackupInvalid("The backup is not readable")
                    while (p.nextToken() == JsonToken.FIELD_NAME) {
                        val key = p.currentName()
                        p.nextToken()
                        if (key == "tables" && p.currentToken() == JsonToken.START_OBJECT) {
                            fields["tables"] = ""
                            scanTables(p, digest, counts, sink)
                        } else {
                            fields[key] = (element(p) as? JsonPrimitive)?.takeIf { it.isString }?.content
                        }
                    }
                }
            }
        } catch (e: BackupInvalid) {
            throw e
        } catch (e: java.util.zip.ZipException) {
            throw BackupInvalid("The file is damaged or is not a StrategyForge backup")
        } catch (e: java.io.EOFException) {
            throw BackupInvalid("The file is damaged or is not a StrategyForge backup")
        } catch (e: JsonProcessingException) {
            throw BackupInvalid("The backup is not readable")
        } catch (e: java.io.IOException) {
            throw BackupInvalid("The file is damaged or is not a StrategyForge backup")
        }
        if (fields["format"] != FORMAT) throw BackupInvalid("Not a StrategyForge backup")
        if ("tables" !in fields) throw BackupInvalid("The backup has no data")
        val sha = Hashing.hex(digest.digest())
        if (sha != fields["sha256"]) throw BackupInvalid("Checksum mismatch: the backup was modified or damaged")
        val missing = SCHEMA_TABLES.filter { it !in counts }
        if (missing.isNotEmpty()) throw BackupInvalid("The backup is missing tables: ${missing.joinToString()}")
        val createdAt = fields["createdAt"]?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: throw BackupInvalid("The backup has no creation time")
        return Parsed(fields["schemaVersion"] ?: "", createdAt, sha, TABLES.filter { it in counts }.associateWith { counts.getValue(it) })
    }

    /** The "tables" object, with the parser on its START_OBJECT. Hashes it exactly as JsonObject.toString() prints it. */
    private fun scanTables(
        p: JsonParser,
        digest: MessageDigest,
        counts: MutableMap<String, Long>,
        sink: TableSink,
    ) {
        fun hash(text: String) = digest.update(text.toByteArray(Charsets.UTF_8))
        hash("{")
        var t = 0
        while (p.nextToken() == JsonToken.FIELD_NAME) {
            val table = p.currentName()
            if (t++ > 0) hash(",")
            hash(quoted(table) + ":")
            if (p.nextToken() != JsonToken.START_OBJECT) {
                // Not a table: hashed as it is; the missing-tables check reports it if it matters.
                hash(element(p).toString())
                continue
            }
            hash("{")
            var columns: List<String>? = null
            var rows = 0L
            var k = 0
            while (p.nextToken() == JsonToken.FIELD_NAME) {
                val key = p.currentName()
                if (k++ > 0) hash(",")
                hash(quoted(key) + ":")
                p.nextToken()
                if (key == "rows" && p.currentToken() == JsonToken.START_ARRAY) {
                    val cols = columns ?: throw BackupInvalid("Backup table $table lists its rows before its columns")
                    hash("[")
                    while (p.nextToken() != JsonToken.END_ARRAY) {
                        val row = element(p) as? JsonArray ?: throw BackupInvalid("Backup table $table has a damaged row")
                        if (rows++ > 0) hash(",")
                        hash(row.toString())
                        if (row.size != cols.size) throw BackupInvalid("Backup table $table has a damaged row")
                        sink.row(table, row)
                    }
                    hash("]")
                } else {
                    val v = element(p)
                    hash(v.toString())
                    if (key == "columns") {
                        columns = (v as? JsonArray)?.map { (it as? JsonPrimitive)?.takeIf { c -> c.isString }?.content ?: throw BackupInvalid("Backup table $table has damaged columns") }
                            ?: throw BackupInvalid("Backup table $table has damaged columns")
                        sink.table(table, columns)
                    }
                }
            }
            hash("}")
            if (columns != null) counts[table] = rows
        }
        hash("}")
    }

    /** The JSON value at the parser's current token, as kotlinx would parse it (numbers keep their text). */
    private fun element(p: JsonParser): JsonElement =
        when (p.currentToken()) {
            JsonToken.START_OBJECT -> {
                val m = linkedMapOf<String, JsonElement>()
                while (p.nextToken() == JsonToken.FIELD_NAME) {
                    val k = p.currentName()
                    p.nextToken()
                    m[k] = element(p)
                }
                JsonObject(m)
            }
            JsonToken.START_ARRAY -> {
                val l = mutableListOf<JsonElement>()
                while (p.nextToken() != JsonToken.END_ARRAY) l += element(p)
                JsonArray(l)
            }
            JsonToken.VALUE_STRING -> JsonPrimitive(p.text)
            JsonToken.VALUE_NUMBER_INT, JsonToken.VALUE_NUMBER_FLOAT -> EngineJson.parseToJsonElement(p.text)
            JsonToken.VALUE_TRUE -> JsonPrimitive(true)
            JsonToken.VALUE_FALSE -> JsonPrimitive(false)
            JsonToken.VALUE_NULL -> JsonNull
            else -> throw BackupInvalid("The backup is not readable")
        }

    private fun quoted(s: String): String = JsonPrimitive(s).toString()

    private fun tableColumns(table: String): List<String> = db.sql("pragma table_info($table)").list { it.string("name")!! }

    private fun value(v: JsonElement): Any? =
        when {
            v is JsonNull -> null
            v is JsonPrimitive && v.isString -> v.content
            v is JsonPrimitive -> v.longOrNull ?: v.content
            else -> v.toString()
        }

    companion object {
        const val FORMAT = "strategyforge-backup"

        /** Written into every backup; restore accepts this or any older version (D-034). */
        val SCHEMA_VERSION: String get() = "engine-${Db.SCHEMA_VERSION}"

        private const val BUFFER = 64 * 1024
        private val JACKSON = JsonFactory()

        private val NAME = Regex("^strategyforge-[0-9]{8}-[0-9]{6}-[a-z0-9]{1,8}\\.sfbk$")
        private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)

        /**
         * Tables created by migrations rather than schema.sql (D-079): the TSX plan runs and their history,
         * and each slot's portfolio. Backups made before 1.24.0 lack them. The downloaded TSX price cache
         * is left out; it is fetched again.
         */
        val LATER_TABLES = listOf("tsx_runs", "tsx_run_values", "tsx_run_events", "tsx_backtests", "slot_portfolios")

        /** Every table backed up, parents before children (restore order). */
        val TABLES: List<String> by lazy { SCHEMA_TABLES + LATER_TABLES }

        /** Every table in schema.sql, which every backup has. */
        private val SCHEMA_TABLES: List<String> by lazy {
            Db.schemaStatements().mapNotNull {
                Regex("^create table (?:if not exists )?([a-z_]+)", RegexOption.IGNORE_CASE)
                    .find(it.trim())
                    ?.groupValues
                    ?.get(1)
                    ?.lowercase()
            }
        }
    }
}
