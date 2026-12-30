package app.strategyforge.engine.strategy

import app.strategyforge.engine.backtest.BacktestEngine
import app.strategyforge.engine.backtest.BacktestParams
import app.strategyforge.engine.backtest.SymbolSeries
import app.strategyforge.engine.common.JacksonCanonical
import app.strategyforge.engine.market.AssetClass
import app.strategyforge.engine.market.CandleData
import app.strategyforge.engine.portfolio.CostModel
import app.strategyforge.engine.support.TestEngine
import com.fasterxml.jackson.databind.node.ObjectNode
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant

/** ROC, CALENDAR, numeric LEVEL starts and entry ranking across symbols (D-084). */
class MomentumCalendarRankTest {
    private val day0 = Instant.parse("2026-01-01T00:00:00Z")

    private fun bars(closes: List<Double>): List<CandleData> =
        closes.mapIndexed { i, c ->
            val p = BigDecimal.valueOf(c)
            CandleData(day0.plus(Duration.ofDays(i.toLong())), p, p, p, p, BigDecimal(1000))
        }

    private fun doc(
        symbols: String = "\"BTC-USD\"",
        indicators: String,
        entry: String,
        universeExtra: String = "",
        maxOpen: Int = 1,
        maxHold: Int = 1000,
    ) = """
        {"schemaVersion":"1.0","metadata":{"name":"x","assetClass":"CRYPTO","timeframe":"1d","createdBy":"IMPORTED"},
         "universe":{"symbols":[$symbols]$universeExtra},
         "dataRequirements":{"minimumHistoryBars":5,"maximumQuoteAgeSeconds":3600,"indicators":[$indicators]},
         "entryRules":{"operator":"ALL","conditions":[$entry]},
         "exitRules":{"stopLossPercent":50,"takeProfitPercent":500,"maximumHoldingBars":$maxHold},
         "positionSizing":{"method":"PERCENT_OF_EQUITY","value":30},"orderInstructions":{"orderType":"MARKET","timeInForce":"GTC"},
         "riskLimits":{"maximumOpenPositions":$maxOpen,"maximumDailyTrades":10,"maximumDailyLossPercent":50,"allowShort":false},
         "inactivityConditions":[]}
        """.trimIndent()

    private val validator = TestEngine.create().validator

    private fun validate(json: String) = validator.validateDocument(JacksonCanonical.mapper.readTree(json) as ObjectNode)

    @Test
    fun `ROC is the percent change over the previous N bars`() {
        val r = Indicators.roc(bars(listOf(100.0, 110.0, 121.0, 60.5)).map { it.close }, 1)
        assertThat(r[0]).isNull()
        assertThat(r.drop(1).map { it!!.toDouble() }).containsExactly(10.0, 10.0, -50.0)
        val two = Indicators.roc(bars(listOf(100.0, 110.0, 121.0)).map { it.close }, 2)
        assertThat(two[2]!!.toDouble()).isEqualTo(
            21.0,
            org.assertj.core.data.Offset
                .offset(1e-9),
        )
    }

    @Test
    fun `CALENDAR gives month, weekday and day of the month on the strategy's calendar`() {
        // 2026-08-31 is a Monday; 21:00 New York time on that day is already September 1st in UTC.
        val t = Instant.parse("2026-09-01T01:00:00Z")
        val bar = listOf(CandleData(t, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE))
        val ny =
            Indicators.calendar(
                bar,
                SeriesContext.of(
                    app.strategyforge.engine.market.Timeframe
                        .of("1d"),
                    AssetClass.US_EQUITY,
                ),
            )
        assertThat(ny.mapValues { it.value.single()!!.toInt() }).isEqualTo(mapOf("month" to 8, "dayOfWeek" to 1, "dayOfMonth" to 31))
        val utc =
            Indicators.calendar(
                bar,
                SeriesContext.of(
                    app.strategyforge.engine.market.Timeframe
                        .of("1d"),
                    AssetClass.CRYPTO,
                ),
            )
        assertThat(utc.mapValues { it.value.single()!!.toInt() }).isEqualTo(mapOf("month" to 9, "dayOfWeek" to 2, "dayOfMonth" to 1))
    }

