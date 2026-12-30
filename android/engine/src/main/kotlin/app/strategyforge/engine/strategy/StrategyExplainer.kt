package app.strategyforge.engine.strategy

import java.math.BigDecimal

/** Plain-English explanation of a validated strategy (FR-046). Deterministic; no AI involved. */
object StrategyExplainer {
    fun explain(d: StrategyDefinition): String = (if (d.isPlan) plan(d) else single(d)) + rankText(d)

    /** How free position slots are shared out when several symbols signal at once (D-084). */
    private fun rankText(d: StrategyDefinition): String {
        val r = d.rank ?: return ""
        return " When more symbols signal an entry than there are free position slots (${d.risk.maximumOpenPositions} at most), those with the ${if (r.descending) "highest" else "lowest"} ${operand(r.by, d).removePrefix("the ")} are bought first."
    }

    private fun market(d: StrategyDefinition): String {
        val universe = if (d.symbols.size <= 8) d.symbols.joinToString(", ") else "${d.symbols.take(8).joinToString(", ")} and ${d.symbols.size - 8} more"
        return "$universe (${d.assetClass.name.replace('_', ' ').lowercase()}) on ${label(d.timeframe.code)} bars"
    }

    private fun single(d: StrategyDefinition): String {
        val sb = StringBuilder()
        val market = market(d)
        when (d.direction) {
            Direction.LONG_ONLY -> sb.append("Buy $market when ${group(d.entry, d)}. ")
            Direction.SHORT_ONLY -> sb.append("Open simulated short positions in $market when ${group(d.entry, d)}. ")
            Direction.BOTH -> {
                sb.append("Trades $market in both directions. Buy when ${group(d.entry, d)}. ")
                d.shortEntry?.let { sb.append("Open a simulated short when ${group(it, d)}. ") }
            }
        }
        trade(d, sb)
        sb.append(", placed as ${d.order.orderType.lowercase()} orders (${d.order.timeInForce})")
        d.order.limitOffsetPercent?.let { sb.append(" with a ${pct(it)} limit offset") }
        sb.append(". ")
        risk(d, sb)
        return sb.toString()
    }

    private fun stopText(
        r: StopRule,
        short: Boolean,
        d: StrategyDefinition,
    ): String {
        val where = r.at?.let { operand(it, d) } ?: if (short) "the signal candle's high" else "the signal candle's low"
        val buffer = if (r.bufferPercent.signum() > 0) " plus ${pct(r.bufferPercent)}" else ""
        return "${if (short) "above" else "below"} $where$buffer"
    }

    private fun targetsText(
        ts: List<TargetRule>,
        d: StrategyDefinition,
    ): String =
        ts
            .mapIndexed { n, t ->
                val where = t.at?.let { operand(it, d) } ?: "${t.rMultiple!!.stripTrailingZeros().toPlainString()}R (times the risk)"
                if (n == ts.lastIndex) "the rest at $where" else "${pct(t.closePercent)} at $where"
            }.joinToString(", ")

    /** Exits, partial profits and sizing of one strategy or setup. */
    private fun trade(
        d: StrategyDefinition,
        sb: StringBuilder,
    ) {
        if (d.exit.structured) {
            structured(d, sb)
            return
        }
        sb.append("Exit at a ${pct(d.exit.stopLossPercent)} stop loss, a ${pct(d.exit.takeProfitPercent)} profit target")
        d.exit.trailingStopPercent?.let { sb.append(", a ${pct(it)} trailing stop") }
        sb.append(", or after ${d.exit.maximumHoldingBars} bars")
        d.exit.conditions?.let { sb.append(if (d.direction == Direction.BOTH) ", or (longs) when ${group(it, d)}" else ", or when ${group(it, d)}") }
        d.exit.shortConditions?.let { sb.append(", or (shorts) when ${group(it, d)}") }
        sb.append(". ")
        d.exit.partialTakeProfit?.let {
            sb.append("Take ${pct(it.closePercent)} of the position off at a ${pct(it.atPercent)} gain")
            sb.append(if (it.moveStopToEntry) " and then move the stop to the entry price. " else ". ")
        }
        sb.append(
            when (d.sizing.method) {
                SizingMethod.PERCENT_OF_EQUITY -> "Each position uses ${pct(d.sizing.value)} of portfolio equity"
                SizingMethod.FIXED_CASH -> "Each position uses ${d.sizing.value.stripTrailingZeros().toPlainString()} USD"
                SizingMethod.FIXED_QUANTITY -> "Each position is ${d.sizing.value.stripTrailingZeros().toPlainString()} units"
                SizingMethod.RISK_PERCENT ->
                    "Each position is sized so that hitting the stop loses ${pct(d.sizing.value)} of equity" +
                        " (at most ${pct(d.risk.maximumPositionPercent ?: java.math.BigDecimal(100))} of equity in one position)"
            },
        )
    }

