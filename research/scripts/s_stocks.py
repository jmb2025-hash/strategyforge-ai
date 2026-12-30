import numpy as np, pandas as pd, warnings; warnings.filterwarnings("ignore")
from lib import *
SEL, TEST, ALL = ("2012-01-01", "2021-12-31"), ("2022-01-01", "2026-12-31"), ("2012-01-01", "2026-12-31")
caps = "AAPL ADBE AMD AMZN AVGO BAC BRK-B COST CRM CSCO DIS GOOGL HD INTC JNJ JPM KO LLY MA META MSFT NFLX NVDA ORCL PEP PG TSLA UNH V WMT XOM".split()
data = {s: yahoo(s) for s in caps}; spy = yahoo("SPY")
idx = spy.index
O = pd.DataFrame({s: d.open for s, d in data.items()}).reindex(idx); C = pd.DataFrame({s: d.close for s, d in data.items()}).reindex(idx)
V = pd.DataFrame({s: d.volume for s, d in data.items()}).reindex(idx)
def slots(signal, hold, K, cost, exit_sig=None, rank=None):
    """signal[t,s] True at close t -> buy at open t+1 if a slot is free (by rank desc); exit at open after `hold` bars or exit_sig."""
    eq = 1.0; cash = 1.0; pos = {}; curve = []; trades = 0
    sig = signal.values; o = O.values; c = C.values; rk = rank.values if rank is not None else None; ex = exit_sig.values if exit_sig is not None else None
    for t in range(len(idx)):
        # exits and entries at today's open from yesterday's decisions
        if t > 0:
            for s in list(pos):
                q, age = pos[s]
                if age >= hold or (ex is not None and ex[t - 1, s]):
                    px = o[t, s] if not np.isnan(o[t, s]) else c[t - 1, s]; cash += q * px * (1 - cost); del pos[s]
            free = K - len(pos)
            if free > 0:
                cand = [s for s in np.where(sig[t - 1])[0] if s not in pos and not np.isnan(o[t, s])]
                if rk is not None: cand.sort(key=lambda s: -rk[t - 1, s])
                for s in cand[:free]:
                    val = sum(q * (c[t - 1, k] if not np.isnan(c[t - 1, k]) else 0) for k, (q, _) in pos.items()) + cash
                    alloc = min(cash, val / K)
                    if alloc <= 0: break
                    pos[s] = [alloc * (1 - cost) / o[t, s], 0]; cash -= alloc; trades += 1
        for s in pos: pos[s][1] += 1
        curve.append(cash + sum(q * (c[t, s] if not np.isnan(c[t, s]) else 0) for s, (q, _) in pos.items()))
    return pd.Series(curve, index=idx), trades
def rep(name, sig, hold, K, ex=None, rank=None):
    eq, n = slots(sig, hold, K, COST["us"], ex, rank)
    print(f"{name:34s}", " | ".join(f"{(e.iloc[-1]/e.iloc[0]-1)*100:+6.0f}% cagr{metrics(e)['cagr']*100:5.1f}% dd{metrics(e)['maxdd']*100:4.0f}% sh{metrics(e)['sharpe']:.2f}" for e in (eq.loc[a:b] for a, b in (SEL, TEST, ALL))), "trades", n)
print(f"{'':34s} {'2012-21 select':40s} {'2022-26 unseen':40s} {'2012-26':40s}")
for nm, d in (("SPY hold", spy),):
    e = d.close.loc["2012":]; print(f"{nm:34s}", " | ".join(f"{(e.loc[a:b].iloc[-1]/e.loc[a:b].iloc[0]-1)*100:+6.0f}% dd{metrics(e.loc[a:b])['maxdd']*100:4.0f}%" for a, b in (SEL, TEST, ALL)))
ew = C.pct_change().mean(axis=1).fillna(0); e = (1 + ew).cumprod()
print(f"{'31 caps equal weight daily':34s}", " | ".join(f"{(e.loc[a:b].iloc[-1]/e.loc[a:b].iloc[0]-1)*100:+6.0f}% dd{metrics(e.loc[a:b])['maxdd']*100:4.0f}%" for a, b in (SEL, TEST, ALL)), "(survivorship: today's leaders)")
gap = O / C.shift(1) - 1; rv = V / V.rolling(50).mean()
up200 = C > C.rolling(200).mean(); spyup = (spy.close > spy.close.rolling(200).mean()).reindex(idx)
for g, vv, H, K in ((0.04, 2, 20, 5), (0.03, 2, 20, 5), (0.04, 1.5, 20, 5), (0.04, 2, 40, 5), (0.04, 2, 10, 5), (0.05, 2.5, 20, 4)):
    sig = (gap > g) & (rv > vv) & (C > O)   # gapped up on heavy volume and held the gap into the close
    rep(f"gap>{g:.0%} vol>{vv} held, hold{H} K{K}", sig, H, K, rank=gap)
    rep(f"  same + SPY>200d", sig & spyup.values[:, None], H, K, rank=gap)
# momentum rotation monthly: top K by 12-1 month return; implemented as monthly rebalanced weights
def rotation(L, skip, K, filt):
    m = C.resample("ME").last(); sc = m.shift(skip) / m.shift(L) - 1
    w = pd.DataFrame(0.0, index=idx, columns=C.columns)
    for d in m.index:
        s = sc.loc[d].dropna()
        if len(s) < K: continue
        nd = idx[idx > d]
        if len(nd) == 0: continue
        top = s.nlargest(K).index
        w.loc[nd[0]:, :] = 0.0; w.loc[nd[0]:, top] = 1.0 / K
    if filt: w = w.mul(spyup.shift(1).fillna(False).astype(float), axis=0)
    r = (w.shift(1) * C.pct_change()).sum(axis=1) - w.diff().abs().sum(axis=1) * COST["us"]
    return (1 + r.fillna(0)).cumprod()
for L, skip, K, f in ((12, 1, 8, False), (12, 1, 8, True), (6, 0, 8, False), (6, 0, 5, False), (12, 1, 5, True), (3, 0, 8, False)):
    e = rotation(L, skip, K, f)
    print(f"{'mom rot L'+str(L)+' skip'+str(skip)+' top'+str(K)+(' SPYfilt' if f else ''):34s}", " | ".join(f"{(e.loc[a:b].iloc[-1]/e.loc[a:b].iloc[0]-1)*100:+6.0f}% cagr{metrics(e.loc[a:b])['cagr']*100:5.1f}% dd{metrics(e.loc[a:b])['maxdd']*100:4.0f}% sh{metrics(e.loc[a:b])['sharpe']:.2f}" for a, b in (SEL, TEST, ALL)))
