import numpy as np, pandas as pd
from lib import *
b = btc(); c = b["close"]; r = c.pct_change()
P = {"validate 2013-2021": ("2013-01-01", "2021-12-31"), "discover 2022-2026": DISCOVER}
def per(x, f):
    return {k: f(x.loc[a:bb]) for k, (a, bb) in P.items()}
print("== Day of week: mean daily return % (t)")
for d in range(7):
    print(d, {k: f"{v[0]:+.3f} ({v[1]:.1f})" for k, v in per(r, lambda s: (s[s.index.dayofweek == d].mean() * 100, tstat(s[s.index.dayofweek == d]))).items()})
print("== Month of year: mean monthly return %, share up")
m = c.resample("ME").last().pct_change()
for mo in range(1, 13):
    print(mo, {k: f"{v[0]:+.1f} up {v[1]:.0%} n{v[2]}" for k, v in per(m, lambda s: (s[s.index.month == mo].mean() * 100, (s[s.index.month == mo] > 0).mean(), (s.index.month == mo).sum())).items()})
print("== Halving cycle: return by year after halving")
halv = pd.to_datetime(["2012-11-28", "2016-07-09", "2020-05-11", "2024-04-20"])
for h in halv:
    seg = [c.asof(h + pd.Timedelta(days=365 * i)) for i in range(5)]
    print(h.date(), ["%+.0f%%" % ((seg[i + 1] / seg[i] - 1) * 100) if pd.notna(seg[i]) and pd.notna(seg[i + 1]) and h + pd.Timedelta(days=365 * (i + 1)) < c.index[-1] else "-" for i in range(4)])
print("== Trend regimes: forward 30d return by state")
for n in (50, 100, 150, 200):
    sma = c.rolling(n).mean(); fwd = c.shift(-30) / c - 1
    print(n, per(pd.DataFrame({"f": fwd, "s": c > sma}), lambda d: f"above {d.f[d.s].mean()*100:+.1f}% below {d.f[~d.s].mean()*100:+.1f}%"))
print("== Big down days (-8% or worse): forward 5/20d return")
for th in (-0.08, -0.12):
    for h in (5, 20):
        fwd = c.shift(-h) / c - 1
        print(th, h, per(pd.DataFrame({"f": fwd, "e": r <= th}), lambda d: f"{d.f[d.e].mean()*100:+.1f}% n{int(d.e.sum())} vs all {d.f.mean()*100:+.1f}%"))
print("== Time-series momentum: forward 30d return when past N-day return > 0")
for n in (30, 60, 90, 180, 365):
    past = c / c.shift(n) - 1; fwd = c.shift(-30) / c - 1
    print(n, per(pd.DataFrame({"f": fwd, "p": past > 0}), lambda d: f"up {d.f[d.p].mean()*100:+.1f}% down {d.f[~d.p].mean()*100:+.1f}%"))
print("== Weekend vs weekday volatility (abs return %)")
print(per(r, lambda s: f"wkend {s[s.index.dayofweek>=5].abs().mean()*100:.2f} wkday {s[s.index.dayofweek<5].abs().mean()*100:.2f}"))