    /** Chart-level stops, targets and trailing (D-047). */
    private fun structured(
        d: StrategyDefinition,
        sb: StringBuilder,
    ) {
        val e = d.exit
        val sides = if (d.direction == Direction.BOTH && (e.shortStop != null || e.shortTargets.isNotEmpty())) listOf(false, true) else listOf(d.direction == Direction.SHORT_ONLY)
        sides.forEach { short ->
            val who = if (sides.size > 1) (if (short) "Shorts: " else "Longs: ") else ""
            val stop = e.stopFor(short)?.let { stopText(it, short && (sides.size > 1 || d.direction == Direction.SHORT_ONLY), d) } ?: "${pct(e.stopLossPercent)} from entry"
            sb.append("${who}Stop $stop (never more than ${pct(e.stopLossPercent)} away, or no trade)")
            e.targetsFor(short).takeIf { it.isNotEmpty() }?.let { sb.append("; take profit ${targetsText(it, d)}") }
            sb.append(". ")
        }
        e.minimumRewardRisk?.let { sb.append("Skip a trade whose first target pays less than ${it.stripTrailingZeros().toPlainString()} times the risk. ") }
        e.breakevenAfterTarget?.let { sb.append("Move the stop to the entry price after target $it. ") }
        e.trailing?.let {
            sb.append("Then trail the stop to each new confirmed swing (${it.swingPeriod} bars each side)")
            sb.append(if (it.afterTarget > 0) " once target ${it.afterTarget} is taken. " else ". ")
        }
        sb.append("Also exit at a ${pct(e.takeProfitPercent)} gain at most, or after ${e.maximumHoldingBars} bars")
        e.conditions?.let { sb.append(if (d.direction == Direction.BOTH) ", or (longs) when ${group(it, d)}" else ", or when ${group(it, d)}") }
        e.shortConditions?.let { sb.append(", or (shorts) when ${group(it, d)}") }
        sb.append(". ")
        sb.append(
            when (d.sizing.method) {
                SizingMethod.RISK_PERCENT ->
                    "Each position is sized so that hitting its stop loses ${pct(d.sizing.value)} of equity" +
                        " (at most ${pct(d.risk.maximumPositionPercent ?: java.math.BigDecimal(100))} of equity in one position)"
                SizingMethod.PERCENT_OF_EQUITY -> "Each position uses ${pct(d.sizing.value)} of portfolio equity"
                SizingMethod.FIXED_CASH -> "Each position uses ${d.sizing.value.stripTrailingZeros().toPlainString()} USD"
                SizingMethod.FIXED_QUANTITY -> "Each position is ${d.sizing.value.stripTrailingZeros().toPlainString()} units"
            },
        )
    }

    private fun risk(
        d: StrategyDefinition,
        sb: StringBuilder,
    ) {
        sb.append("At most ${d.risk.maximumOpenPositions} open positions and ${d.risk.maximumDailyTrades} trades per day; stop for the day after a ${pct(d.risk.maximumDailyLossPercent)} loss")
        d.risk.maximumDrawdownPercent?.let { sb.append("; suspend after a ${pct(it)} drawdown") }
        d.risk.maximumDailyLosingTrades?.let { sb.append("; no new trades after $it losing trade(s) in a day") }
        sb.append(". Requires ${d.minimumHistoryBars} bars of history and quotes no older than ${d.maximumQuoteAgeSeconds} seconds. ")
        sb.append("Global, portfolio and order risk limits also apply; the strictest limit always wins. Paper trading only.")
    }

