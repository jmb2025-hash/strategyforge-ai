# Strategy research, December 2026: BTC, TSX and US stocks

What this research asked:

- Which performance patterns repeated in BTC, the TSX and US stocks over the last five years (2022 to 2026)?
- Do the same patterns show up in the ten years before (2012 to 2021)?
- Which strategies built on them earn significantly more than simply holding, after costs?

Five new built-in plans came out of it (decision D-084). They needed four new features in the strategy language: ROC, CALENDAR, LEVEL from a number, and universe ranking.

## 1. How the research was done

- **Data.** Daily history from Yahoo Finance (split- and dividend-adjusted), 2011 to December 29, 2026, for 272 series:
  - US index and sector ETFs, plus the 31 large US companies the app ships with;
  - 173 TSX listings and the main Canadian ETFs;
  - the VIX and VIX3M, US 3-month and 10-year yields, the US dollar index, oil and gold futures;
  - BTC (Bitstamp, from 2011) and ETH.
  - Macro and event data: 132 FOMC decision dates, Bank of Canada rate decisions (BoC Valet API), US CPI and the Fed funds rate.
- **Two periods.** Every effect was measured separately on:
  - the last five years, 2022 to 2026 ("recent");
  - the ten years before, 2012 to 2021 ("earlier"; BTC 2014 to 2021).
  - An effect counts only if it points the same way in both.
- **Strategy rules were chosen on the earlier years only.** The recent five years were then a true unseen test.
- **Costs per side:** crypto 0.12%, US stocks 0.05%, TSX 0.10%. Every signal is decided at a daily close and filled at the next day's open.
- **Final check in the app's own engine.** The final strategies were replayed in the app's backtest engine on CI, with the app's default costs (0.1% stock spread, 0.2% crypto spread, 2 bps slippage). Those engine numbers appear in the app and in the table in section 3.
- **Survivorship bias.** The 31 large caps are today's leaders. Any stock strategy run on them looks better in the earlier years than it would have in real time. The comparison that matters is against the same 31 stocks held equally, not against SPY.

## 2. What repeats and what does not

### Held in both periods

| Finding | 2012-2021 | 2022-2026 |
|---|---|---|
| **BTC time-series momentum**: BTC's average next-30-day return, split by whether it rose over the past 30 days | +18.6% after a 30-day rise vs +4.7% otherwise | +2.8% vs -0.1% |
| **BTC trend**: same split by whether BTC is above its 100-day average | +15.5% above vs +8.7% below | +2.4% vs +0.5% |
| **BTC is best when BTC and QQQ (the Nasdaq) are both in uptrends** | +15.7% vs +4.4% when both are down | +2.5% vs -1.3% |
| **BTC moves more with tech stocks than before**: 90-day correlation between BTC and QQQ | 0.0 to 0.1 before 2020 | 0.2 to 0.6 |
| **Fear is followed by gains**: SPY's average next-21-day return when the VIX is at 30 or higher | +5.6% (vs about +1% on a typical day) | +5.5% |
| **VIX backwardation** (VIX above VIX3M, short-term panic) | SPY +3.4% next 21 days vs +1.1% otherwise | +4.2% vs +0.8% |
| **September is the weakest month** (SPY average) | -0.2% | -1.7% |
| **November is the strongest month** (SPY average) | +2.9% | +3.6% |
| **High inflation hurts**: SPY's next-63-day return when CPI inflation is above 3% | +2.3% vs +3.8% otherwise | +2.7% vs +4.4% |
| **Rising short-term rates hurt** (3-month rate up 0.5 points or more in 6 months) | SPY +3.4% vs +3.7% | +2.2% vs +3.9% |
| **Buying a -2% day in an uptrend**: SPY's average next 5 days | +1.14% | +1.53% |
| **Momentum among US large caps**: monthly return of the top 8 by 12-month gain vs the average | +2.85% vs +2.10% | +2.30% vs +1.52% |
| **Momentum among TSX stocks**: monthly return of the top 15 of 116 by 12-month gain vs the average | +2.04% vs +1.31% | +1.45% vs +1.12% |
| **News gap-ups** (open 4%+ above the prior close on twice the normal volume, held into the close): next-20-day return vs SPY | +1.7% | +0.8% (weaker) |
| **Bank of Canada cuts**: XIU over the next 3 months | 10 of 14 cuts since 2015 were followed by gains (both periods counted together) | |

### Did not hold up, so not used

| Idea | Why it was rejected |
|---|---|
| FOMC pre-announcement drift | It was strong in 2012-2021: SPY +0.19% on the day before and day of a decision, t 3.0, also seen on the TSX. It has disappeared since 2022 (+0.04%). |
| Day-of-week effects | Tuesday was best in 2012-2021, Monday in 2022-2026. Neither is stable. |
| BTC month-of-year effects and the halving cycle | Nine years is too few observations, and the patterns flipped. September was BTC's worst month before 2022 and among its best since. |
| Buying BTC after crashes of 8% or more | Worked before 2022 (+4.3% next 5 days). It has not worked since (-0.2%). |
| Sector ETF momentum (9 SPDRs) | No edge in either period. |
| Rotating between asset classes or sectors (SPY, QQQ, EFA, EEM, TLT, GLD) | Lost to simply holding SPY in both periods. |
| Oil trend leading to energy stocks (XEG) | No edge. |
| Yield-curve inversion as a timing signal | Stocks did fine during the 2022-2024 inversion. |
| Index 12-month momentum and 200-day trend for SPY/QQQ timing | Indexes actually did better below their 200-day average in both periods, because rebounds are strong. Trend rules help by avoiding deep drops, not by adding return. |
| Sell in May | Opposite results in the two periods. |

