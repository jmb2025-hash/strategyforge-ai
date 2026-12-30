import numpy as np, pandas as pd, warnings; warnings.filterwarnings("ignore")
from lib import *
import s_stocks as S
SEL, TEST, ALL = S.SEL, S.TEST, S.ALL
def line(name, e):
    print(f"{name:40s}", " | ".join(f"{(x.iloc[-1]/x.iloc[0]-1)*100:+6.0f}% cagr{metrics(x)['cagr']*100:5.1f}% dd{metrics(x)['maxdd']*100:4.0f}% sh{metrics(x)['sharpe']:.2f}" for x in (e.loc[a:b] for a, b in (SEL, TEST, ALL))))
print("== ETH (2018-21 select)")
eth = yahoo("ETH-USD"); ec = eth.close
for nm, pos in (("ETH hold", pd.Series(1.0, index=ec.index)), ("ETH mom30+sma100", ((ec / ec.shift(30) > 1) & (ec > ec.rolling(100).mean())).astype(float))):
    eq, n = backtest(eth, pos, COST["crypto"]); line(nm + f" n{n}", eq.loc["2018":])
print("== Momentum leaders via slots: ROC(L)>0 & >SMA200, rank by ROC, hold 21 bars then re-rank")
C = S.C
for L, K, H in ((126, 5, 21), (126, 8, 21), (252, 8, 21), (126, 5, 42), (63, 5, 21)):
    roc = C / C.shift(L) - 1
    sig = (roc > 0) & (C > C.rolling(200).mean())
    eq, n = S.slots(sig, H, K, COST["us"], rank=roc); line(f"leaders ROC{L} top{K} hold{H} trades{n}", eq)
print("== Panic buyer standalone (SPY, QQQ): ATR10% >= x and >= d below 252d high; hold 63")
for sym in ("SPY", "QQQ"):
    df = yahoo(sym); c = df.close
    atr = pd.concat([df.high - df.low, (df.high - c.shift()).abs(), (df.low - c.shift()).abs()], axis=1).max(axis=1).ewm(alpha=1/10, adjust=False).mean() / c
    dd = c / c.rolling(252).max() - 1
    for a_, d_ in ((0.02, -0.08), (0.025, -0.10), (0.02, -0.12)):
        pos = ((atr >= a_) & (dd <= d_)).astype(float).rolling(63, min_periods=1).max()
        eq, n = backtest(df, pos, COST["us"]); line(f"{sym} panic atr{a_:.1%} dd{d_:.0%} n{n} in{pos.loc['2012':].mean():.0%}", eq.loc["2012":])
    vix = yahoo("^VIX", False).close.reindex(c.index).ffill(); pos = (vix >= 30).astype(float).rolling(63, min_periods=1).max()
    eq, n = backtest(df, pos, COST["us"]); line(f"{sym} panic VIX>=30 n{n}", eq.loc["2012":])
print("== TSX")
xiu = yahoo("XIU.TO"); xc = xiu.close
line("XIU hold", xc.loc["2012":])
st = pd.Series(np.nan, index=xc.index); s2 = xc.rolling(200).mean(); st[xc > s2 * 1.01] = 1; st[xc < s2 * 0.97] = 0
eq, n = backtest(xiu, st.ffill().fillna(1), COST["tsx"]); line(f"XIU sma200 band n{n}", eq.loc["2012":])
eq, n = backtest(xiu, pd.Series((xc.index.month != 9).astype(float), index=xc.index), COST["tsx"]); line(f"XIU ex-September n{n}", eq.loc["2012":])