    /** A trading plan (D-045): its context and policies, each setup in priority order, then plan-wide risk. */
    private fun plan(d: StrategyDefinition): String {
        val sb = StringBuilder()
        sb.append("Trading plan with ${d.setups.size} setup(s) on ${market(d)}. ")
        d.plan.longWhen?.let { sb.append("Longs are only taken while ${group(it, d)}. ") }
        d.plan.shortWhen?.let { sb.append("Shorts are only taken while ${group(it, d)}. ") }
        sb.append(
            when (d.plan.conflictPolicy) {
                ConflictPolicy.ONE_PER_SYMBOL -> "One position per symbol: when several setups fire, the highest-priority setup takes it. "
                ConflictPolicy.STACK -> "Setups may each hold a position in the same symbol (same direction only), one new entry per symbol per bar. "
            },
        )
        sb.append(
            when (d.plan.capitalPolicy) {
                CapitalPolicy.SHARED -> "All setups size from the whole portfolio. "
                CapitalPolicy.ALLOCATED -> "Each setup sizes from, and is capped at, its own share of the portfolio. "
            },
        )
        d.plan.maximumOpenRiskPercent?.let { sb.append("No new position while more than ${pct(it)} of equity is at risk to the stops. ") }
        d.setups.forEachIndexed { n, s ->
            val sd = s.def
            sb.append("\n\nSetup ${n + 1}: ${s.name} (priority ${s.priority}")
            s.allocationPercent?.takeIf { d.plan.capitalPolicy == CapitalPolicy.ALLOCATED }?.let { sb.append(", ${pct(it)} of capital") }
            s.maximumOpenPositions?.let { sb.append(", at most $it open") }
            s.decisionTimeframe?.let { sb.append(", decides on ${anchorWord(it)} closes") }
            sb.append("). ")
            s.description?.let { sb.append(it.trim().removeSuffix(".")).append(". ") }
            s.appliesWhen?.let { sb.append("Applies only while ${group(it, d)}. ") }
            when (sd.direction) {
                Direction.LONG_ONLY -> sb.append("Buy when ${group(sd.entry, d)}. ")
                Direction.SHORT_ONLY -> sb.append("Open a simulated short when ${group(sd.entry, d)}. ")
                Direction.BOTH -> {
                    sb.append("Buy when ${group(sd.entry, d)}. ")
                    sd.shortEntry?.let { sb.append("Open a simulated short when ${group(it, d)}. ") }
                }
            }
            trade(sd, sb)
            sb.append(".")
        }
        sb.append("\n\nOrders are ${d.order.orderType.lowercase()} (${d.order.timeInForce})")
        d.order.limitOffsetPercent?.let { sb.append(" with a ${pct(it)} limit offset") }
        sb.append(". Across the whole plan: ")
        risk(d, sb)
        return sb.toString()
    }

    private fun group(
        g: RuleGroup,
        d: StrategyDefinition,
    ): String {
        val parts = g.conditions.map { n -> if (n is RuleGroup) "(${group(n, d)})" else condition(n as Condition, d) }
        if (parts.size == 1) return parts.single()
        return when (g.operator) {
            GroupOperator.ALL -> "all of: "
            GroupOperator.ANY -> "any of: "
            GroupOperator.AT_LEAST -> "at least ${g.count} of: "
        } + parts.joinToString("; ")
    }

    private fun condition(
        c: Condition,
        d: StrategyDefinition,
    ): String {
        val cmp =
            when (c.comparison) {
                Comparison.GT -> "is above"
                Comparison.GTE -> "is at or above"
                Comparison.LT -> "is below"
                Comparison.LTE -> "is at or below"
                Comparison.EQ -> "equals"
                Comparison.CROSSES_ABOVE -> "crosses above"
                Comparison.CROSSES_BELOW -> "crosses below"
            }
        val offset = if (c.offsetBars > 0) " (${c.offsetBars} bars ago)" else ""
        val window =
            when {
                c.withinBars <= 1 -> ""
                c.minimumBars <= 1 -> " within the last ${c.withinBars} bars"
                else -> " on at least ${c.minimumBars} of the last ${c.withinBars} bars"
            }
        return "${operand(c.left, d)} $cmp ${operand(c.right, d)}$window$offset"
    }

