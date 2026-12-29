# watch.py ФАЙЛЫ… [-most=секунд]: строки L из Run -Dlive=0 против разметки. Зритель открыл ролик и смотрит с начала, найденное приходит по ходу.
# Сколько рекламы он увидел и сколько сюжета потерял. -most: ошибка, если вместе за все файлы вышло больше
import sys; sys.path.insert(0,'mod/neo')
from score import A,N
EARLY=.12; FRAME=1/30
def view(log,ads,free):
    """log: [(когда, [(начало, конец)…])…]. Ответ: сколько видно от каждой рекламы и сколько пропущено сюжета"""
    see=[0]*len(ads); cut=pos=clock=0; i=0; now=[]; done=set()
    while pos<max(b for a,b in ads)+40 and clock<900:
        while i<len(log) and log[i][0]<=clock: now=log[i][1]; i+=1
        jump=next((s for s in now if s not in done and s[0]-EARLY<=pos<s[1]-.35),None)
        if jump:
            done.add(jump); a=pos+.07; cut+=max(0,jump[1]-a-sum(max(0,min(jump[1],y)-max(a,x)) for x,y in ads+free)); pos=jump[1]
            continue
        for k,(a,b) in enumerate(ads): see[k]+=FRAME*(a<=pos<b)
        pos+=FRAME; clock+=FRAME
    return see,cut
def main():
    most=next((float(a[6:]) for a in sys.argv[1:] if a.startswith('-most=')),None); total=0
    for f in [a for a in sys.argv[1:] if not a.startswith('-')]:
        S=[]; C=[]; bad=[]
        for l in open(f,encoding='utf8'):
            q=l.rstrip('\n').split('\t')
            if q[0]!='L' or q[1] not in A: continue
            log=[(float(t),[tuple(map(float,y.split('-'))) for y in s.split(',') if y]) for t,s in (x.split(':') for x in q[2].split())]
            see,cut=view(log,[tuple(x) for x in A[q[1]]],[tuple(x) for x in N.get(q[1],[])]); S+=see; C.append(cut)
            bad+=['%s@%.0f видно %.1f'%(q[1],A[q[1]][k][0],v) for k,v in enumerate(see) if v>.35]+(['%s сюжет -%.1f'%(q[1],cut)] if cut>.6 else [])
        total+=sum(S)+sum(C)
        print('реклам %d: видно %.2f с на каждую, до 0,1 с у %d, до 0,35 с у %d; сюжета потеряно %.2f с на ролик. Заметно: %s'%(len(S),sum(S)/len(S),sum(v<=.1 for v in S),sum(v<=.35 for v in S),sum(C)/len(C),', '.join(sorted(bad))))
    print('вместе %.1f с'%total)
    if most is not None and total>most: print('ХУЖЕ, чем было: не больше %.1f'%most); return 1
if __name__=='__main__': sys.exit(main())
