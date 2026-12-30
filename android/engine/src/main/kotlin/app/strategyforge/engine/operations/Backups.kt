package app.strategyforge.engine.operations

import app.strategyforge.engine.common.AuditCategory
import app.strategyforge.engine.common.AuditOutcome
import app.strategyforge.engine.common.AuditService
import app.strategyforge.engine.common.Hashing
import app.strategyforge.engine.common.Problems
import app.strategyforge.engine.common.RecentAuth
import app.strategyforge.engine.db.Db
import app.strategyforge.engine.db.str
import com.fasterxml.jackson.core.JsonFactory
import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.core.StreamReadConstraints
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.StringWriter
import java.io.Writer
import java.security.DigestOutputStream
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

    /** [tag] (up to 4 lowercase letters) marks the file's kind in its name, for example "auto" for daily backups (D-069). */
    fun create(tag: String = ""): BackupResult {
        require(Regex("^[a-z]{0,4}$").matches(tag)) { "Invalid backup tag" }
        val folder = folder(create = true) ?: throw Problems.unavailable("backups-unavailable", "Backup storage is not available on this device")
        val now = clock.instant()
        val name = "strategyforge-${STAMP.format(now)}-$tag${UUID.randomUUID().toString().take(if (tag.isEmpty()) 6 else 4)}.sfbk"
        val tmp = File(folder, "$name.tmp")
        // Rows are written to the file as they are read, so a large database never has to fit in
        // memory (building the whole document as one string ran the phone out of memory). The text
        // is the same JSON as before; the checksum, over the "tables" text, now follows the tables.
        val digest = MessageDigest.getInstance("SHA-256")
        var rows = 0L
        var sha = ""
        try {
            val gzip = GZIPOutputStream(tmp.outputStream().buffered(BUFFER), BUFFER)
            val hashed = DigestOutputStream(gzip, digest).apply { on(false) }
            OutputStreamWriter(hashed, Charsets.UTF_8).buffered(BUFFER).use { w ->
                w.write("{${q("format")}:${q(FORMAT)},${q("schemaVersion")}:${q(SCHEMA_VERSION)},${q("createdAt")}:${q(now.toString())},${q("tables")}:")
                w.flush()
                hashed.on(true)
                w.write("{")
                TABLES.forEachIndexed { t, table ->
                    if (t > 0) w.write(",")
                    rows += writeTable(w, table)
                }
                w.write("}")
                w.flush()
                hashed.on(false)
                sha = Hashing.hex(digest.digest())
                w.write(",${q("sha256")}:${q(sha)}}")
            }
        } catch (e: Throwable) {
            tmp.delete()
            throw e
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
            val doc = scan(name)
            BackupVerification(name, true, doc.schemaVersion, doc.createdAt, doc.tables.size, doc.rows, null)
        } catch (e: BackupInvalid) {
            BackupVerification(name, false, null, null, 0, 0, e.message)
        }

    /** Replaces every table with the backup's contents. The engine should be restarted afterwards. */
    fun restore(name: String): RestoreResult {
        auth.require("restore a backup")
        // The whole file is checked before anything is changed; it is then read a second time to load it.
        val doc = invalidAsProblem { scan(name) }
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
            val inserts = mutableMapOf<String, String>()
            // A file changed between the two reads fails its checksum here, which rolls everything back.
            invalidAsProblem {
                scan(
                    name,
                    onColumns = { table, columns -> insertSql(table, columns)?.let { inserts[table] = it } },
                    onRow = { table, row ->
                        inserts[table]?.let { sql ->
                            val stmt = db.sql(sql)
                            row.forEachIndexed { i, v -> stmt.param("p$i", v) }
                            stmt.update()
                        }
                    },
                )
            }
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

    private class Scan(
        val schemaVersion: String,
        val createdAt: Instant,
        /** The known tables the backup holds, in file order. */
        val tables: List<String>,
        val rows: Long,
    )

    private fun <T> invalidAsProblem(block: () -> T): T =
        try {
            block()
        } catch (e: BackupInvalid) {
            throw Problems.unprocessable("backup-invalid", e.message ?: "The backup is not valid")
        }

    private fun folder(create: Boolean): File? = dir()?.also { if (create) it.mkdirs() }?.takeIf { it.isDirectory }

    private fun file(name: String): File {
        if (!NAME.matches(name)) throw Problems.badRequest("invalid-backup-name", "Invalid backup name")
        val f = folder(create = false)?.let { File(it, name) }
        if (f == null || !f.isFile) throw Problems.notFound("Backup", name)
        return f
    }

    private fun view(f: File) = BackupFileView(f.name, f.length(), Instant.ofEpochMilli(f.lastModified()))

    /** Writes one table as {"columns":[...],"rows":[[...],...]}, a row at a time; returns its row count. */
    private fun writeTable(
        w: Writer,
        table: String,
    ): Long {
        val columns = tableColumns(table)
        w.write("${q(table)}:{${q("columns")}:[${columns.joinToString(",") { q(it) }}],${q("rows")}:[")
        var n = 0L
        db.sql("select ${columns.joinToString()} from $table").list { r ->
            if (n++ > 0) w.write(",")
            w.write("[")
            for (i in columns.indices) {
                if (i > 0) w.write(",")
                w.write(
                    when (val v = r.valueAt(i)) {
                        null -> "null"
                        is Long -> v.toString()
                        else -> q(v.toString())
                    },
                )
            }
            w.write("]")
        }
        w.write("]}")
        return n
    }

    /**
     * Reads a backup token by token, so its size is not limited by memory, and checks it: format,
     * checksum, required tables, creation time. [onColumns] and [onRow] see each known table's
     * columns and rows as they are read; they run before the checksum at the end is compared, so a
     * caller that writes must do so in a transaction that a [BackupInvalid] rolls back.
     */
    private fun scan(
        name: String,
        onColumns: (String, List<String>) -> Unit = { _, _ -> },
        onRow: (String, List<Any?>) -> Unit = { _, _ -> },
    ): Scan {
        val f = file(name)
        var format: String? = null
        var schemaVersion: String? = null
        var createdAt: String? = null
        var sha: String? = null
        var actualSha: String? = null
        val tables = mutableListOf<String>()
        var rows = 0L
        try {
            GZIPInputStream(f.inputStream().buffered(BUFFER), BUFFER).use { input ->
                JSON.createParser(input).use { p ->
                    if (p.nextToken() != JsonToken.START_OBJECT) throw BackupInvalid("The backup is not readable")
                    while (p.nextToken() == JsonToken.FIELD_NAME) {
                        val key = p.currentName()
                        val token = p.nextToken()
                        val text = if (token == JsonToken.VALUE_STRING) p.text else null
                        when (key) {
                            "format" -> format = text
                            "schemaVersion" -> schemaVersion = text
                            "createdAt" -> createdAt = text
                            "sha256" -> sha = text
                            "tables" ->
                                if (token == JsonToken.START_OBJECT) {
                                    val digest = MessageDigest.getInstance("SHA-256")
                                    OutputStreamWriter(DigestOutputStream(OutputStream.nullOutputStream(), digest), Charsets.UTF_8).buffered(BUFFER).use { w ->
                                        rows = readTables(p, w, tables, onColumns, onRow)
                                    }
                                    actualSha = Hashing.hex(digest.digest())
                                } else {
                                    p.skipChildren()
                                }
                            else -> p.skipChildren()
                        }
                    }
                }
            }
        } catch (e: JsonProcessingException) {
            throw BackupInvalid("The backup is not readable")
        } catch (e: java.io.IOException) {
            throw BackupInvalid("The file is damaged or is not a StrategyForge backup")
        }
        if (format != FORMAT) throw BackupInvalid("Not a StrategyForge backup")
        if (actualSha == null) throw BackupInvalid("The backup has no data")
        if (actualSha != sha) throw BackupInvalid("Checksum mismatch: the backup was modified or damaged")
        val missing = SCHEMA_TABLES.filter { it !in tables }
        if (missing.isNotEmpty()) throw BackupInvalid("The backup is missing tables: ${missing.joinToString()}")
        val created = runCatching { Instant.parse(createdAt!!) }.getOrElse { throw BackupInvalid("The backup has no creation time") }
        return Scan(schemaVersion ?: "", created, tables, rows)
    }

    /**
     * Reads the "tables" object, writing the same compact JSON text that was hashed when it was made
     * into [w] (the checksum is over that text). Returns the rows of known tables.
     */
    private fun readTables(
        p: JsonParser,
        w: Writer,
        tables: MutableList<String>,
        onColumns: (String, List<String>) -> Unit,
        onRow: (String, List<Any?>) -> Unit,
    ): Long {
        var rows = 0L
        w.write("{")
        var firstTable = true
        while (p.nextToken() == JsonToken.FIELD_NAME) {
            val table = p.currentName()
            if (!firstTable) w.write(",")
            firstTable = false
            w.write(q(table))
            w.write(":")
            if (p.nextToken() != JsonToken.START_OBJECT) {
                copy(p, w)
                continue
            }
            val known = table in TABLES
            if (known) tables += table
            w.write("{")
            var firstField = true
            var columns: List<String>? = null
            while (p.nextToken() == JsonToken.FIELD_NAME) {
                val field = p.currentName()
                if (!firstField) w.write(",")
                firstField = false
                w.write(q(field))
                w.write(":")
                p.nextToken()
                when {
                    field == "columns" && p.currentToken() == JsonToken.START_ARRAY -> {
                        val names = mutableListOf<String>()
                        w.write("[")
                        while (p.nextToken() != JsonToken.END_ARRAY) {
                            if (names.isNotEmpty()) w.write(",")
                            val text = if (p.currentToken() == JsonToken.VALUE_STRING) p.text else throw BackupInvalid("The backup is not readable")
                            names += text
                            w.write(q(text))
                        }
                        w.write("]")
                        columns = names
                        if (known) onColumns(table, names)
                    }
                    field == "rows" && p.currentToken() == JsonToken.START_ARRAY -> {
                        if (known && columns == null) throw BackupInvalid("The backup is not readable")
                        w.write("[")
                        var n = 0L
                        while (p.nextToken() != JsonToken.END_ARRAY) {
                            if (n++ > 0) w.write(",")
                            if (p.currentToken() != JsonToken.START_ARRAY) throw BackupInvalid("The backup is not readable")
                            val row = mutableListOf<Any?>()
                            w.write("[")
                            while (p.nextToken() != JsonToken.END_ARRAY) {
                                if (row.isNotEmpty()) w.write(",")
                                row += value(p, w)
                            }
                            w.write("]")
                            if (known) onRow(table, row)
                        }
                        w.write("]")
                        if (known) rows += n
                    }
                    else -> copy(p, w)
                }
            }
            w.write("}")
        }
        w.write("}")
        return rows
    }

    /** Copies one value as the backup's JSON text and returns what is stored for it, as restore always has. */
    private fun value(
        p: JsonParser,
        w: Writer,
    ): Any? =
        when (p.currentToken()) {
            JsonToken.VALUE_NULL -> null.also { w.write("null") }
            JsonToken.VALUE_STRING -> p.text.also { w.write(q(it)) }
            JsonToken.VALUE_NUMBER_INT, JsonToken.VALUE_NUMBER_FLOAT ->
                p.text.let { t ->
                    w.write(t)
                    t.toLongOrNull() ?: t
                }
            JsonToken.VALUE_TRUE -> "true".also { w.write(it) }
            JsonToken.VALUE_FALSE -> "false".also { w.write(it) }
            else -> StringWriter().also { copy(p, it) }.toString().also { w.write(it) }
        }

    /** Copies the current value, of any shape, as compact JSON (the text kotlinx writes). */
    private fun copy(
        p: JsonParser,
        w: Writer,
    ) {
        when (p.currentToken()) {
            JsonToken.START_OBJECT -> {
                w.write("{")
                var first = true
                while (p.nextToken() == JsonToken.FIELD_NAME) {
                    if (!first) w.write(",")
                    first = false
                    w.write(q(p.currentName()))
                    w.write(":")
                    p.nextToken()
                    copy(p, w)
                }
                w.write("}")
            }
            JsonToken.START_ARRAY -> {
                w.write("[")
                var first = true
                while (p.nextToken() != JsonToken.END_ARRAY) {
                    if (!first) w.write(",")
                    first = false
                    copy(p, w)
                }
                w.write("]")
            }
            else -> value(p, w)
        }
    }

    private fun tableColumns(table: String): List<String> = db.sql("pragma table_info($table)").list { it.string("name")!! }

    /** The insert for a known table's columns, or null when there is nothing to load; unknown columns are refused. */
    private fun insertSql(
        table: String,
        columns: List<String>,
    ): String? {
        val known = tableColumns(table).toSet()
        val unknown = columns.filterNot { it in known }
        if (unknown.isNotEmpty()) throw Problems.unprocessable("backup-schema-mismatch", "Backup table $table has unknown columns: ${unknown.joinToString()}")
        if (columns.isEmpty()) return null
        return "insert into $table(${columns.joinToString()}) values (${columns.indices.joinToString { ":p$it" }})"
    }

    /** A JSON string literal exactly as kotlinx writes it, so checksums match backups made before. */
    private fun q(s: String): String = JsonPrimitive(s).toString()

    companion object {
        const val FORMAT = "strategyforge-backup"

        /** Written into every backup; restore accepts this or any older version (D-034). */
        val SCHEMA_VERSION: String get() = "engine-${Db.SCHEMA_VERSION}"

        private val NAME = Regex("^strategyforge-[0-9]{8}-[0-9]{6}-[a-z0-9]{1,8}\\.sfbk$")
        private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)
        private const val BUFFER = 64 * 1024

        /** Streaming reader for backups; a single text value (a strategy, an audit entry) may be large. */
        private val JSON: JsonFactory =
            JsonFactory
                .builder()
                .streamReadConstraints(
                    StreamReadConstraints
                        .builder()
                        .maxStringLength(Int.MAX_VALUE)
                        .maxNumberLength(Int.MAX_VALUE)
                        .build(),
                ).build()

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
