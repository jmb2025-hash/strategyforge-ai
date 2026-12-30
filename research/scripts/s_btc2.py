from s_btc import *
print("\nrobustness: mom L + sma N, sharpe select | unseen total/dd/sharpe")
for L in (14, 21, 30, 45):
    row = []
    for N in (50, 75, 100, 125, 150):
        _, o = run(((c / c.shift(L) > 1) & (c > c.rolling(N).mean())).astype(float), "")
        row.append(f"N{N}: {o[0][3]:.2f}|{o[1][0]*100:+.0f}%/{o[1][2]*100:.0f}%/{o[1][3]:.2f}")
    print(f"L{L} ", "  ".join(row))
print("\nby year, $1 fresh each year (mom30+sma100 vs sma100 vs hold)")
for y in range(2015, 2027):
    a, bb = f"{y}-01-01", f"{y}-12-31"
    vals = []
    for pos in ((c / c.shift(30) > 1) & (c > c.rolling(100).mean()), c > c.rolling(100).mean(), pd.Series(True, index=c.index)):
        eq, n = backtest(b, pos.astype(float), cost, a, bb); vals.append(f"{(eq.iloc[-1]/eq.iloc[0]-1)*100:+6.0f}%")
    print(y, *vals)
