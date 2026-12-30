package app.strategyforge.engine.operations

import app.strategyforge.engine.Engine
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
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.sql.DriverManager
import java.time.Instant
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** D-082 backups are written and read one row at a time, in the same format and with the same checksum as before. */
class BackupStreamingTest {
    @TempDir lateinit var dir: File

    private val e =
        Engine(
            JdbcSqlBackend(DriverManager.getConnection("jdbc:sqlite::memory:")),
            MutableClock(Instant.parse("2026-12-30T12:00:00Z")),
            fixtureReader = { rel -> TestEngine::class.java.getResource("/replay/$rel")!!.readText() },
            backupDir = { dir },
        )

    private fun candles() = e.db.sql("select count(*) from candles").long()

    /** Downloaded price history, the data that grew backups past what the phone could hold in memory. */
    private fun addHistory(n: Int) {
        val instrument =
            e.db
                .sql("select id from instruments order by id")
                .list { it.str("id") }
                .first()
        e.db.tx {
            repeat(n) { i ->
                e.db
                    .sql(
                        """
                        insert into candles(instrument_id, timeframe, open_time, open, high, low, close, volume, provider, feed_type, received_at)
                        values (:i, 'TEST', :t, '101.25', '102.5', '"quoted" \ value', 'ünïcode', '12345.678', 'test', 'EOD', :t)
                        """.trimIndent(),
                    ).param("i", instrument)
                    .param("t", i.toLong())
                    .update()
            }
        }
    }

    private fun json(f: File): JsonObject = Json.parseToJsonElement(GZIPInputStream(f.inputStream()).use { String(it.readBytes()) }).jsonObject

    @Test
    fun `a large backup verifies and restores every row`() {
        e.portfolio("Main")
        val before = candles()
        addHistory(20_000)
        val backup = e.backups.create()
        assertThat(backup.rows).isGreaterThanOrEqualTo(before + 20_000)
        assertThat(e.backups.verify(backup.file.name).valid).isTrue()
        assertThat(e.backups.verify(backup.file.name).rows).isEqualTo(backup.rows)

        e.db.sql("delete from candles where timeframe = 'TEST'").update()
        e.auth.confirmed()
        val restored = e.backups.restore(backup.file.name)
        assertThat(restored.rows).isEqualTo(backup.rows)
        assertThat(candles()).isEqualTo(before + 20_000)
        assertThat(e.db.sql("select low from candles where timeframe = 'TEST' and open_time = 7").list { it.str("low") }).containsExactly("\"quoted\" \\ value")
    }

    @Test
    fun `the checksum is the one older versions compute`() {
        e.portfolio("Main")
        addHistory(50)
        val backup = e.backups.create()
        val doc = json(File(dir, backup.file.name))
        // Older versions hash the parsed tables printed back as JSON.
        assertThat(Hashing.sha256Hex(doc.getValue("tables").toString())).isEqualTo(doc.getValue("sha256").jsonPrimitive.content).isEqualTo(backup.sha256)
        assertThat(doc.getValue("format").jsonPrimitive.content).isEqualTo(BackupService.FORMAT)
        assertThat(doc.getValue("tables").jsonObject.keys).containsExactlyElementsOf(BackupService.TABLES)
    }

    @Test
    fun `a backup written the old way, all in one piece, still restores`() {
        e.portfolio("Main")
        addHistory(10)
        val name =
            e.backups
                .create()
                .file.name
        val f = File(dir, name)
        val doc = json(f)
        val old = JsonObject(linkedMapOf("format" to doc.getValue("format"), "schemaVersion" to doc.getValue("schemaVersion"), "createdAt" to doc.getValue("createdAt"), "sha256" to doc.getValue("sha256"), "tables" to doc.getValue("tables")))
        GZIPOutputStream(f.outputStream()).use { it.write(old.toString().toByteArray()) }
        assertThat(e.backups.verify(name).valid).isTrue()
        e.db.sql("delete from candles where timeframe = 'TEST'").update()
        e.auth.confirmed()
        e.backups.restore(name)
        assertThat(e.db.sql("select count(*) from candles where timeframe = 'TEST'").long()).isEqualTo(10)
    }

    @Test
    fun `a changed value fails the checksum and is never restored`() {
        e.portfolio("Main")
        addHistory(10)
        val name =
            e.backups
                .create()
                .file.name
        val f = File(dir, name)
        val text = GZIPInputStream(f.inputStream()).use { String(it.readBytes()) }
        GZIPOutputStream(f.outputStream()).use { it.write(text.replace("101.25", "999.25").toByteArray()) }
        val v = e.backups.verify(name)
        assertThat(v.valid).isFalse()
        assertThat(v.error).contains("Checksum")
        val junk = File(dir, "strategyforge-20261230-120000-junk.sfbk").also { it.writeText("not a backup") }
        assertThat(e.backups.verify(junk.name).valid).isFalse()
    }
}
