import numpy as np, pandas as pd, itertools, warnings; warnings.filterwarnings("ignore")
from lib import *
b = btc(); b = b[b.index >= "2014-01-01"]; c = b.close; cost = COST["crypto"]
q = yahoo("QQQ")["close"].reindex(b.index).ffill()
SEL, TEST = ("2014-06-01", "2021-12-31"), ("2022-01-01", "2026-12-31")
def run(pos, name):
    out = []
    for a, bb in (SEL, TEST, ("2014-06-01", "2026-12-31")):
        eq, n = backtest(b, pos, cost, a, bb); m = metrics(eq, 365); out.append((m["total"], m["cagr"], m["maxdd"], m["sharpe"], n))
    return name, out
res = []
hold = pd.Series(1.0, index=c.index); res.append(run(hold, "buy&hold"))
for n in (50, 100, 150, 200): res.append(run((c > c.rolling(n).mean()).astype(float), f"sma{n}"))
for n in (50, 100, 150):
    for qn in (100, 200):
        res.append(run(((c > c.rolling(n).mean()) & (q > q.rolling(qn).mean())).astype(float), f"sma{n}+qqq{qn}"))
        # soft filter: full when both up, half when only btc up
        res.append(run((c > c.rolling(n).mean()).astype(float) * np.where(q > q.rolling(qn).mean(), 1.0, 0.5), f"sma{n}·qqq{qn}half"))
for f, s in ((20, 100), (50, 200), (20, 50)):
    res.append(run((c.ewm(span=f).mean() > c.ewm(span=s).mean()).astype(float), f"ema{f}/{s}"))
for L in (30, 60, 90):
    res.append(run(((c / c.shift(L) > 1) & (c > c.rolling(100).mean())).astype(float), f"mom{L}+sma100"))
# donchian breakout: enter on 20/55d high, exit on 10/20d low
for e, x in ((20, 10), (55, 20), (30, 15)):
    hi = b.high.rolling(e).max().shift(1); lo = b.low.rolling(x).min().shift(1)
    st = pd.Series(np.nan, index=c.index); st[c > hi] = 1; st[c < lo] = 0; res.append(run(st.ffill().fillna(0), f"donch{e}/{x}"))
# vol-target trend: exposure = min(1, 60%/realized 30d vol) when above sma100
rv = c.pct_change().rolling(30).std() * np.sqrt(365)
for tgt in (0.4, 0.6):
    res.append(run((c > c.rolling(100).mean()) * (tgt / rv).clip(upper=1), f"sma100·vt{int(tgt*100)}"))
# capitulation buy: day close <= -10% while above 200d sma; hold H days
r = c.pct_change()
for th, H in ((-0.08, 10), (-0.10, 20), (-0.10, 10)):
    ev = (r <= th) & (c.shift(1) > c.rolling(200).mean().shift(1))
    pos = ev.astype(float).rolling(H, min_periods=1).max(); res.append(run(pos, f"capit{int(-th*100)}%h{H}"))
print(f"{'rule':22s} | {'2014-21 select':38s} | {'2022-26 unseen':38s} | {'2014-26 all':38s}")
for name, o in res:
    print(f"{name:22s} | " + " | ".join(f"{t*100:+7.0f}% cagr{cg*100:5.1f}% dd{dd*100:4.0f}% sh{sh:4.2f} n{n:3d}" for t, cg, dd, sh, n in o))