    private fun operand(
        o: Operand,
        d: StrategyDefinition,
    ): String =
        when (o) {
            is Operand.Constant -> o.value.stripTrailingZeros().toPlainString()
            is Operand.Price -> "the ${o.field.name.lowercase()} price"
            is Operand.IndicatorRef -> {
                val spec = d.indicators.firstOrNull { it.id == o.id }
                val base =
                    when (spec?.type) {
                        IndicatorType.SMA -> "the ${spec.period}-bar simple moving average"
                        IndicatorType.EMA -> "the ${spec.period}-bar exponential moving average"
                        IndicatorType.RSI -> "RSI(${spec.period})"
                        IndicatorType.ATR -> "ATR(${spec.period})"
                        IndicatorType.MACD -> "MACD(${spec.fastPeriod},${spec.slowPeriod},${spec.signalPeriod})"
                        IndicatorType.BOLLINGER_BANDS -> "Bollinger Bands(${spec.period}, ${spec.standardDeviations?.stripTrailingZeros()?.toPlainString()})"
                        IndicatorType.HIGHEST -> "the highest high of the previous ${spec.period} bars"
                        IndicatorType.LOWEST -> "the lowest low of the previous ${spec.period} bars"
                        IndicatorType.SWING_HIGH -> "the latest swing high (resistance, ${spec.period} bars each side)"
                        IndicatorType.SWING_LOW -> "the latest swing low (support, ${spec.period} bars each side)"
                        IndicatorType.RELATIVE_VOLUME -> "volume relative to its ${spec.period}-bar average"
                        IndicatorType.ROC -> "the ${spec.period}-bar % change (momentum)"
                        IndicatorType.CALENDAR ->
                            return when (o.component) {
                                "month" -> "the month (1 = January ... 12 = December)"
                                "dayOfWeek" -> "the weekday (1 = Monday ... 7 = Sunday)"
                                else -> "the day of the month"
                            }
                        IndicatorType.BULLISH_ENGULFING -> "a bullish engulfing candle (1 = yes)"
                        IndicatorType.BEARISH_ENGULFING -> "a bearish engulfing candle (1 = yes)"
                        IndicatorType.HAMMER -> "a hammer candle (1 = yes)"
                        IndicatorType.SHOOTING_STAR -> "a shooting star candle (1 = yes)"
                        IndicatorType.DOJI -> "a doji candle (1 = yes)"
                        IndicatorType.MORNING_STAR -> "a morning star pattern (1 = yes)"
                        IndicatorType.EVENING_STAR -> "an evening star pattern (1 = yes)"
                        IndicatorType.PERIOD_LEVELS -> return periodLevel(spec.anchor!!, o.component)
                        IndicatorType.VWAP -> "the ${anchorWord(spec.anchor!!)} VWAP"
                        IndicatorType.ANCHORED_VWAP ->
                            "the VWAP anchored at the ${if (spec.anchorPoint == AnchorPoint.HIGHEST_HIGH) "highest high" else "lowest low"} of the previous ${spec.period} bars"
                        IndicatorType.FIBONACCI -> return fib(spec, o.component)
                        IndicatorType.VOLUME_PROFILE -> return profile(spec, o.component)
                        IndicatorType.LEVEL -> {
                            val from = spec.from
                            if (from is Operand.Constant && from.value.signum() == 0) return "${spec.ratio?.stripTrailingZeros()?.toPlainString()} x ${spec.to?.let { operand(it, d) }}"
                            return "the level ${spec.ratio?.stripTrailingZeros()?.toPlainString()} of the way from ${spec.from?.let { operand(it, d) }} to ${spec.to?.let { operand(it, d) }}"
                        }
                        IndicatorType.ROUND_NUMBER ->
                            return "the round number (multiple of ${spec.step?.stripTrailingZeros()?.toPlainString()}) ${if (o.component == "above") "above" else "at or below"} the close"
                        IndicatorType.NAKED_POC ->
                            return "the nearest untested ${anchorWord(spec.anchor!!)} volume-profile POC (of the last ${spec.period}) ${if (o.component == "above") "above" else "at or below"} the close"
                        IndicatorType.OPEN_INTEREST ->
                            return if (o.component == "change") "the % change in futures open interest over ${spec.period} bars" else "futures open interest (contracts)"
                        IndicatorType.FUNDING_RATE ->
                            return if (o.component == "annualized") "the annualised futures funding rate (%)" else "the futures funding rate (% per hour)"
                        IndicatorType.CVD ->
                            return if (o.component == "delta") "this bar's futures taker delta (buy minus sell volume)" else "the cumulative futures taker delta (CVD) of the last ${spec.period} bars"
                        null -> o.id
                    }
                val htf = spec?.timeframe?.let { "${anchorWord(it)} " } ?: ""
                (if (o.component == "value") base else "$base ${o.component} line").let { if (it.startsWith("the ")) "the $htf" + it.removePrefix("the ") else htf + it }
            }
        }

