"""Shared research helpers: data loading, signal backtests (close signal -> next open fill), metrics, splits."""
import os, json, numpy as np, pandas as pd
D = os.path.join(os.path.dirname(__file__), "..", "data")
DISCOVER = ("2022-01-01", "2026-12-31")   # last 5 years: where trends are found
VALIDATE = ("2012-01-01", "2021-12-31")   # prior 10 years: where they must hold up
COST = {"crypto": 0.0012, "us": 0.0005, "tsx": 0.0010}

def yahoo(sym, adjusted=True):
    p = os.path.join(D, "yahoo", sym.replace("^", "_").replace("=", "_") + ".csv")
    df = pd.read_csv(p, parse_dates=["date"]).set_index("date").sort_index()
    df = df[~df.index.duplicated(keep="last")]
    df = df[df["close"] > 0]
    if adjusted and "adjclose" in df and df["adjclose"].notna().all():
        f = df["adjclose"] / df["close"]
        for c in ("open", "high", "low", "close"): df[c] = df[c] * f
    return df

def btc():
    df = pd.read_csv(os.path.join(D, "btc_bitstamp.csv"), parse_dates=["date"]).set_index("date").sort_index()
    return df[df.index >= "2013-01-01"]

def events(name): return pd.to_datetime(json.load(open(os.path.join(D, name))))

def metrics(eq, per_year=252):
    eq = eq.dropna()
    if len(eq) < 2: return {}
    r = eq.pct_change().dropna()
    yrs = (eq.index[-1] - eq.index[0]).days / 365.25
    cagr = (eq.iloc[-1] / eq.iloc[0]) ** (1 / yrs) - 1 if yrs > 0 else np.nan
    dd = (eq / eq.cummax() - 1).min()
    vol = r.std() * np.sqrt(per_year)
    sharpe = r.mean() / r.std() * np.sqrt(per_year) if r.std() > 0 else np.nan
    return {"total": eq.iloc[-1] / eq.iloc[0] - 1, "cagr": cagr, "maxdd": dd, "vol": vol, "sharpe": sharpe, "calmar": cagr / -dd if dd < 0 else np.nan}

def backtest(df, pos, cost, start=None, end=None):
    """pos: target exposure (0..1, or -1..1) decided at each bar's close; trades at the next open.
    Returns equity series (daily, marked at close) and trade count."""
    df = df.loc[start:end] if start or end else df
    pos = pos.reindex(df.index).fillna(0)
    held = pos.shift(1).fillna(0)                 # exposure during bar t decided at close t-1, entered at open t
    o, c = df["open"].values, df["close"].values
    pc = np.r_[np.nan, c[:-1]]
    h = held.values; hp = np.r_[0, h[:-1]]
    # return of bar t: overnight part (prev close -> open) earned by previous exposure, intraday part by new exposure
    on = np.where(np.isnan(pc), 0, o / pc - 1); intr = c / o - 1
    ret = hp * on + h * intr - np.abs(h - hp) * cost
    eq = pd.Series(np.cumprod(1 + ret), index=df.index)
    trades = int((np.abs(np.diff(np.r_[0, h])) > 1e-9).sum())
    return eq, trades

def split_report(df, pos, cost, per_year=252, label=""):
    out = {}
    for name, (a, b) in {"validate_2012_2021": VALIDATE, "discover_2022_2026": DISCOVER, "full": ("2012-01-01", "2026-12-31")}.items():
        eq, n = backtest(df, pos, cost, a, b)
        m = metrics(eq, per_year); m["trades"] = n
        m["exposure"] = float(pos.reindex(df.loc[a:b].index).fillna(0).abs().mean())
        out[name] = m
    return out

def fmt(m):
    return " | ".join(f"{k}: {v['total']*100:+.0f}% cagr {v['cagr']*100:.1f}% dd {v['maxdd']*100:.0f}% sh {v['sharpe']:.2f} n {v['trades']} exp {v['exposure']*100:.0f}%" for k, v in m.items())

def tstat(x):
    x = pd.Series(x).dropna()
    return x.mean() / (x.std() / np.sqrt(len(x))) if len(x) > 2 and x.std() > 0 else np.nan

def rsi(c, n):
    d = c.diff(); up = d.clip(lower=0).ewm(alpha=1 / n, adjust=False).mean(); dn = (-d.clip(upper=0)).ewm(alpha=1 / n, adjust=False).mean()
    return 100 - 100 / (1 + up / dn)
