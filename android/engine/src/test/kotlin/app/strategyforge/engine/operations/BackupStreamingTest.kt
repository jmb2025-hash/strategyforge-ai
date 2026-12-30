package app.strategyforge.engine.operations

import app.strategyforge.engine.Engine
import app.strategyforge.engine.common.EngineException
import app.strategyforge.engine.common.Hashing
import app.strategyforge.engine.db.JdbcSqlBackend
import app.strategyforge.engine.db.str
import app.strategyforge.engine.support.MutableClock
import app.strategyforge.engine.support.TestEngine
import app.strategyforge.engine.support.portfolio
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.sql.DriverManager
import java.time.Instant
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Backups are written and read a row at a time, so a large database fits; the file format is unchanged. */
class BackupStreamingTest {
    @TempDir lateinit var dir: File

    private val e =
        Engine(
            JdbcSqlBackend(DriverManager.getConnection("jdbc:sqlite::memory:")),
            MutableClock(Instant.parse("2026-10-10T12:00:00Z")),
            fixtureReader = { rel -> TestEngine::class.java.getResource("/replay/$rel")!!.readText() },
            backupDir = { dir },
        )

    private fun settings() = e.db.sql("select count(*) from settings").long()

    private fun addSettings(n: Int) =
        e.db.tx {
            repeat(n) { i ->
                e.db
                    .sql("insert into settings(key, value) values (:k, :v)")
                    .param("k", "test_$i")
                    .param("v", "value \"$i\" \\ é ✓ \n line two")
                    .update()
            }
        }

    private fun text(name: String) = GZIPInputStream(File(dir, name).inputStream()).use { String(it.readBytes()) }

    private fun write(
        name: String,
        text: String,
    ) = GZIPOutputStream(File(dir, name).outputStream()).use { it.write(text.toByteArray()) }

    @Test
    fun `a new backup is the same JSON older app versions read, with the same checksum`() {
        e.portfolio("Main")
        addSettings(50)
        val b = e.backups.create()
        val doc = Json.parseToJsonElement(text(b.file.name)).jsonObject
        assertThat(doc.getValue("format").jsonPrimitive.content).isEqualTo(BackupService.FORMAT)
        val tables = doc.getValue("tables") as JsonObject
        assertThat(tables.keys).containsExactlyElementsOf(BackupService.TABLES)
        // The checksum older versions compute: over the tables as kotlinx prints them.
        assertThat(Hashing.sha256Hex(tables.toString())).isEqualTo(doc.getValue("sha256").jsonPrimitive.content).isEqualTo(b.sha256)
    }

    @Test
    fun `a large database backs up and restores`() {
        e.portfolio("Main")
        addSettings(60_000)
        val before = settings()
        val b = e.backups.create()
        assertThat(b.rows).isGreaterThanOrEqualTo(60_000)
        val v = e.backups.verify(b.file.name)
        assertThat(v.valid).isTrue()
        assertThat(v.rows).isEqualTo(b.rows)
        e.db.sql("delete from settings where key like 'test_%'").update()
        e.auth.confirmed()
        e.backups.restore(b.file.name)
        assertThat(settings()).isEqualTo(before)
        assertThat(e.db.sql("select value from settings where key = 'test_7'").firstOrNull { it.str("value") })
            .isEqualTo("value \"7\" \\ é ✓ \n line two")
    }

    @Test
    fun `a backup written the old way, checksum first, still verifies and restores`() {
        e.portfolio("Main")
        addSettings(10)
        val name =
            e.backups
                .create()
                .file.name
        val doc = Json.parseToJsonElement(text(name)).jsonObject
        val old = JsonObject(linkedMapOf("format" to doc.getValue("format"), "schemaVersion" to doc.getValue("schemaVersion"), "createdAt" to doc.getValue("createdAt"), "sha256" to doc.getValue("sha256"), "tables" to doc.getValue("tables")))
        write(name, old.toString())
        assertThat(e.backups.verify(name).valid).isTrue()
        e.db.sql("delete from settings where key like 'test_%'").update()
        e.auth.confirmed()
        e.backups.restore(name)
        assertThat(e.db.sql("select count(*) from settings where key like 'test_%'").long()).isEqualTo(10)
    }

    @Test
    fun `a changed backup fails verification and restoring it changes nothing`() {
        e.portfolio("Main")
        addSettings(10)
        val name =
            e.backups
                .create()
                .file.name
        write(name, text(name).replace("value \\\"3\\\"", "value \\\"9\\\""))
        val v = e.backups.verify(name)
        assertThat(v.valid).isFalse()
        assertThat(v.error).contains("Checksum mismatch")
        e.db.sql("delete from settings where key = 'test_1'").update()
        val before = settings()
        e.auth.confirmed()
        assertThatThrownBy { e.backups.restore(name) }.isInstanceOf(EngineException::class.java).hasMessageContaining("Checksum mismatch")
        assertThat(settings()).isEqualTo(before)
    }

    @Test
    fun `a file that is not a backup is reported, not crashed on`() {
        e.portfolio("Main")
        val name =
            e.backups
                .create()
                .file.name
        write(name, "{\"format\":\"strategyforge-backup\",\"tables\":{\"settings\":")
        assertThat(e.backups.verify(name).valid).isFalse()
        write(name, "not json")
        assertThat(e.backups.verify(name).valid).isFalse()
        File(dir, name).writeText("not gzip")
        assertThat(e.backups.verify(name).valid).isFalse()
        assertThat(dir.listFiles()!!.filter { it.name.endsWith(".tmp") }).isEmpty()
    }
}