    private fun pct(v: BigDecimal) = v.stripTrailingZeros().toPlainString() + "%"

    private fun anchorWord(a: Anchor) =
        when (a) {
            Anchor.M30 -> "30-minute"
            Anchor.H1 -> "hourly"
            Anchor.H4 -> "4-hour"
            Anchor.DAY -> "daily"
            Anchor.WEEK -> "weekly"
            Anchor.MONTH -> "monthly"
        }

    private fun periodLevel(
        a: Anchor,
        component: String,
    ): String {
        val (cur, prev) =
            when (a) {
                Anchor.M30 -> "this 30-minute candle's" to "the previous 30-minute candle's"
                Anchor.H1 -> "this hourly candle's" to "the previous hourly candle's"
                Anchor.H4 -> "this 4-hour candle's" to "the previous 4-hour candle's"
                Anchor.DAY -> "today's" to "the previous day's"
                Anchor.WEEK -> "this week's" to "the previous week's"
                Anchor.MONTH -> "this month's" to "the previous month's"
            }
        return when (component) {
            "open" -> "$cur open"
            "high" -> "$cur high so far"
            "low" -> "$cur low so far"
            "prevOpen" -> "$prev open"
            "prevHigh" -> "$prev high"
            "prevLow" -> "$prev low"
            "prevClose" -> "$prev close"
            else -> "$prev midpoint (EQ)"
        }
    }

    private fun fib(
        s: IndicatorSpec,
        component: String,
    ): String {
        val range = "the ${s.timeframe?.let { anchorWord(it) + " " } ?: ""}range of the previous ${s.period} ${if (s.timeframe != null) "periods" else "bars"}"
        return when (component) {
            "high" -> "the high of $range"
            "low" -> "the low of $range"
            "trend" -> "the direction of $range (1 = up, -1 = down)"
            else -> "the ${FIB_LEVELS[component]!!.stripTrailingZeros().toPlainString()} Fibonacci retracement of $range"
        }
    }

    private fun profile(
        s: IndicatorSpec,
        component: String,
    ): String {
        val name =
            when (component) {
                "poc" -> "point of control"
                "vah" -> "value area high"
                else -> "value area low"
            }
        val scope =
            s.anchor?.let { a ->
                "the previous " +
                    when (a) {
                        Anchor.DAY -> "day"
                        Anchor.WEEK -> "week"
                        Anchor.MONTH -> "month"
                        else -> "${anchorWord(a)} period"
                    }
            } ?: "the previous ${s.period} bars"
        return "the volume-profile $name of $scope"
    }

    private fun label(tf: String) = mapOf("1m" to "1-minute", "5m" to "5-minute", "15m" to "15-minute", "30m" to "30-minute", "1h" to "1-hour", "4h" to "4-hour", "1d" to "daily")[tf] ?: tf
}
