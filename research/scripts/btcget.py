"""Bitstamp BTC/USD daily candles since 2011 -> data/btc_bitstamp.csv"""
import json, time, urllib.request, csv, datetime as dt
rows = {}; start = 1313971200  # 2011-08-22
while True:
    url = f"https://www.bitstamp.net/api/v2/ohlc/btcusd/?step=86400&limit=1000&start={start}"
    d = json.load(urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"}), timeout=30))["data"]["ohlc"]
    if not d: break
    for c in d: rows[int(c["timestamp"])] = c
    last = int(d[-1]["timestamp"])
    if last <= start or len(d) < 2: break
    start = last + 86400
    time.sleep(0.5)
with open("data/btc_bitstamp.csv", "w", newline="") as f:
    w = csv.writer(f); w.writerow(["date", "open", "high", "low", "close", "volume"])
    for t in sorted(rows):
        c = rows[t]; w.writerow([dt.datetime.utcfromtimestamp(t).strftime("%Y-%m-%d"), c["open"], c["high"], c["low"], c["close"], c["volume"]])
print(len(rows))
