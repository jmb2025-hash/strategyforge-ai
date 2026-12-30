"""Builds app library entries (resources/library/<id>.json) from the engine sweep output."""
import json, re, sys
sweep, plans_dir, out_dir = sys.argv[1], sys.argv[2], sys.argv[3]
B = json.load(open('/tmp/claude-0/s/090156053426/scratchpad/research/out/benchmarks.json'))
rows = {}
for line in open(sweep):
    line = line.strip()
    m = re.match(r'SWEEP (\S+) (\S+) ret=(-?[\d.]+)% dd=(-?[\d.]+)% positions=(\d+) win=(\S+?)%?\s', line + ' ')
    if m: rows.setdefault(m[1], {})[m[2]] = m
META = {
  'btc-momentum-trend': dict(name='Bitcoin momentum trend', first=2014, sel='2014-2021', bench='BTC-USD', label='BTC',
     summary='Holds BTC while it is above its 100-day average and higher than 30 days ago; otherwise waits in cash. Chosen on 2014-2021 and tested unseen on 2022-2026: it made money while holding BTC was flat, with less than half the worst drop.'),
  'eth-momentum-trend': dict(name='Ethereum momentum trend', first=2018, sel='2018-2021', bench='ETH-USD', label='ETH',
     summary='The same momentum-and-trend rule on ETH: holds it while above its 100-day average and higher than 30 days ago. In 2022-2026, when holding ETH lost more than half, this rule finished well ahead.'),
  'large-cap-momentum-leaders': dict(name='Large-cap momentum leaders', first=2012, sel='2012-2021', bench='31 caps', label='the 31 stocks held equally',
     summary="Owns the 5 strongest of 31 large US companies by 6-month gain (above their 200-day average), re-picked every 42 trading days. Uses the new ranking: the biggest gainers get the free slots. Stock momentum held up in both 2012-2021 and the unseen 2022-2026."),
  'large-cap-news-gap': dict(name='Large-cap news gap momentum', first=2012, sel='2012-2021', bench='SPY', label='SPY',
     summary='Buys a large US stock after a news gap: it opened 4% or more above the prior close on over twice its normal volume and held the gain into the close. Holds 40 trading days, up to 5 at a time. Big surprises such as earnings tend to keep drifting the same way for weeks.'),
  'qqq-trend-band': dict(name='Nasdaq 100 trend band', first=2012, sel='2012-2021', bench='QQQ', label='QQQ',
     summary='Holds QQQ above its 200-day average (buys 1% above it, sells 3% below it, so small wiggles do not trade). Gives up some return in strong years in exchange for avoiding most of the deep drops: in 2022-2026 its worst drop was less than half of buy-and-hold.'),
}
STOCKS = "Real daily history from Yahoo Finance (split- and dividend-adjusted) to December 29, 2026, replayed in this app's backtest engine with its default stock costs (0.1% spread, 2 bps slippage), $10,000 start for each period."
CRYPTO = "Real daily history (Bitstamp BTC/USD, Yahoo ETH/USD) to December 29, 2026, replayed in this app's backtest engine with its default crypto costs (0.2% spread, 2 bps slippage), $10,000 start for each period."
for pid, meta in META.items():
    r = rows[pid]; plan = json.load(open(f'{plans_dir}/{pid}.json'))
    crypto = plan['metadata']['assetClass'] == 'CRYPTO'
    b = B[meta['bench']]
    def res(period_label, key):
        m = r[key]; return {'period': period_label, 'returnPercent': m[3], 'maxDrawdownPercent': m[4], 'trades': int(m[5]), 'winRatePercent': m[6] if m[6] != '-' else '-'}
    results = [res(f"{meta['first']}-2026", 'ALL'), res(f"{meta['sel']} (rules chosen here)", 'selection'), res('2022-2026 (never used to choose the rules)', 'unseen')]
    results += [res(str(y), str(y)) for y in range(meta['first'], 2027)]
    back = (CRYPTO if crypto else STOCKS) + f" For comparison, holding {meta['label']} made {b['unseen'][0]:+.0f}% in 2022-2026 with a {b['unseen'][1]:.0f}% worst drop."
    doc = {'id': pid, 'name': meta['name'], 'summary': meta['summary'], 'backtest': back, 'results': results, 'plan': plan}
    json.dump(doc, open(f'{out_dir}/{pid}.json', 'w'), indent=2, ensure_ascii=False); open(f'{out_dir}/{pid}.json', 'a').write('\n')
    print(pid, results[:3])
