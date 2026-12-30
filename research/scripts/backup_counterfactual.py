import pandas as pd, numpy as np, sys
D='/tmp/claude-0/s/090156053426/scratchpad/dchk/'
def load(s):
    df=pd.read_csv(D+s+'.csv'); df['date']=pd.to_datetime(df.timestamp,unit='s').dt.normalize(); df=df.drop_duplicates('date',keep='last'); return df.set_index('date')[['open','high','low','close']]
def rsi(c,n):
    d=c.diff(); up=d.clip(lower=0); dn=-d.clip(upper=0)
    au=up.ewm(alpha=1/n,adjust=False).mean(); ad=dn.ewm(alpha=1/n,adjust=False).mean()
    return 100-100/(1+au/ad)
CR=0.001+0.0002; EQ=0.0005+0.0002
log=[]
def fill(px,side,cost): return px*(1+cost) if side>0 else px*(1-cost)

def btc_trend(start,cash):
    b=load('BTC-USD'); b['TR']=b.close.rolling(100).mean()
    b=b[b.index>=pd.Timestamp(start)-pd.Timedelta(days=1)]
    qty=0;entry=None;pend=None;dates=list(b.index)
    for i,t in enumerate(dates):
        r=b.loc[t]
        if pend:
            if pend=='buy': px=fill(r.open,1,CR); qty=cash*0.95/px; cash-=qty*px; entry=px; log.append(('trend BUY',t.date(),round(px)))
            else: px=fill(r.open,-1,CR); cash+=qty*px; log.append(('trend SELL',t.date(),round(px))); qty=0
            pend=None
        if qty and r.low<=entry*0.7: px=entry*0.7; cash+=qty*fill(px,-1,CR); qty=0; log.append(('trend STOP',t.date()))
        if t<pd.Timestamp(start): continue
        if not qty and r.close>r.TR: pend='buy'
        elif qty and r.close<r.TR: pend='sell'
    return cash+qty*b.close.iloc[-1]

def dip_rip(start,cash,qty,entry,shorts=True):
    b=load('BTC-USD'); b['TR']=b.close.rolling(40).mean(); b['E']=b.close.rolling(10).mean(); b['R']=rsi(b.close,2)
    b=b[b.index>=pd.Timestamp(start)]; pend=None; held=0 if qty==0 else 1; side=1 if qty else 0
    for t in b.index:
        r=b.loc[t]
        if pend:
            kind=pend; pend=None
            if kind in('long','short'):
                s=1 if kind=='long' else -1; px=fill(r.open,s,CR); eq=cash; qty=eq*0.95/px; side=s; entry=px; held=0
                cash = cash-qty*px if s>0 else cash+qty*px; log.append(('dip '+kind,t.date(),round(px)))
            else:
                px=fill(r.open,-side,CR); cash = cash+qty*px if side>0 else cash-qty*px - qty*entry*0.03*held/365
                log.append(('dip exit',t.date(),round(px),side)); qty=0; side=0
        if side:
            held+=1
            stop=entry*(1-0.08*side); tp=entry*(1+0.5*side)
            hit = (r.low<=stop) if side>0 else (r.high>=stop)
            if hit:
                px=min(r.open,stop) if side>0 else max(r.open,stop); px=fill(px,-side,CR)
                cash = cash+qty*px if side>0 else cash-qty*px; log.append(('dip STOP',t.date(),round(px),side)); qty=0; side=0; continue
            ex = (r.close>r.E) if side>0 else (r.close<r.E)
            if ex or held>=30: pend='exit'
        else:
            if r.close>r.TR and r.R<15: pend='long'
            elif shorts and r.close<r.TR and r.R>85: pend='short'
    last=b.close.iloc[-1]
    return cash+qty*last if side>=0 else cash-qty*last

def index_dip(start,cash):
    data={}
    for s in ('SPY','QQQ','IWM'):
        b=load(s); c=b.close
        b['TR']=c.rolling(50).mean(); b['R']=rsi(c,2); b['I']=b.low+0.2*(b.high-b.low)
        m=c.rolling(20).mean(); sd=c.rolling(20).std(ddof=0); b['BL']=m-2*sd; b['L10']=c.rolling(10).min(); b['E']=c.rolling(5).mean()
        data[s]=b[b.index>=pd.Timestamp(start)]
    dates=data['SPY'].index; pos={}; pend=[]
    def equity(t): return cash+sum(p['q']*data[s].loc[t].close for s,p in pos.items())
    for t in dates:
        newp=[]
        for (s,k) in pend:
            r=data[s].loc[t]
            if k=='buy' and len(pos)<3 and s not in pos:
                px=fill(r.open,1,EQ); eq=cash+sum(p['q']*data[x].loc[t].open for x,p in pos.items()); q=int(eq*0.32/px)
                if q>0 and q*px<=cash: cash-=q*px; pos[s]={'q':q,'e':px,'h':0}; log.append(('idx BUY',s,t.date(),round(px,2),q))
            elif k=='sell' and s in pos:
                px=fill(r.open,-1,EQ); cash+=pos[s]['q']*px; log.append(('idx SELL',s,t.date(),round(px,2))); del pos[s]
        pend=[]
        for s in list(pos):
            r=data[s].loc[t]; p=pos[s]; p['h']+=1
            if r.low<=p['e']*0.85: cash+=p['q']*fill(min(r.open,p['e']*0.85),-1,EQ); del pos[s]; log.append(('idx STOP',s,t.date())); continue
            if r.close>r.E or p['h']>=20: pend.append((s,'sell'))
        for s in ('SPY','QQQ','IWM'):
            r=data[s].loc[t]
            if s in pos: continue
            n=sum([r.R<10, r.close<r.I, r.close<r.BL, r.close<=r.L10])
            if r.close>r.TR and n>=2: pend.append((s,'buy'))
    return equity(dates[-1])

res={}
res['trend']=btc_trend('2026-10-06',1000.0)
res['dip_actual_rules_no_short']=dip_rip('2026-10-07',500-0.00573269*85525.91,0.00573269,85525.91,shorts=False)
res['dip_with_shorts']=dip_rip('2026-10-07',500-0.00573269*85525.91,0.00573269,85525.91,shorts=True)
res['index_dip']=index_dip('2026-10-23',10000.0)
for l in log: print(*l)
print({k:round(v,2) for k,v in res.items()})