    @Test
    fun `strategies using ROC, CALENDAR, a numeric LEVEL start and a rank validate and explain`() {
        val json =
            doc(
                symbols = "\"BTC-USD\", \"ETH-USD\"",
                indicators =
                    """{"id":"MOM","type":"ROC","period":3},{"id":"CAL","type":"CALENDAR"},{"id":"AVG","type":"SMA","period":3},""" +
                        """{"id":"UP","type":"LEVEL","from":0,"to":"AVG","ratio":1.01}""",
                entry = """{"left":"MOM","comparison":"GT","right":0},{"left":"CAL.month","comparison":"LT","right":9},{"left":"CLOSE","comparison":"GT","right":"UP"}""",
                universeExtra = ""","rankBy":"MOM.value","rankOrder":"DESC"""",
                maxOpen = 1,
            )
        val v = validate(json)
        assertThat(v.errors).`as`(v.errors.toString()).isEmpty()
        val def = StrategyDefinition.from(v.document!!)
        assertThat(def.rank).isEqualTo(EntryRank(Operand.IndicatorRef("MOM", "value"), true))
        val text = StrategyExplainer.explain(def)
        assertThat(text).contains("3-bar % change", "the month (1 = January", "1.01 x the 3-bar simple moving average", "highest 3-bar % change")
    }

    @Test
    fun `a rank must name a declared indicator and rankOrder needs rankBy`() {
        val base = """{"id":"MOM","type":"ROC","period":3}"""
        val entry = """{"left":"MOM","comparison":"GT","right":0}"""
        assertThat(validate(doc(indicators = base, entry = entry, universeExtra = ""","rankBy":"NOPE.value"""")).errors.map { it.code }).contains("UNKNOWN_REFERENCE")
        assertThat(validate(doc(indicators = base, entry = entry, universeExtra = ""","rankBy":"MOM.upper"""")).errors.map { it.code }).contains("UNKNOWN_COMPONENT")
        assertThat(validate(doc(indicators = base, entry = entry, universeExtra = ""","rankOrder":"ASC"""")).errors.map { it.code }).contains("CONTRADICTORY_PARAMETERS")
        assertThat(validate(doc(indicators = """{"id":"CAL","type":"CALENDAR"}""", entry = """{"left":"CAL.week","comparison":"GT","right":0}""")).errors).isNotEmpty()
    }

    private fun rankedBacktest(order: String): List<String> {
        val json =
            doc(
                symbols = "\"A-USD\", \"B-USD\", \"C-USD\"",
                indicators = """{"id":"MOM","type":"ROC","period":3}""",
                entry = """{"left":"MOM","comparison":"GT","right":0}""",
                universeExtra = ""","rankBy":"MOM.value","rankOrder":"$order"""",
                maxOpen = 1,
                maxHold = 4,
            )
        val def = StrategyDefinition.from(JacksonCanonical.mapper.readTree(json))
        // All three rise every day, at 1%, 3% and 2% a day: on the first bar they all signal at once.
        val series =
            listOf("A-USD" to 1.01, "B-USD" to 1.03, "C-USD" to 1.02).map { (s, g) ->
                SymbolSeries(s, AssetClass.CRYPTO, bars((0 until 30).map { 100.0 * Math.pow(g, it.toDouble()) }), BigDecimal("0.01"), BigDecimal("0.00000001"), BigDecimal("0.00000001"))
            }
        val params = BacktestParams(day0, day0.plus(Duration.ofDays(29)), BigDecimal(10000), CostModel())
        return BacktestEngine(def, params)
            .run(series)
            .trades
            .map { it.symbol }
            .distinct()
    }

    @Test
    fun `with one free slot the backtest buys the best-ranked symbol`() {
        assertThat(rankedBacktest("DESC")).containsExactly("B-USD")
        assertThat(rankedBacktest("ASC")).containsExactly("A-USD")
    }
}