## 3. The five new built-in plans

Results from this app's own backtest engine:

- $10,000 start for each period, with the app's default costs.
- **Return / worst drop.**
- "Unseen" means 2022 to 2026. Those years were never used to choose the rules.

| Plan | 2012-2021, rules chosen here (crypto 2014/2018-2021) | 2022-2026 unseen | Holding instead, 2022-2026 | Trades 2022-2026 |
|---|---|---|---|---|
| **Bitcoin momentum trend** | +10,010% / 50.3% | **+278%** / 26.0% | BTC: +2% / 67% | 39 |
| **Ethereum momentum trend** | +1,096% / 50.0% | **+74%** / 38.9% | ETH: -58% / 74% | 49 |
| **Large-cap momentum leaders** | +2,975% / 36.6% | **+216%** / 30.3% | 31 stocks equally: +110% / 28% | 156 |
| **Large-cap news gap momentum** | +265% / 26.4% | **+85%** / 16.2% | SPY: +65% / 24% | 68 |
| **Nasdaq 100 trend band** | +356% / 24.2% | **+61%** / 15.6% | QQQ: +73% / 35% | 5 |

For reference, holding SPY made +65% in 2022-2026 with a 24% worst drop.

### Bitcoin momentum trend and Ethereum momentum trend

- **Rule:** hold the coin while the daily close is above its 100-day average and above the close 30 days ago. Sell when either condition fails.
- **Robustness:** the result held up for lookbacks from 14 to 45 days and averages from 50 to 150 days, so it is not a lucky setting.
- **What it does:** it is in cash through most of each bear market, for example 2018, most of 2022, and BTC's 2026 decline (BTC is down about 45% from its high).
- **Bitcoin by year:**

  | 2022 | 2023 | 2024 | 2025 | 2026 |
  |---|---|---|---|---|
  | -11% | +119% | +61% | -1% | +17% |

- **Winners are few but large:** fewer than half the trades win.

### Large-cap momentum leaders

- **Rule:** up to 5 positions among the 31 large caps. A stock qualifies when it is up over 126 trading days and above its 200-day average. The biggest 126-day gainers take the free slots first (the new rankBy). Each position is held 42 trading days.
- **What ranking adds:** the same rule without ranking made +146% in 2022-2026, against +216% with it.
- **Caveat:** survivorship bias. Today's 31 leaders include companies that only became leaders by rising. The fair yardstick is the 31 held equally, +110% over 2022-2026. Expect less in live trading than the earlier years show.

### Large-cap news gap momentum

- **Rule:** buy a large cap that opened at least 4% above the prior close, on more than twice its 50-day average volume, and closed above its open. Hold 40 trading days, up to 5 positions, with the highest relative volume first.
- **Why it works:** it follows earnings and other news surprises, which keep drifting the same way for weeks.
- **Recent results:** the effect was weaker in 2022-2026 than before, but it still beat SPY with a smaller worst drop.

### Nasdaq 100 trend band

- **Rule:** buy QQQ when it closes 1% above its 200-day average. Sell when it closes 3% below. The gap between the two lines removes most whipsaws.
- **Trade-off:** it trails buy-and-hold in strong markets. Its job is to roughly halve the worst drop: -16% against -35% for holding QQQ in 2022-2026.

### Tried in the engine and not added

| Plan | 2022-2026 | Holding | Why not |
|---|---|---|---|
| Dips in leaders: 2-day RSI below 10 in a stock up 10%+ over a year | +52% | SPY +65% | Less return than holding |
| S&P 500 skip September | +62% | SPY +65% | Also slightly behind in 2012-2021. September is weak on average, but too little to pay for being out of the market. |
| ETF rotation (asset classes, sectors) | +14% to +75% | SPY +65% | Behind holding in both periods |

### TSX

- **Momentum among TSX stocks repeated in both periods.** The top 15 of 116 by 12-month gain beat the average by 0.7% a month in 2012-2021 and by 0.3% a month in 2022-2026.
- That supports the existing TSX plans "Momentum Rotation 50/50" and "Dividend Growth & Momentum 24", so no new TSX plan was added.
- A trend band on XIU underperformed holding it, and XIU without September roughly matched holding.
- Bank of Canada cuts were mostly followed by gains, but there are too few of them to trade on.

## 4. Existing built-in plans on the same data

- The existing "Large-cap dip score" made only +1.6% in 2022-2026 in this engine run (13% worst drop), against SPY's +65%. Most of its +147% in 2012-2021 came before 2022.
- **Short dip-buying in large caps has weakened**, while momentum strengthened. Treat it as a low-risk, low-return plan.

## 5. Limits and next steps

- **Not available to strategies yet:**
  - **Fear (the VIX):** buying when the VIX is above 30 or in backwardation was one of the most reliable findings in both periods.
  - **QQQ's trend for BTC:** BTC did best when both were rising.
  - Both need conditions that read another symbol's data, which the language cannot do yet. That is the natural next engine feature.
- **What the results include:** they are paper simulations with costs, and the next-open fill makes no allowance for slippage on big gap days.
- **Data used in the app:** stocks use Twelve Data's unadjusted prices with splits applied as events, so in-app backtests can differ a little from the adjusted data used here.
- **Large-universe plans and Twelve Data:** the two 31-stock plans need Twelve Data history for all 31 symbols. The free plan downloads them in the background over a few minutes (D-081).
- **Reproducing the results:** the data, plans and CI workflow that produced these numbers are on branch `claude/vibrant-johnson-i4sc6m` (research/ and .github/workflows/app-tests.yml).
