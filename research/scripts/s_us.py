import numpy as np, pandas as pd, warnings; warnings.filterwarnings("ignore")
from lib import *
cost = COST["us"]; SEL, TEST, ALL = ("2012-01-01", "2021-12-31"), ("2022-01-01", "2026-12-31"), ("2012-01-01", "2026-12-31")
def run(df, pos, name, rows):
    o = []
    for a, b in (SEL, TEST, ALL):
        eq, n = backtest(df, pos, cost, a, b); m = metrics(eq); o.append((m["total"], m["cagr"], m["maxdd"], m["sharpe"], n, pos.reindex(df.loc[a:b].index).fillna(0).mean()))
    rows.append((name, o))
def show(rows):
    print(f"{'rule':30s} | {'2012-21 select':44s} | {'2022-26 unseen':44s} | {'2012-26':44s}")
    for name, o in rows: print(f"{name:30s} | " + " | ".join(f"{t*100:+6.0f}% cagr{cg*100:5.1f}% dd{dd*100:4.0f}% sh{sh:4.2f} n{n:3d} in{e*100:3.0f}%" for t, cg, dd, sh, n, e in o))
spy = yahoo("SPY"); c = spy.close; vix = yahoo("^VIX", False).close.reindex(c.index).ffill(); v3 = yahoo("^VIX3M", False).close.reindex(c.index).ffill()
rows = []
one = pd.Series(1.0, index=c.index); run(spy, one, "SPY hold", rows)
tr = (c > c.rolling(200).mean()).astype(float); run(spy, tr, "SPY>sma200", rows)
# hysteresis trend (exit 2% below, re-enter above) reduces whipsaw
st = pd.Series(np.nan, index=c.index); s2 = c.rolling(200).mean(); st[c > s2 * 1.01] = 1; st[c < s2 * 0.97] = 0; trh = st.ffill().fillna(1); run(spy, trh, "SPY sma200 band +1/-3%", rows)
for th, H in ((30, 63), (25, 63), (30, 126)):
    ev = (vix >= th).astype(float).rolling(H, min_periods=1).max(); run(spy, ev, f"VIX>={th} buy hold{H}", rows)
    run(spy, np.maximum(trh, ev), f"trend band OR VIX>={th} h{H}", rows)
bk = (vix > v3).astype(float)
for H in (21, 63): run(spy, np.maximum(trh, bk.rolling(H, min_periods=1).max()), f"trend band OR backwdn h{H}", rows)
# price-only proxies for fear: SPY 10%+ below 52w high and 10d realized vol high
dd52 = c / c.rolling(252).max() - 1; rv10 = c.pct_change().rolling(10).std() * np.sqrt(252)
for d, v, H in ((-0.10, 0.30, 63), (-0.08, 0.25, 63), (-0.12, 0.0, 63)):
    ev = ((dd52 <= d) & (rv10 >= v)).astype(float).rolling(H, min_periods=1).max()
    run(spy, np.maximum(trh, ev), f"trend band OR dd{int(-d*100)}%&vol{int(v*100)} h{H}", rows)
# ATR-based proxy, expressible with ATR(10)/close
atrp = (pd.concat([spy.high - spy.low, (spy.high - c.shift()).abs(), (spy.low - c.shift()).abs()], axis=1).max(axis=1)).ewm(alpha=1/10, adjust=False).mean() / c
for a_, H in ((0.025, 63), (0.02, 63), (0.03, 63)):
    ev = ((atrp >= a_) & (dd52 <= -0.08)).astype(float).rolling(H, min_periods=1).max()
    run(spy, np.maximum(trh, ev), f"trend band OR atr{a_*100:.1f}%&dd8 h{H}", rows)
# September avoidance
sep = pd.Series((c.index.month != 9).astype(float), index=c.index)
run(spy, sep, "SPY ex-September", rows); run(spy, np.minimum(trh, sep), "trend band ex-Sep", rows)
# QQQ versions
qqq = yahoo("QQQ"); qc = qqq.close; qs = qc.rolling(200).mean(); st = pd.Series(np.nan, index=qc.index); st[qc > qs * 1.01] = 1; st[qc < qs * 0.97] = 0; qtr = st.ffill().fillna(1)
vq = vix.reindex(qc.index).ffill()
run(qqq, pd.Series(1.0, index=qc.index), "QQQ hold", rows); run(qqq, qtr, "QQQ sma200 band", rows)
run(qqq, np.maximum(qtr, (vq >= 30).astype(float).rolling(63, min_periods=1).max()), "QQQ band OR VIX>=30 h63", rows)
show(rows)
