package app.strategyforge.android.core.data

import app.strategyforge.android.core.api.ApiClient
import app.strategyforge.android.core.api.ApiError
import app.strategyforge.android.core.api.Download
import app.strategyforge.android.core.api.SfJson
import app.strategyforge.android.core.api.TokenStore
import app.strategyforge.android.core.cache.CachedResource
import app.strategyforge.android.core.cache.Resource
import app.strategyforge.android.core.model.Activation
import app.strategyforge.android.core.model.AiBudget
import app.strategyforge.android.core.model.Backtest
import app.strategyforge.android.core.model.BackupFile
import app.strategyforge.android.core.model.BackupResult
import app.strategyforge.android.core.model.BackupVerification
import app.strategyforge.android.core.model.BootstrapResponse
import app.strategyforge.android.core.model.BootstrapStatus
import app.strategyforge.android.core.model.CandleChart
import app.strategyforge.android.core.model.ClockView
import app.strategyforge.android.core.model.CountResult
import app.strategyforge.android.core.model.DecisionResult
import app.strategyforge.android.core.model.Device
import app.strategyforge.android.core.model.Diagnostics
import app.strategyforge.android.core.model.Disclosure
import app.strategyforge.android.core.model.EmergencyResult
import app.strategyforge.android.core.model.EmergencyState
import app.strategyforge.android.core.model.EquityChart
import app.strategyforge.android.core.model.FuturesTest
import app.strategyforge.android.core.model.FxRate
import app.strategyforge.android.core.model.Me
import app.strategyforge.android.core.model.Notification
import app.strategyforge.android.core.model.Order
import app.strategyforge.android.core.model.OrderResult
import app.strategyforge.android.core.model.Page
import app.strategyforge.android.core.model.Portfolio
import app.strategyforge.android.core.model.PortfolioSummary
import app.strategyforge.android.core.model.Provider
import app.strategyforge.android.core.model.ProviderType
import app.strategyforge.android.core.model.PushConfig
import app.strategyforge.android.core.model.Recommendation
import app.strategyforge.android.core.model.RecommendationDetail
import app.strategyforge.android.core.model.RecoverResponse
import app.strategyforge.android.core.model.RecoveryCodes
import app.strategyforge.android.core.model.ReportView
import app.strategyforge.android.core.model.ResearchDetail
import app.strategyforge.android.core.model.ResearchSession
import app.strategyforge.android.core.model.RestoreResult
import app.strategyforge.android.core.model.RuntimeState
import app.strategyforge.android.core.model.Scorecard
import app.strategyforge.android.core.model.SessionInfo
import app.strategyforge.android.core.model.SessionResponse
import app.strategyforge.android.core.model.Settings
import app.strategyforge.android.core.model.Slot
import app.strategyforge.android.core.model.StockData
import app.strategyforge.android.core.model.Strategy
import app.strategyforge.android.core.model.StrategyDetail
import app.strategyforge.android.core.model.StrategyResult
import app.strategyforge.android.core.model.TotpSetup
import app.strategyforge.android.core.model.UnreadCount
import app.strategyforge.android.core.state.BudgetForm
import app.strategyforge.android.core.state.ExportRequest
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/** Everything the Home screen needs, fetched together and cached as one entry (NFR-005). */
@Serializable
data class Dashboard(
    val portfolios: List<Portfolio>,
    val primary: PortfolioSummary? = null,
    val emergency: EmergencyState,
    val unread: UnreadCount,
    val pendingRecommendations: Page<Recommendation>,
    val diagnostics: Diagnostics,
    val strategies: List<Strategy>,
    val clock: ClockView? = null,
)

data class OrderDraft(
    val portfolioId: String,
    val symbol: String,
    val side: String,
    val orderType: String,
    val quantity: String,
    val limitPrice: String? = null,
    val stopPrice: String? = null,
    val timeInForce: String = "DAY",
    /** A dollar amount instead of [quantity]: the engine buys or sells that value, fractions included (D-066). */
    val amount: String? = null,
)

/**
 * Single access point to the backend. Reads that screens show offline go through the cache;
 * decisions (accept, emergency controls, activation) always go to the network and are never
 * answered from cache.
 */
