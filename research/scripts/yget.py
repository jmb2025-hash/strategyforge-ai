"""Download daily OHLCV, dividends and splits from Yahoo Finance chart API into data/yahoo/<SYM>.csv."""
import csv, json, os, sys, time, urllib.request, urllib.parse
OUT = os.path.join(os.path.dirname(__file__), "..", "data", "yahoo")
os.makedirs(OUT, exist_ok=True)
P1, P2 = 1293840000, int(time.time())  # 2011-01-01 .. now

def get(sym):
    url = f"https://query1.finance.yahoo.com/v8/finance/chart/{urllib.parse.quote(sym)}?period1={P1}&period2={P2}&interval=1d&events=div%7Csplit&includeAdjustedClose=true"
    for i in range(5):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
            return json.load(urllib.request.urlopen(req, timeout=30))
        except Exception as e:
            err = e; time.sleep(2 + 3 * i)
    raise err

def save(sym):
    path = os.path.join(OUT, sym.replace("^", "_").replace("=", "_") + ".csv")
    if os.path.exists(path) and os.path.getsize(path) > 1000: return "cached"
    r = get(sym)["chart"]["result"][0]
    ts = r.get("timestamp") or []
    q = r["indicators"]["quote"][0]; adj = r["indicators"].get("adjclose", [{}])[0].get("adjclose", [None] * len(ts))
    ev = r.get("events", {}); div = {int(k): v["amount"] for k, v in ev.get("dividends", {}).items()}
    spl = {int(k): v["numerator"] / v["denominator"] for k, v in ev.get("splits", {}).items()}
    gmt = r["meta"].get("gmtoffset", 0)
    import datetime as dt
    day = lambda t: dt.datetime.utcfromtimestamp(t + gmt).strftime("%Y-%m-%d")
    dd = {}; ss = {}
    for t, a in div.items(): dd[day(t)] = dd.get(day(t), 0) + a
    for t, a in spl.items(): ss[day(t)] = a
    with open(path, "w", newline="") as f:
        w = csv.writer(f); w.writerow(["date", "open", "high", "low", "close", "adjclose", "volume", "dividend", "split"])
        for i, t in enumerate(ts):
            if q["close"][i] is None: continue
            d = day(t)
            w.writerow([d, q["open"][i], q["high"][i], q["low"][i], q["close"][i], adj[i], q["volume"][i] or 0, dd.get(d, 0), ss.get(d, "")])
    return f"{len(ts)} rows from {day(ts[0]) if ts else '-'}"

if __name__ == "__main__":
    syms = [s for a in sys.argv[1:] for s in (open(a[1:]).read().split() if a.startswith("@") else [a])]
    for s in syms:
        try: print(s, save(s), flush=True)
        except Exception as e: print(s, "FAILED", e, flush=True)
        time.sleep(0.3)
