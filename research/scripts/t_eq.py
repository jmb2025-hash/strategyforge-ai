import numpy as np, pandas as pd, warnings; warnings.filterwarnings("ignore")
from lib import *
P = {"V12-21": VALIDATE, "D22-26": DISCOVER}
def both(f): return "  ".join(f"{k}: {f(a, b)}" for k, (a, b) in P.items())
for idx in ("SPY", "QQQ", "IWM", "XIU.TO"):
    df = yahoo(idx); c = df["close"]; r = c.pct_change()
    print(f"\n######## {idx}")
    # turn of month: last trading day + first 3
    g = pd.Series(range(len(c)), index=c.index); mkey = c.index.to_period("M")
    pos_in_m = g.groupby(mkey).rank(method="first"); n_in_m = g.groupby(mkey).transform("count")
    tom = (pos_in_m <= 3) | (pos_in_m == n_in_m)
    print("turn-of-month day mean %:", both(lambda a, b: f"TOM {r[tom].loc[a:b].mean()*100:+.3f} (t {tstat(r[tom].loc[a:b]):.1f}) other {r[~tom].loc[a:b].mean()*100:+.3f}"))
    print("share of total return from TOM days (~19% of days):", both(lambda a, b: f"{np.log1p(r[tom].loc[a:b]).sum()/np.log1p(r.loc[a:b]).sum():.0%}"))
    for d in range(5): print(" dow", d, both(lambda a, b: f"{r[r.index.dayofweek==d].loc[a:b].mean()*100:+.3f} t{tstat(r[r.index.dayofweek==d].loc[a:b]):.1f}"))
    m = c.resample("ME").last().pct_change()
    print(" months avg%:", both(lambda a, b: " ".join(f"{mo}:{m[m.index.month==mo].loc[a:b].mean()*100:+.1f}" for mo in range(1, 13))))
    may_oct = m.index.month.isin(range(5, 11))
    print(" May-Oct vs Nov-Apr monthly avg:", both(lambda a, b: f"{m[may_oct].loc[a:b].mean()*100:+.2f} vs {m[~may_oct].loc[a:b].mean()*100:+.2f}"))
    # FOMC: day before + day of
    fomc = events("fomc_dates.json"); fd = c.index[c.index.isin(fomc)]
    pre = c.index[np.searchsorted(c.index, fd) - 1]
    fw = pd.Series(False, index=c.index); fw[fd] = True; fw[pre] = True
    print(" FOMC day-before+day mean %:", both(lambda a, b: f"{r[fw].loc[a:b].mean()*100:+.3f} t{tstat(r[fw].loc[a:b]):.1f} n{fw.loc[a:b].sum()} vs {r[~fw].loc[a:b].mean()*100:+.3f}"))
    sma = c.rolling(200).mean(); fwd = c.shift(-21) / c - 1; vf = r.rolling(21).std().shift(-21) * np.sqrt(252)
    print(" 200d trend: fwd 21d ret / fwd vol:", both(lambda a, b: f"above {fwd[c>sma].loc[a:b].mean()*100:+.2f}%/{vf[c>sma].loc[a:b].mean()*100:.0f}% below {fwd[c<=sma].loc[a:b].mean()*100:+.2f}%/{vf[c<=sma].loc[a:b].mean()*100:.0f}%"))
    for h in (12,):
        past = c / c.shift(252) - 1
        print(" 12m momentum: fwd 21d:", both(lambda a, b: f"pos {fwd[past>0].loc[a:b].mean()*100:+.2f} neg {fwd[past<=0].loc[a:b].mean()*100:+.2f}"))
    dn = r <= -0.02; f5 = c.shift(-5) / c - 1
    print(" after -2% day fwd5:", both(lambda a, b: f"{f5[dn].loc[a:b].mean()*100:+.2f}% n{dn.loc[a:b].sum()} all {f5.loc[a:b].mean()*100:+.2f}%  in uptrend {f5[dn&(c>sma)].loc[a:b].mean()*100:+.2f} n{(dn&(c>sma)).loc[a:b].sum()}"))
# VIX regime for SPY
spy = yahoo("SPY")["close"]; vix = yahoo("^VIX", False)["close"].reindex(spy.index).ffill(); v3 = yahoo("^VIX3M", False)["close"].reindex(spy.index).ffill()
f21 = spy.shift(-21) / spy - 1; f63 = spy.shift(-63) / spy - 1
print("\n######## VIX regimes (SPY fwd 21d / 63d)")
for lo, hi in ((0, 15), (15, 20), (20, 30), (30, 99)):
    s = (vix >= lo) & (vix < hi)
    print(f" VIX {lo}-{hi}:", both(lambda a, b: f"{f21[s].loc[a:b].mean()*100:+.2f}/{f63[s].loc[a:b].mean()*100:+.2f} days{s.loc[a:b].sum()}"))
bk = vix / v3 > 1
print(" term backwardation VIX>VIX3M:", both(lambda a, b: f"{f21[bk].loc[a:b].mean()*100:+.2f}/{f63[bk].loc[a:b].mean()*100:+.2f} days{bk.loc[a:b].sum()} vs contango {f21[~bk].loc[a:b].mean()*100:+.2f}"))
spike = (vix > 30) & (vix.shift(1) <= 30)
print(" first close VIX>30 then fwd 63d:", both(lambda a, b: " ".join(f"{d.date()}:{f63[d]*100:+.0f}%" for d in spike[spike].loc[a:b].index if pd.notna(f63[d]))))
# yield curve
tnx = yahoo("^TNX", False)["close"].reindex(spy.index).ffill(); irx = yahoo("^IRX", False)["close"].reindex(spy.index).ffill()
inv = tnx < irx; f252 = spy.shift(-252) / spy - 1
print("\n######## curve 10y-3m inverted: SPY fwd 63d/252d", both(lambda a, b: f"inv {f63[inv].loc[a:b].mean()*100:+.2f}/{f252[inv].loc[a:b].mean()*100:+.1f} days{inv.loc[a:b].sum()} normal {f63[~inv].loc[a:b].mean()*100:+.2f}/{f252[~inv].loc[a:b].mean()*100:+.1f}"))
rising = irx > irx.shift(126) + 0.5
print(" short rates up >0.5pt in 6m:", both(lambda a, b: f"{f63[rising].loc[a:b].mean()*100:+.2f} days{rising.loc[a:b].sum()} else {f63[~rising].loc[a:b].mean()*100:+.2f}"))
cpi = pd.read_csv("../data/cpi_us.csv"); cpi["d"] = pd.to_datetime(cpi.month) + pd.offsets.MonthEnd(0) + pd.Timedelta(days=15)
cpi = cpi.set_index("d")["cpi"].astype(float); yoy = (cpi / cpi.shift(12) - 1).reindex(spy.index, method="ffill")
hot = yoy > 0.03
print(" CPI YoY>3% (known ~mid next month):", both(lambda a, b: f"{f63[hot].loc[a:b].mean()*100:+.2f} days{hot.loc[a:b].sum()} else {f63[~hot].loc[a:b].mean()*100:+.2f}"))
