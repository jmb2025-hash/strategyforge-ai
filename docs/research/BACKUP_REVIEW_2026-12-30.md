# Backup review, 2026-12-30

Source: the owner's backup `strategyforge-20261230-192059`, covering 2026-10-05 to 2026-12-30. It holds 6 strategies, 6 paper portfolios, 14 orders and 5 fills. All results are paper trading.

## What happened

| Portfolio | Plan | Start | Now | Change | Holding BTC / SPY instead |
|---|---|---|---|---|---|
| Crypto slot 2 | BTC trend core (autonomous) | $1,000 | $891 | -10.9% | BTC -43.6% |
| Crypto slot 1 | BTC daily trend dip and rip (autonomous) | $500 | $485 | -3.0% | BTC -43.6% |
| Crypto slot 1 (2) | none (manual buy on 2026-10-06, still held) | $1,000 | $573 | -42.7% | BTC -43.6% |
| Stock slot 5 | Index dip score (autonomous) | $10,000 | $10,000 | 0% (never traded) | SPY -4.2% since 2026-10-23 |
| Stock slots 1 and 4 | none active | $1,000 each | $1,000 | 0% | |

BTC fell from about $85,500 on 2026-10-06 to $48,254 at the time of the backup.

## Takeaways

1. **The BTC trend rule did its job.**
   - BTC trend core bought at $85,477 and sold on 2026-11-06 at $75,991, when BTC closed below its 100-day average.
   - It has been in cash through the rest of the fall, so it lost 11% while BTC lost 44%.
   - This matches the research: the trend and momentum rules mostly earn by staying out of bear markets.
   - The new Bitcoin momentum trend plan is also in cash now. BTC is below its 100-day average ($68,056) and down 20% over 30 days.
2. **The dip-and-rip short side never traded.**
   - The plan signalled short entries four times: 2026-11-05 at $80,457, then 2026-12-10, 2026-12-20 and 2026-12-26.
   - Each was rejected by the global risk limit "max short exposure 50%", because the plan sizes trades at 95% of equity.
   - This is a settings mismatch, not an app bug. To let it short, either raise "Max short exposure" in Risk settings to at least 95%, or lower the plan's position size to 45%.
3. **Index dip score never ran (fixed in 1.26.1, D-086).**
   - It was switched to autonomous three times: 2026-10-25, 2026-11-05 and 2026-12-30.
   - Each time it was outside US market hours, the newest quote was the previous close, and the app called that stale and paused the plan within a minute.
   - The same check at order time would also have stopped any after-close signal from becoming an order.
   - **Action:** install 1.26.1 and activate it again (Strategies, then Index dip score, then Activate).
4. **One BTC position has no plan.**
   - "Crypto slot 1 (2)" still holds the 0.01147 BTC bought by hand on 2026-10-06, down 43%. It is not one of the slot portfolios.
   - Keep it as a buy-and-hold yardstick, or sell it from the portfolio screen.
5. **Twelve Data rate limits.** 19 of the 31 large-cap symbols showed "RATE_LIMITED" in market data status. This is expected on the free plan (8 requests a minute), and the history fills in over a few minutes. It matters for the two new 31-stock plans.

## What each portfolio would be worth without these problems

Each plan's exact rules were replayed on daily prices from the day it started. Fills are at the next day's open, with the app's default spread and slippage. To check the method, replaying the trades that did happen gives $891.79 for BTC trend core (the app shows $891.18) and $484.64 for dip and rip (the app shows $484.94). The replayed short entries fall on the same four days the app blocked them.

| Portfolio | Plan | Now in the app | Without the problems | What changes |
|---|---|---|---|---|
| Crypto slot 2 | BTC trend core | $891 | **$892** | Nothing: this plan was not affected |
| Crypto slot 1 | BTC daily trend dip and rip | $485 | **$581** (+16% instead of -3%) | The four shorts trade: 2026-11-05 to 11-06 (+5%), 12-10 to 12-11 (+7%), 12-20 to 12-22 (+4%), 12-26 to 12-30 (+3%) |
| Stock slot 5 | Index dip score | $10,000 | **$10,000** | Nothing. SPY, QQQ and IWM were below their 50-day averages on 39 to 41 of 46 trading days. On every oversold day they were below that average, so the trend filter kept the plan in cash while SPY fell 2.8%. |
| Crypto slot 1 (2) | none (manual buy) | $573 | $573 | Not run by a plan |
| Stock slots 1 and 4 | none | $1,000 each | $1,000 each | No plan active |

Together, the three plan portfolios would be worth $11,473 instead of $11,376, against $11,500 at the start. Most of the gain comes from letting dip and rip short. The fix for the stock plan matters for the weeks ahead rather than these past ones.