class Repository(
    private val api: ApiClient,
    private val cache: CachedResource,
    private val tokens: TokenStore,
) {
    // ----------------------------------------------------------------- access

    suspend fun bootstrapStatus(): BootstrapStatus = api.get("/v1/bootstrap", BootstrapStatus.serializer())

    suspend fun bootstrap(
        username: String,
        password: String,
        deviceName: String,
        timezone: String,
        bootstrapToken: String?,
    ): BootstrapResponse {
        val body =
            buildJsonObject {
                put("username", username)
                put("password", password)
                put("deviceName", deviceName)
                put("timezone", timezone)
                bootstrapToken?.let { put("bootstrapToken", it) }
            }
        val r = api.decode(api.post("/v1/bootstrap", body).body, BootstrapResponse.serializer())
        tokens.save(r.session.accessToken)
        return r
    }

    suspend fun login(
        username: String,
        password: String,
        totp: String?,
        deviceName: String,
    ): SessionResponse {
        val body =
            buildJsonObject {
                put("username", username)
                put("password", password)
                put("deviceName", deviceName)
                totp?.takeIf { it.isNotBlank() }?.let { put("totpCode", it) }
            }
        val s = api.decode(api.post("/v1/auth/login", body).body, SessionResponse.serializer())
        tokens.save(s.accessToken)
        return s
    }

    suspend fun recover(
        username: String,
        recoveryCode: String,
        newPassword: String,
        deviceName: String,
    ): RecoverResponse {
        val body =
            buildJsonObject {
                put("username", username)
                put("recoveryCode", recoveryCode)
                put("newPassword", newPassword)
                put("deviceName", deviceName)
            }
        val r = api.decode(api.post("/v1/auth/recover", body).body, RecoverResponse.serializer())
        tokens.save(r.session.accessToken)
        return r
    }

    suspend fun reauthenticate(
        password: String,
        totp: String?,
    ) {
        api.post(
            "/v1/auth/reauthenticate",
            buildJsonObject {
                put("password", password)
                totp?.takeIf { it.isNotBlank() }?.let { put("totpCode", it) }
            },
        )
    }

    suspend fun logout() {
        try {
            api.post("/v1/auth/logout")
        } finally {
            tokens.save(null)
        }
    }

    fun signedIn(): Boolean = tokens.token() != null

    suspend fun me(): Me = api.get("/v1/auth/me", Me.serializer())

    // ----------------------------------------------------------------- home

    fun dashboard(): Flow<Resource<Dashboard>> = cached("dashboard", Dashboard.serializer()) { dashboardJson() }

    private suspend fun dashboardJson(): JsonElement {
        val portfolios = api.get("/v1/portfolios").body
        val primaryId =
            (portfolios as? JsonArray)
                ?.firstOrNull { (it as? JsonObject)?.get("status")?.let { s -> (s as? JsonPrimitive)?.content } == "ACTIVE" }
                ?.let { ((it as JsonObject)["id"] as JsonPrimitive).content }
        return buildJsonObject {
            put("portfolios", portfolios)
            put("primary", primaryId?.let { api.get("/v1/portfolios/$it/summary").body } ?: JsonNull)
            put("emergency", api.get("/v1/emergency").body)
            put("unread", api.get("/v1/notifications/unread-count").body)
            put("pendingRecommendations", api.get("/v1/recommendations?status=PENDING&limit=20").body)
            put("diagnostics", api.get("/v1/diagnostics").body)
            put("strategies", api.get("/v1/strategies").body)
            put("clock", runCatching { api.get("/v1/market-data/clock").body }.getOrDefault(JsonNull))
        }
    }

    fun diagnostics(): Flow<Resource<Diagnostics>> = cached("diagnostics", Diagnostics.serializer()) { api.get("/v1/diagnostics").body }

    // ----------------------------------------------------------------- portfolio

    fun portfolios(): Flow<Resource<List<Portfolio>>> = cached("portfolios", ListSerializer(Portfolio.serializer())) { api.get("/v1/portfolios").body }

    /** One portfolio's summary now, without the cache (for the running plans on Home, D-060). */
    suspend fun portfolioSummaryNow(id: String): PortfolioSummary = api.get("/v1/portfolios/${seg(id)}/summary", PortfolioSummary.serializer())

    fun portfolioSummary(id: String): Flow<Resource<PortfolioSummary>> = cached("portfolio:$id", PortfolioSummary.serializer()) { api.get("/v1/portfolios/${seg(id)}/summary").body }

    /** FR-103/FR-104: portfolio report and outcome comparison, cached like every other view. */
    fun report(portfolioId: String): Flow<Resource<ReportView>> =
        cached("report:$portfolioId", ReportView.serializer()) {
            buildJsonObject {
                put("report", api.get("/v1/reports/portfolios/${seg(portfolioId)}").body)
                put("outcomes", api.get("/v1/reports/portfolios/${seg(portfolioId)}/outcomes").body)
            }
        }

    fun orders(portfolioId: String): Flow<Resource<Page<Order>>> = cached("orders:$portfolioId", Page.serializer(Order.serializer())) { api.get("/v1/orders?portfolioId=${q(portfolioId)}&limit=100").body }

    /** Turns simulated short selling on or off for a portfolio; turning it on needs a recent device unlock (D-042). */
    suspend fun setShorting(
        portfolioId: String,
        enabled: Boolean,
    ): Portfolio = api.decode(api.post("/v1/portfolios/${seg(portfolioId)}/shorting", buildJsonObject { put("enabled", enabled) }).body, Portfolio.serializer())

    suspend fun createPortfolio(
        name: String,
        startingBalance: String,
    ): Portfolio =
        api.decode(
            api
                .post(
                    "/v1/portfolios",
                    buildJsonObject {
                        put("name", name)
                        put("startingBalance", startingBalance)
                    },
                ).body,
            Portfolio.serializer(),
        )

    suspend fun placeOrder(d: OrderDraft): Order {
        val body =
            buildJsonObject {
                put("portfolioId", d.portfolioId)
                put("symbol", d.symbol)
                put("side", d.side)
                put("orderType", d.orderType)
                if (d.amount != null) put("amount", d.amount) else put("quantity", d.quantity)
                put("timeInForce", d.timeInForce)
                d.limitPrice?.let { put("limitPrice", it) }
                d.stopPrice?.let { put("stopPrice", it) }
            }
        return api.decode(api.post("/v1/orders", body).body, OrderResult.serializer()).order
    }

    suspend fun cancelOrder(id: String) {
        api.post("/v1/orders/${seg(id)}/cancel", buildJsonObject { put("reason", "Cancelled by owner") })
    }

    suspend fun usdCad(): FxRate? = runCatching { api.get("/v1/market-data/fx/USD/CAD", FxRate.serializer()) }.getOrNull()

    // ----------------------------------------------------------------- strategies

    fun strategies(): Flow<Resource<List<Strategy>>> = cached("strategies", ListSerializer(Strategy.serializer())) { api.get("/v1/strategies").body }

    fun strategy(id: String): Flow<Resource<StrategyDetail>> = cached("strategy:$id", StrategyDetail.serializer()) { api.get("/v1/strategies/${seg(id)}").body }

    suspend fun importStrategy(json: String): StrategyResult {
        val content = SfJson.parseToJsonElement(StrategyText.extract(json))
        val notes = StrategyText.notes(json)
        return api.decode(
            api
                .post(
                    "/v1/strategies",
                    buildJsonObject {
                        put("content", content)
                        notes?.let { put("notes", it) }
                    },
                ).body,
            StrategyResult.serializer(),
        )
    }

    /** The built-in trading plans (D-049). */
    suspend fun library(): List<app.strategyforge.android.core.model.LibraryPlan> =
        api.get(
            "/v1/library",
            ListSerializer(
                app.strategyforge.android.core.model.LibraryPlan
                    .serializer(),
            ),
        )

    /** Adds a built-in plan as a new strategy, ready to backtest or put in a slot. */
    suspend fun addLibraryPlan(id: String): StrategyResult = api.decode(api.post("/v1/library/${seg(id)}/add").body, StrategyResult.serializer())

    /** Changes a trading plan's conflict and capital policies and open-risk cap; this creates a new version (D-045). */
    suspend fun setPlanRules(
        id: String,
        conflictPolicy: String,
        capitalPolicy: String,
        maximumOpenRiskPercent: String?,
    ): StrategyResult =
        api.decode(
            api
                .post(
                    "/v1/strategies/${seg(id)}/plan-rules",
                    buildJsonObject {
                        put("conflictPolicy", conflictPolicy)
                        put("capitalPolicy", capitalPolicy)
                        maximumOpenRiskPercent?.takeIf { it.isNotBlank() }?.let { put("maximumOpenRiskPercent", it) }
                    },
                ).body,
            StrategyResult.serializer(),
        )

    suspend fun revalidate(id: String): StrategyResult = api.decode(api.post("/v1/strategies/${seg(id)}/validate").body, StrategyResult.serializer())

    suspend fun backtests(strategyId: String): List<Backtest> = api.decode(api.get("/v1/backtests?strategyId=${q(strategyId)}").body, ListSerializer(Backtest.serializer()))

    suspend fun runBacktest(
        strategyId: String,
        from: String,
        to: String,
        startingCapital: String,
    ): Backtest =
        api.decode(
            api
                .post(
                    "/v1/backtests",
                    buildJsonObject {
                        put("strategyId", strategyId)
                        put("from", from)
                        put("to", to)
                        put("startingCapital", startingCapital)
                    },
                ).body,
            Backtest.serializer(),
        )

    suspend fun disclosure(): Disclosure = api.get("/v1/autonomy/disclosure", Disclosure.serializer())

    /**
     * Activates a strategy in a slot. Each slot trades its own portfolio (D-079): [portfolioId] only
     * fills a slot that has none and is not used by another slot; otherwise the slot's portfolio is
     * used, or a new one is made with [startingCash] (and simulated shorting when [shorting]).
     */
    suspend fun activate(
        strategyId: String,
        portfolioId: String?,
        allocationPercent: String,
        autonomous: Boolean,
        disclosureVersion: String?,
        positions: String? = null,
        slot: Int? = null,
        startingCash: String? = null,
        shorting: Boolean = false,
    ): Activation {
        val body =
            buildJsonObject {
                portfolioId?.let { put("portfolioId", it) }
                startingCash?.let { put("startingCash", it) }
                if (shorting) put("shorting", true)
                // The slot of its asset class (D-051); without one, the strategy keeps its slot or takes the first free one.
                slot?.let { put("slot", it.toString()) }
                put("allocationPercent", allocationPercent)
                put("mode", if (autonomous) "AUTONOMOUS" else "RECOMMENDATION")
                // Replacing the active strategy of the same asset class: KEEP or CLOSE its positions (D-035).
                positions?.let { put("positions", it) }
                if (autonomous) {
                    put("disclosureAccepted", disclosureVersion != null)
                    disclosureVersion?.let { put("disclosureVersion", it) }
                }
            }
        return api.decode(api.post("/v1/strategies/${seg(strategyId)}/activate", body).body, Activation.serializer())
    }

    /** Recent candles for [symbol] with simulated fills as markers, optionally only one portfolio's or strategy's (D-038). */
    suspend fun candles(
        symbol: String,
        timeframe: String,
        bars: Int = 120,
        portfolioId: String? = null,
        strategyId: String? = null,
    ): CandleChart =
        api.decode(
            api
                .get(
                    "/v1/charts/candles?symbol=${q(symbol)}&timeframe=${q(timeframe)}&bars=$bars" +
                        (portfolioId?.let { "&portfolioId=${q(it)}" } ?: "") +
                        (strategyId?.let { "&strategyId=${q(it)}" } ?: ""),
                ).body,
            CandleChart.serializer(),
        )

    /** One holding's value, cost and trades in a portfolio over [range] (D-080). */
    suspend fun holding(
        portfolioId: String,
        symbol: String,
        range: String,
    ): app.strategyforge.android.core.model.HoldingChart =
        api.decode(
            api.get("/v1/portfolios/${seg(portfolioId)}/holding?symbol=${q(symbol)}&range=${q(range)}").body,
            app.strategyforge.android.core.model.HoldingChart
                .serializer(),
        )

    /** A portfolio's equity curve for 1D, 1W, 1M, 3M or ALL (D-038). */
    suspend fun equityChart(
        portfolioId: String,
        range: String,
    ): EquityChart = api.decode(api.get("/v1/charts/equity/${seg(portfolioId)}?range=${q(range)}").body, EquityChart.serializer())

    suspend fun scorecards(assetClass: String? = null): List<Scorecard> = api.decode(api.get("/v1/scorecards" + (assetClass?.let { "?assetClass=${q(it)}" } ?: "")).body, ListSerializer(Scorecard.serializer()))

    suspend fun scorecard(strategyId: String): Scorecard = api.decode(api.get("/v1/strategies/${seg(strategyId)}/scorecard").body, Scorecard.serializer())

    /** Starts a research conversation that proposes a strategy combining the best of the saved ones (D-037). */
    suspend fun buildBetterStrategy(
        assetClass: String,
        providerId: String? = null,
    ): ResearchDetail =
        api.decode(
            api
                .post(
                    "/v1/scorecards/combine",
                    buildJsonObject {
                        put("assetClass", assetClass)
                        providerId?.let { put("providerId", it) }
                    },
                ).body,
            ResearchDetail.serializer(),
        )

    // ------------------------------------------------------------------ TSX portfolio plans (D-055)

    suspend fun tsxCatalog(): app.strategyforge.android.core.model.TsxCatalog =
        api.get(
            "/v1/tsx/plans",
            app.strategyforge.android.core.model.TsxCatalog
                .serializer(),
        )

    suspend fun tsxData(): app.strategyforge.android.core.model.TsxDataStatus =
        api.get(
            "/v1/tsx/data",
            app.strategyforge.android.core.model.TsxDataStatus
                .serializer(),
        )

    /** Starts downloading new TSX daily history in the background. */
    suspend fun refreshTsxData(): app.strategyforge.android.core.model.TsxRefresh =
        api.decode(
            api.post("/v1/tsx/data/refresh").body,
            app.strategyforge.android.core.model.TsxRefresh
                .serializer(),
        )

    suspend fun tsxRuns(): List<app.strategyforge.android.core.model.TsxRun> =
        api.get(
            "/v1/tsx/runs",
            ListSerializer(
                app.strategyforge.android.core.model.TsxRun
                    .serializer(),
            ),
        )

    suspend fun tsxRun(id: String): app.strategyforge.android.core.model.TsxRun =
        api.get(
            "/v1/tsx/runs/${seg(id)}",
            app.strategyforge.android.core.model.TsxRun
                .serializer(),
        )

    /** Starts a TSX plan in a TSX slot (null picks the first free one). */
    suspend fun startTsxRun(
        planId: String,
        slot: Int?,
        startingCash: String,
        drip: Boolean,
        autonomous: Boolean,
    ): app.strategyforge.android.core.model.TsxRun =
        api.decode(
            api
                .post(
                    "/v1/tsx/runs",
                    buildJsonObject {
                        put("planId", planId)
                        slot?.let { put("slot", it) }
                        put("startingCash", startingCash)
                        put("drip", drip)
                        put("mode", if (autonomous) "AUTONOMOUS" else "NOTIFY")
                    },
                ).body,
            app.strategyforge.android.core.model.TsxRun
                .serializer(),
        )

    /** action is approve, decline or stop. */
    suspend fun tsxRunAction(
        id: String,
        action: String,
    ): app.strategyforge.android.core.model.TsxRun =
        api.decode(
            api.post("/v1/tsx/runs/${seg(id)}/${seg(action)}").body,
            app.strategyforge.android.core.model.TsxRun
                .serializer(),
        )

    suspend fun startTsxBacktest(
        planId: String,
        from: String?,
        startingCash: String,
    ): app.strategyforge.android.core.model.TsxBacktest =
        api.decode(
            api
                .post(
                    "/v1/tsx/plans/${seg(planId)}/backtest",
                    buildJsonObject {
                        from?.let { put("from", it) }
                        put("startingCash", startingCash)
                    },
                ).body,
            app.strategyforge.android.core.model.TsxBacktest
                .serializer(),
        )

    suspend fun tsxBacktest(id: String): app.strategyforge.android.core.model.TsxBacktest =
        api.get(
            "/v1/tsx/backtests/${seg(id)}",
            app.strategyforge.android.core.model.TsxBacktest
                .serializer(),
        )

    /** The crypto and stock strategy slots (D-035). */
    suspend fun slots(): List<Slot> = api.get("/v1/slots", ListSerializer(Slot.serializer()))

    /** Stock history still downloading for a waiting backtest; the backtest runs again by itself when it is in (D-081). */
    suspend fun historyDownload(strategyId: String): app.strategyforge.android.core.model.HistoryDownload =
        api.get(
            "/v1/strategies/${seg(strategyId)}/history-download",
            app.strategyforge.android.core.model.HistoryDownload
                .serializer(),
        )

    /** Positions in a running strategy's symbols and portfolio that it does not manage, e.g. bought by hand (D-075). */
    suspend fun outsidePositions(strategyId: String): List<app.strategyforge.android.core.model.SlotHolding> =
        api.get(
            "/v1/strategies/${seg(strategyId)}/outside-positions",
            ListSerializer(
                app.strategyforge.android.core.model.SlotHolding
                    .serializer(),
            ),
        )

    /** Hands those positions to the strategy, which then manages (and may sell) them (D-075). */
    suspend fun adoptPositions(strategyId: String): List<app.strategyforge.android.core.model.SlotHolding> =
        api.decode(
            api.post("/v1/strategies/${seg(strategyId)}/adopt", buildJsonObject { }).body,
            ListSerializer(
                app.strategyforge.android.core.model.SlotHolding
                    .serializer(),
            ),
        )

    /** Restarts a paused strategy as it last ran: same portfolio, share, mode and slot (D-072). */
    suspend fun resume(strategyId: String): Activation = api.decode(api.post("/v1/strategies/${seg(strategyId)}/resume", buildJsonObject { }).body, Activation.serializer())

    suspend fun deactivate(strategyId: String) {
        api.post("/v1/strategies/${seg(strategyId)}/deactivate", buildJsonObject { put("reason", "Paused by owner") })
    }

    // ----------------------------------------------------------------- recommendations

    fun recommendations(status: String?): Flow<Resource<Page<Recommendation>>> =
        cached("recommendations:${status ?: "all"}", Page.serializer(Recommendation.serializer())) {
            api.get("/v1/recommendations?limit=100" + (status?.let { "&status=${q(it)}" } ?: "")).body
        }

    /** Always fresh from the network: the detail issues the single-use action token (FR-063). */
    suspend fun recommendation(id: String): RecommendationDetail = api.get("/v1/recommendations/${seg(id)}", RecommendationDetail.serializer())

    suspend fun accept(
        id: String,
        actionToken: String,
        quantity: String?,
        limitPrice: String?,
        idempotencyKey: String,
    ): DecisionResult {
        val body =
            buildJsonObject {
                put("actionToken", actionToken)
                if (quantity != null || limitPrice != null) {
                    put(
                        "modification",
                        buildJsonObject {
                            quantity?.let { put("quantity", it) }
                            limitPrice?.let { put("limitPrice", it) }
                        },
                    )
                }
            }
        return api.decode(api.post("/v1/recommendations/${seg(id)}/accept", body, idempotencyKey).body, DecisionResult.serializer())
    }

    suspend fun decline(
        id: String,
        reason: String?,
    ): Recommendation = api.decode(api.post("/v1/recommendations/${seg(id)}/decline", buildJsonObject { reason?.let { put("reason", it) } }).body, Recommendation.serializer())

    suspend fun snooze(
        id: String,
        minutes: Int,
    ): Recommendation = api.decode(api.post("/v1/recommendations/${seg(id)}/snooze", buildJsonObject { put("minutes", minutes) }).body, Recommendation.serializer())

    suspend fun pauseFromRecommendation(id: String): Recommendation = api.decode(api.post("/v1/recommendations/${seg(id)}/pause-strategy").body, Recommendation.serializer())

    // ----------------------------------------------------------------- inbox

    fun notifications(): Flow<Resource<Page<Notification>>> = cached("notifications", Page.serializer(Notification.serializer())) { api.get("/v1/notifications?limit=100").body }

    suspend fun notification(id: String): Notification = api.get("/v1/notifications/${seg(id)}", Notification.serializer())

    suspend fun markRead(id: String) {
        api.post("/v1/notifications/${seg(id)}/read")
    }

    suspend fun markAllRead() {
        api.post("/v1/notifications/read-all")
    }

    // ----------------------------------------------------------------- emergency (never cached)

    suspend fun emergency(): EmergencyState = api.get("/v1/emergency", EmergencyState.serializer())

    suspend fun pauseAll(enabled: Boolean): EmergencyResult = emergencyAction("pause-all", buildJsonObject { put("enabled", enabled) })

    suspend fun preventNewPositions(enabled: Boolean): EmergencyResult = emergencyAction("prevent-new-positions", buildJsonObject { put("enabled", enabled) })

    suspend fun cancelPendingOrders(): EmergencyResult = emergencyAction("cancel-pending-orders", buildJsonObject { put("reason", "Owner emergency control") })

    suspend fun disableAutonomous(): EmergencyResult = emergencyAction("disable-autonomous", buildJsonObject { put("reason", "Owner emergency control") })

    suspend fun closeAllSimulatedPositions(confirmation: String): EmergencyResult = emergencyAction("close-all-simulated-positions", buildJsonObject { put("confirmation", confirmation) })

    private suspend fun emergencyAction(
        path: String,
        body: JsonObject,
    ): EmergencyResult = api.decode(api.post("/v1/emergency/$path", body).body, EmergencyResult.serializer())

    // ----------------------------------------------------------------- settings, providers, research

    fun settings(): Flow<Resource<Settings>> = cached("settings", Settings.serializer()) { api.get("/v1/settings").body }

    suspend fun updateSettings(
        current: Settings,
        timezone: String,
        displayCurrency: String,
        showCad: Boolean,
        theme: String,
    ): Settings {
        val body =
            buildJsonObject {
                put("timezone", timezone)
                put("displayCurrency", displayCurrency)
                put("showCadEquivalent", showCad)
                put("theme", theme)
                put("notifications", current.notifications)
                put("privacy", current.privacy)
                put("portfolioDefaults", current.portfolioDefaults)
            }
        return api.decode(api.put("/v1/settings", body, ifMatch = "\"${current.version}\"").body, Settings.serializer())
    }

    fun providers(): Flow<Resource<List<Provider>>> = cached("providers", ListSerializer(Provider.serializer())) { api.get("/v1/providers").body }

    suspend fun testProvider(id: String): Provider = api.decode(api.post("/v1/providers/${seg(id)}/test").body, Provider.serializer())

    suspend fun providerTypes(): List<ProviderType> = api.get("/v1/providers/types", ListSerializer(ProviderType.serializer()))

    /** Adds an AI provider; the key goes straight to the phone's secure key store (D-030). */
    suspend fun createProvider(
        providerType: String,
        displayName: String,
        settings: Map<String, String>,
        key: String?,
    ): Provider =
        api.decode(
            api
                .post(
                    "/v1/providers",
                    buildJsonObject {
                        put("providerType", providerType)
                        put("displayName", displayName)
                        put("settings", JsonObject(settings.mapValues { JsonPrimitive(it.value) }))
                        key?.takeIf { it.isNotBlank() }?.let { put("credential", it.trim()) }
                    },
                ).body,
            Provider.serializer(),
        )

    suspend fun updateProvider(
        id: String,
        displayName: String,
        settings: Map<String, String>,
    ): Provider =
        api.decode(
            api
                .put(
                    "/v1/providers/${seg(id)}",
                    buildJsonObject {
                        put("displayName", displayName)
                        put("settings", JsonObject(settings.mapValues { JsonPrimitive(it.value) }))
                    },
                ).body,
            Provider.serializer(),
        )

    /** Replaces (or with null removes) a provider key; needs a recent device unlock. */
    suspend fun setProviderKey(
        id: String,
        key: String?,
    ): Provider =
        api.decode(
            api.put("/v1/providers/${seg(id)}/credential", buildJsonObject { put("credential", key?.trim()?.takeIf { it.isNotEmpty() }?.let { JsonPrimitive(it) } ?: JsonNull) }).body,
            Provider.serializer(),
        )

    suspend fun setProviderActive(
        id: String,
        active: Boolean,
    ): Provider = api.decode(api.post("/v1/providers/${seg(id)}/activate", buildJsonObject { put("active", active) }).body, Provider.serializer())

    // ----------------------------------------------------------------- on-device engine (D-027)

    suspend fun runtime(): RuntimeState = api.get("/v1/runtime", RuntimeState.serializer())

    suspend fun setMarketMode(mode: String): RuntimeState = api.decode(api.put("/v1/runtime", buildJsonObject { put("marketMode", mode) }).body, RuntimeState.serializer())

    suspend fun stockData(): StockData = api.get("/v1/market-data/stocks", StockData.serializer())

    /** Stores (or with null removes) the Twelve Data key; needs a recent device unlock. */
    suspend fun setStockKey(key: String?): StockData =
        api.decode(
            api.put("/v1/market-data/stocks/key", buildJsonObject { put("key", key?.trim()?.takeIf { it.isNotEmpty() }?.let { JsonPrimitive(it) } ?: JsonNull) }).body,
            StockData.serializer(),
        )

    /** The global risk limits and each running plan's limits (D-063). */
    suspend fun riskLimits(): app.strategyforge.android.core.model.RiskLimitsInfo =
        api.get(
            "/v1/risk/limits",
            app.strategyforge.android.core.model.RiskLimitsInfo
                .serializer(),
        )

    /** Changes the global defaults; loosening one needs a recent device unlock. Blank values are left unchanged. */
    suspend fun setGlobalLimits(values: Map<String, String>): app.strategyforge.android.core.model.RiskLimitsInfo =
        api.decode(
            api
                .put(
                    "/v1/risk/limits/global",
                    buildJsonObject {
                        values.filterValues { it.isNotBlank() }.forEach { (k, v) ->
                            if (k == "maxOpenPositions") v.trim().toIntOrNull()?.let { put(k, it) } else put(k, v.trim())
                        }
                    },
                ).body,
            app.strategyforge.android.core.model.RiskLimitsInfo
                .serializer(),
        )

    /** Symbols matching what the owner typed: known instruments first, then US stocks and ETFs that can be added (D-065). */
    suspend fun searchInstruments(
        query: String,
        assetClass: String? = null,
    ): List<app.strategyforge.android.core.model.InstrumentHit> =
        api.get(
            "/v1/instruments?q=${q(query)}" + (assetClass?.let { "&assetClass=$it" } ?: ""),
            ListSerializer(
                app.strategyforge.android.core.model.InstrumentHit
                    .serializer(),
            ),
        )

    /** Adds a US stock or ETF after the stock data source confirms it; a known symbol is returned as is. */
    suspend fun addInstrument(symbol: String): app.strategyforge.android.core.model.InstrumentHit =
        api.decode(
            api.post("/v1/instruments", buildJsonObject { put("symbol", symbol) }).body,
            app.strategyforge.android.core.model.InstrumentHit
                .serializer(),
        )

    suspend fun instrumentInfo(
        symbol: String,
        range: String,
        refresh: Boolean = false,
    ): app.strategyforge.android.core.model.InstrumentInfo =
        api.get(
            "/v1/instruments/${q(symbol)}?range=$range" + (if (refresh) "&refresh=true" else ""),
            app.strategyforge.android.core.model.InstrumentInfo
                .serializer(),
        )

    /** The live price streams and their state (D-056). */
    suspend fun streams(): app.strategyforge.android.core.model.StreamsInfo =
        api.get(
            "/v1/market-data/streams",
            app.strategyforge.android.core.model.StreamsInfo
                .serializer(),
        )

    suspend fun testStockData(): StockData = api.decode(api.post("/v1/market-data/stocks/test").body, StockData.serializer())

    /** Whether the phone can reach Coinbase now and how fresh the last BTC price is (D-074). */
    suspend fun testCryptoData(): FuturesTest = api.decode(api.post("/v1/market-data/crypto/test").body, FuturesTest.serializer())

    suspend fun testFuturesData(): FuturesTest = api.decode(api.post("/v1/market-data/futures/test").body, FuturesTest.serializer())

    suspend fun setDemoSpeed(minutesPerTick: Int): RuntimeState = api.decode(api.put("/v1/runtime", buildJsonObject { put("demoStepMinutes", minutesPerTick) }).body, RuntimeState.serializer())

    fun research(): Flow<Resource<List<ResearchSession>>> = cached("research", ListSerializer(ResearchSession.serializer())) { api.get("/v1/research").body }

    suspend fun researchDetail(id: String): ResearchDetail = api.get("/v1/research/${seg(id)}", ResearchDetail.serializer())

    suspend fun createResearch(body: JsonObject): ResearchSession = api.decode(api.post("/v1/research", body).body, ResearchSession.serializer())

    /** Starts research as a conversation: one message, for crypto or stocks (D-034). */
    suspend fun startConversation(
        message: String,
        assetClass: String,
        providerId: String? = null,
    ): ResearchDetail =
        api.decode(
            api
                .post(
                    "/v1/research/conversations",
                    buildJsonObject {
                        put("message", message)
                        put("assetClass", assetClass)
                        providerId?.let { put("providerId", it) }
                    },
                ).body,
            ResearchDetail.serializer(),
        )

    /** Research done elsewhere, pasted in whole; the app digests and compiles it (D-041). */
    suspend fun importResearch(
        text: String,
        assetClass: String,
    ): ResearchDetail =
        api.decode(
            api
                .post(
                    "/v1/research/imports",
                    buildJsonObject {
                        put("text", text)
                        put("assetClass", assetClass)
                    },
                ).body,
            ResearchDetail.serializer(),
        )

    /** Instructions to paste into an AI chat of the owner's own, which replies with a strategy file (D-041). */
    suspend fun authoringPrompt(assetClass: String): String =
        api
            .get("/v1/research/authoring-prompt?assetClass=${q(assetClass)}")
            .body.jsonObject["prompt"]!!
            .jsonPrimitive.content

    /** The longest research message the AI budget allows (D-040). */
    suspend fun researchMessageLimit(): Int =
        api
            .get("/v1/research/limits")
            .body.jsonObject["maxMessageChars"]!!
            .jsonPrimitive.int

    suspend fun sendResearchMessage(
        id: String,
        message: String,
    ): ResearchDetail = api.decode(api.post("/v1/research/${seg(id)}/messages", buildJsonObject { put("message", message) }).body, ResearchDetail.serializer())

    suspend fun runResearch(id: String): ResearchDetail = api.decode(api.post("/v1/research/${seg(id)}/run").body, ResearchDetail.serializer())

    suspend fun reviewResearch(
        id: String,
        approve: Boolean,
        note: String?,
    ): ResearchDetail =
        api.decode(
            api
                .post(
                    "/v1/research/${seg(id)}/review",
                    buildJsonObject {
                        put("decision", if (approve) "APPROVE" else "REJECT")
                        note?.let { put("note", it) }
                    },
                ).body,
            ResearchDetail.serializer(),
        )

    suspend fun compileResearch(id: String): ResearchDetail = api.decode(api.post("/v1/research/${seg(id)}/compile").body, ResearchDetail.serializer())

    // ----------------------------------------------------------------- devices and push

    suspend fun pushConfig(): PushConfig = api.get("/v1/devices/push-config", PushConfig.serializer())

    suspend fun registerDevice(name: String): Device =
        api.decode(
            api
                .post(
                    "/v1/devices",
                    buildJsonObject {
                        put("name", name)
                        put("platform", "ANDROID")
                    },
                ).body,
            Device.serializer(),
        )

    suspend fun updatePushToken(
        deviceId: String,
        token: String?,
    ) {
        api.put(
            "/v1/devices/${seg(deviceId)}/push",
            buildJsonObject {
                put("pushToken", token?.let { JsonPrimitive(it) } ?: JsonNull)
                put("pushEnabled", token != null)
            },
        )
    }

    // ----------------------------------------------------------------- helpers

    // ----------------------------------------------------------------- account security (FR-002)

    suspend fun sessions(): List<SessionInfo> = api.get("/v1/sessions", ListSerializer(SessionInfo.serializer()))

    suspend fun revokeSession(id: String) {
        api.delete("/v1/sessions/${seg(id)}")
    }

    suspend fun revokeOtherSessions(): Int = api.decode(api.post("/v1/sessions/revoke-others").body, CountResult.serializer()).count

    suspend fun devices(): List<Device> = api.get("/v1/devices", ListSerializer(Device.serializer()))

    suspend fun revokeDevice(id: String) {
        api.delete("/v1/devices/${seg(id)}")
    }

    suspend fun beginTotpSetup(): TotpSetup = api.decode(api.post("/v1/auth/totp/setup").body, TotpSetup.serializer())

    suspend fun confirmTotp(code: String) {
        api.post("/v1/auth/totp/confirm", buildJsonObject { put("code", code) })
    }

    suspend fun disableTotp(code: String) {
        api.post("/v1/auth/totp/disable", buildJsonObject { put("code", code) })
    }

    suspend fun regenerateRecoveryCodes(): RecoveryCodes = api.decode(api.post("/v1/auth/recovery-codes/regenerate").body, RecoveryCodes.serializer())

    suspend fun changePassword(
        current: String,
        new: String,
    ) {
        api.post(
            "/v1/auth/password",
            buildJsonObject {
                put("currentPassword", current)
                put("newPassword", new)
            },
        )
    }

    // ----------------------------------------------------------------- AI budget (FR-037)

    suspend fun aiBudget(): AiBudget = api.get("/v1/research/budget", AiBudget.serializer())

    /** Optimistic concurrency: a budget changed elsewhere is rejected rather than overwritten. */
    suspend fun updateAiBudget(
        current: AiBudget,
        form: BudgetForm,
    ): AiBudget =
        api.decode(
            api
                .put(
                    "/v1/research/budget",
                    buildJsonObject {
                        put("monthlyCostLimitUsd", form.monthlyCostLimitUsd.toPlainString())
                        put("dailyRequestLimit", form.dailyRequestLimit)
                        put("maxOutputTokens", form.maxOutputTokens)
                        put("maxInputChars", form.maxInputChars)
                    },
                    ifMatch = "\"${current.version}\"",
                ).body,
            AiBudget.serializer(),
        )

    // ----------------------------------------------------------------- backups and exports (FR-105, FR-112)

    suspend fun backups(): List<BackupFile> = api.decode(api.get("/v1/backups").body.jsonObject["items"] ?: JsonArray(emptyList()), ListSerializer(BackupFile.serializer()))

    /** The daily backup to Downloads and its last outcome (D-069). */
    suspend fun autoBackup(): app.strategyforge.android.core.model.AutoBackupInfo =
        api.get(
            "/v1/backups/auto",
            app.strategyforge.android.core.model.AutoBackupInfo
                .serializer(),
        )

    suspend fun setAutoBackup(enabled: Boolean): app.strategyforge.android.core.model.AutoBackupInfo =
        api.decode(
            api.put("/v1/backups/auto", buildJsonObject { put("enabled", enabled.toString()) }).body,
            app.strategyforge.android.core.model.AutoBackupInfo
                .serializer(),
        )

    /** Backs up now and copies the file to Downloads. */
    suspend fun runAutoBackup(): app.strategyforge.android.core.model.AutoBackupInfo =
        api.decode(
            api.post("/v1/backups/auto/run").body,
            app.strategyforge.android.core.model.AutoBackupInfo
                .serializer(),
        )

    suspend fun createBackup(): BackupResult = api.decode(api.post("/v1/backups").body, BackupResult.serializer())

    suspend fun verifyBackup(name: String): BackupVerification {
        require(name.matches(BACKUP_NAME)) { "Invalid backup name" }
        return api.decode(api.post("/v1/backups/$name/verify").body, BackupVerification.serializer())
    }

    /** Replaces all data with the backup; needs a recent device unlock and saves a safety backup first. */
    suspend fun restoreBackup(name: String): RestoreResult {
        require(name.matches(BACKUP_NAME)) { "Invalid backup name" }
        return api.decode(api.post("/v1/backups/$name/restore").body, RestoreResult.serializer())
    }

    suspend fun export(request: ExportRequest): Download = api.download(request.path)

    suspend fun clearCache() = cache.clear()

    private fun <T> cached(
        key: String,
        serializer: KSerializer<T>,
        fetch: suspend () -> JsonElement,
    ): Flow<Resource<T>> = cache.load(key, serializer, fetch)

    private fun seg(s: String): String {
        require(s.matches(SAFE_SEGMENT)) { "Invalid identifier" }
        return s
    }

    private fun q(s: String): String = URLEncoder.encode(s, StandardCharsets.UTF_8)

    companion object {
        private val SAFE_SEGMENT = Regex("^[A-Za-z0-9-]{1,64}$")
        private val BACKUP_NAME = Regex("^strategyforge-[0-9]{8}-[0-9]{6}-[a-z0-9]{1,8}\\.sfbk$")

        /** Maps an error to owner-facing text; backend problem details are already user-safe. */
        fun message(e: Throwable): String =
            when (e) {
                is ApiError.Http -> e.detail ?: e.title ?: "Request failed (HTTP ${e.status})"
                is ApiError -> e.message ?: "Request failed"
                is IllegalArgumentException -> e.message ?: "Invalid input"
                // error("...") in the app carries a sentence meant for the owner (for example why a backup could not be saved).
                is IllegalStateException -> e.message ?: "Unexpected error"
                is OutOfMemoryError -> "The phone ran out of memory for this; close other apps and try again"
                else -> "Unexpected error"
            }
    }
}

