import numpy as np, pandas as pd, warnings; warnings.filterwarnings("ignore")
from lib import *
import s_stocks as S
def universe(syms):
    d = {s: yahoo(s) for s in syms}; idx = yahoo("SPY").index
    S.O = pd.DataFrame({s: x.open for s, x in d.items()}).reindex(idx); S.C = pd.DataFrame({s: x.close for s, x in d.items()}).reindex(idx); S.idx = idx
def line(name, e):
    print(f"{name:46s}", " | ".join(f"{(x.iloc[-1]/x.iloc[0]-1)*100:+6.0f}% cagr{metrics(x)['cagr']*100:5.1f}% dd{metrics(x)['maxdd']*100:4.0f}% sh{metrics(x)['sharpe']:.2f}" for x in (e.loc[a:b] for a, b in (S.SEL, S.TEST, S.ALL))))
for name, syms in (("global7", ["SPY", "QQQ", "IWM", "EFA", "EEM", "TLT", "GLD"]), ("global+cash", ["SPY", "QQQ", "EFA", "EEM", "TLT", "GLD", "SHY"]), ("sectors9", ["XLK", "XLF", "XLE", "XLV", "XLY", "XLP", "XLI", "XLB", "XLU"])):
    universe(syms); C = S.C
    for L, K, H in ((252, 2, 21), (126, 2, 21), (126, 3, 21), (63, 2, 21)):
        roc = C / C.shift(L) - 1; sig = (roc > 0) & (C > C.rolling(200).mean())
        eq, n = S.slots(sig, H, K, COST["us"], rank=roc); line(f"{name} ROC{L} top{K} hold{H} n{n}", eq)
spy = yahoo("SPY").close; line("SPY hold", spy.loc["2012":])
