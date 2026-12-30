import numpy as np, pandas as pd, warnings, json; warnings.filterwarnings("ignore")
from lib import *
P = {"V12-21": VALIDATE, "D22-26": DISCOVER}
def both(f): return "  ".join(f"{k}: {f(a, b)}" for k, (a, b) in P.items())
def closes(syms):
    return pd.DataFrame({s: yahoo(s)["close"] for s in syms}).sort_index()
# 1. Cross-sectional momentum: US sectors & TSX stocks — monthly, top-k by L-month return, hold 1m
def xsmom(px, L, k, skip=0):
    m = px.resample("ME").last(); ret = m.pct_change().shift(-1)
    sig = m.shift(skip) / m.shift(L + skip) - 1
    rows = []
    for d in m.index:
        s = sig.loc[d].dropna()
        if len(s) < 2 * k: continue
        top = s.nlargest(k).index; bot = s.nsmallest(k).index; allr = ret.loc[d, s.index].mean()
        rows.append((d, ret.loc[d, top].mean(), ret.loc[d, bot].mean(), allr))
    return pd.DataFrame(rows, columns=["d", "top", "bot", "all"]).set_index("d").dropna()
sectors = ["XLK", "XLF", "XLE", "XLV", "XLY", "XLP", "XLI", "XLB", "XLU"]
print("== US sector momentum (9 SPDRs) top3 vs equal weight, monthly %")
for L in (3, 6, 12):
    x = xsmom(closes(sectors), L, 3)
    print(L, both(lambda a, b: f"top {x.top.loc[a:b].mean()*100:+.2f} bot {x.bot.loc[a:b].mean()*100:+.2f} all {x['all'].loc[a:b].mean()*100:+.2f} t(top-all) {tstat((x.top-x['all']).loc[a:b]):.1f}"))
u = json.load(open("../data/tsx_universe.json"))["listings"]
tsx_stocks = [l["symbol"] + ".TO" for l in u if l.get("type") == "EQUITY"]
tp = closes([s for s in tsx_stocks if os.path.exists(f"../data/yahoo/{s}.csv")])
tp = tp.loc[:, tp.count() > 500]
print("== TSX stock momentum (", tp.shape[1], "stocks) top 15 vs all, monthly %")
for L in (3, 6, 12):
    x = xsmom(tp, L, 15, skip=0)
    print(L, both(lambda a, b: f"top {x.top.loc[a:b].mean()*100:+.2f} bot {x.bot.loc[a:b].mean()*100:+.2f} all {x['all'].loc[a:b].mean()*100:+.2f} t {tstat((x.top-x['all']).loc[a:b]):.1f}"))
caps = "AAPL ADBE AMD AMZN AVGO BAC BRK-B COST CRM CSCO DIS GOOGL HD INTC JNJ JPM KO LLY MA META MSFT NFLX NVDA ORCL PEP PG TSLA UNH V WMT XOM".split()
cp = closes(caps)
print("== US large-cap momentum (31) top 8 vs all")
for L in (3, 6, 12):
    x = xsmom(cp, L, 8, skip=0)
    print(L, both(lambda a, b: f"top {x.top.loc[a:b].mean()*100:+.2f} bot {x.bot.loc[a:b].mean()*100:+.2f} all {x['all'].loc[a:b].mean()*100:+.2f} t {tstat((x.top-x['all']).loc[a:b]):.1f}"))
# 2. News shocks: large-cap gap days |open/prevclose-1|>4% with volume > 2x avg -> drift 20d (excess over SPY)
spy = yahoo("SPY")["close"]
ups, dns = [], []
for s in caps:
    df = yahoo(s); g = df.open / df.close.shift(1) - 1; rv = df.volume / df.volume.rolling(50).mean()
    ex = (df.close.shift(-20) / df.close - 1) - (spy.reindex(df.index).shift(-20) / spy.reindex(df.index) - 1)
    e1 = (df.close.shift(-1) / df.close - 1) - (spy.reindex(df.index).shift(-1) / spy.reindex(df.index) - 1)
    for d in df.index[(g > 0.04) & (rv > 2)]: ups.append((d, ex[d], e1[d]))
    for d in df.index[(g < -0.04) & (rv > 2)]: dns.append((d, ex[d], e1[d]))
for name, ev in (("gap-up news", ups), ("gap-down news", dns)):
    e = pd.DataFrame(ev, columns=["d", "x20", "x1"]).set_index("d").sort_index()
    print(f"== {name}: next-20-day return vs SPY after the gap day close", both(lambda a, b: f"{e.x20.loc[a:b].mean()*100:+.2f}% (t {tstat(e.x20.loc[a:b]):.1f}) n{len(e.loc[a:b])} win {(e.x20.loc[a:b]>0).mean():.0%}"))
# 3. BTC and stocks
b = btc()["close"]; q = yahoo("QQQ")["close"]
br = b.pct_change(); qr = q.pct_change().reindex(b.index)
print("== BTC-QQQ 90d corr by year:", " ".join(f"{y}:{br[str(y)].corr(qr[str(y)]):.2f}" for y in range(2014, 2027)))
qup = (q > q.rolling(200).mean()).reindex(b.index).ffill()
bf = b.shift(-30) / b - 1; bt = b > b.rolling(100).mean()
print("== BTC fwd30 by own trend x QQQ trend:", both(lambda a, bb: " ".join(f"btc{'↑' if x else '↓'}qqq{'↑' if y else '↓'} {bf[(bt==x)&(qup==y)].loc[a:bb].mean()*100:+.1f}%" for x in (True, False) for y in (True, False))))
# 4. Oil -> TSX energy; BoC days
xeg = yahoo("XEG.TO")["close"]; oil = yahoo("CL=F", False)["close"].reindex(xeg.index).ffill()
f21 = xeg.shift(-21) / xeg - 1; oilup = oil > oil.rolling(100).mean()
print("== XEG fwd21 when oil above its 100d avg:", both(lambda a, bb: f"{f21[oilup].loc[a:bb].mean()*100:+.2f} vs {f21[~oilup].loc[a:bb].mean()*100:+.2f}"))
xiu = yahoo("XIU.TO")["close"]; r = xiu.pct_change()
boc = json.load(open("../data/boc_rate.json"))["observations"]; vals = pd.Series({pd.Timestamp(o["d"]): float(o["V39079"]["v"]) for o in boc})
cuts = vals[vals.diff() < 0].index; hikes = vals[vals.diff() > 0].index
for nm, ds in (("BoC cut", cuts), ("BoC hike", hikes)):
    f = xiu.shift(-63) / xiu - 1
    print(f"== {nm} (effective date) XIU fwd 63d:", " ".join(f"{d.date()}:{f.asof(d)*100:+.0f}%" for d in ds if pd.notna(f.asof(d))))