/**
 * A strategy file pasted from an AI chat (D-041): the JSON inside a ```json fence if there is one,
 * else from the first "{" to the last "}", so surrounding explanation is ignored. The engine still
 * validates everything; this only finds the object.
 */
object StrategyText {
    private val fence = Regex("```(?:json|JSON)?\\s*\\n(.*?)\\n?```", RegexOption.DOT_MATCHES_ALL)

    fun extract(text: String): String {
        fence
            .findAll(text)
            .map { it.groupValues[1].trim() }
            .firstOrNull { it.startsWith("{") }
            ?.let { return it }
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        return if (start >= 0 && end > start) text.substring(start, end + 1) else text.trim()
    }

    /**
     * Everything in the reply except the strategy itself (D-043): the AI's rule readback, the points it
     * researched further and anything it could not find. Null when there is nothing else.
     */
    fun notes(text: String): String? {
        val block =
            fence
                .findAll(text)
                .firstOrNull { it.groupValues[1].trim().startsWith("{") }
        val rest =
            if (block != null) {
                text.removeRange(block.range)
            } else {
                val start = text.indexOf('{')
                val end = text.lastIndexOf('}')
                if (start >= 0 && end > start) text.removeRange(start, end + 1) else ""
            }
        return rest.trim().takeIf { it.isNotBlank() }
    }
}
