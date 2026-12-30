import numpy as np, pandas as pd, warnings; warnings.filterwarnings("ignore")
from lib import *
import s_stocks as S
C = S.C
def line(name, e):
    print(f"{name:46s}", " | ".join(f"{(x.iloc[-1]/x.iloc[0]-1)*100:+6.0f}% cagr{metrics(x)['cagr']*100:5.1f}% dd{metrics(x)['maxdd']*100:4.0f}% sh{metrics(x)['sharpe']:.2f}" for x in (e.loc[a:b] for a, b in (S.SEL, S.TEST, S.ALL))))
r2 = C.apply(lambda s: rsi(s, 2))
for L in (126, 252):
    roc = C / C.shift(L) - 1
    for th, H, K in ((10, 5, 5), (10, 10, 5), (5, 5, 5), (15, 7, 8)):
        sig = (r2 < th) & (roc > 0.10) & (C > C.rolling(200).mean())
        ex = r2 > 70
        eq, n = S.slots(sig, H, K, COST["us"], exit_sig=ex, rank=roc); line(f"dip-in-leader RSI2<{th} ROC{L}>10% h{H} K{K} n{n}", eq)
qqq = yahoo("QQQ"); qc = qqq.close
eq, n = backtest(qqq, pd.Series((qc.index.month != 9).astype(float), index=qc.index), COST["us"]); line(f"QQQ ex-September n{n}", eq.loc["2012":]); line("QQQ hold", qc.loc["2012":])
