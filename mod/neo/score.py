# score.py ФАЙЛЫ… [-v] [-least=найдено,точно,ложных]: итог поиска (строки R) против разметки. -v: перечислить промахи и ложные. -least: ошибка, если лента разобрана хуже
# Разметка: labels.txt реклама, neutral.txt спорные места, за которые не ругаем
import sys,collections,gzip
def lines(p): return gzip.open(p,'rt',encoding='utf8') if p.endswith('.gz') else open(p,encoding='utf8')
def table(p):
    T=collections.defaultdict(list)
    for l in open(p,encoding='utf8'):
        q=l.rstrip('\n').split('\t')
        if len(q)==3: T[q[0]].append([float(q[1]),float(q[2])])
    return dict(T)
A=table('mod/neo/labels.txt'); N=table('mod/neo/neutral.txt')
def iou(a,b,x,y): return max(0,min(b,y)-max(a,x))/max(1e-6,max(b,y)-min(a,x))
def group(k): return 'лента' if k.isdigit() else k.split('-')[0] if '-' in k else 'свои'
def load(files):
    R={}; S={}; P=collections.defaultdict(list)
    for f in files:
        for l in lines(f):
            q=l.rstrip('\n').split('\t')
            if q[0]=='R' and len(q)>2: R[q[1]]=[tuple(map(float,s.split('-'))) for s in q[2].split()]
            elif q[0]=='S': S[q[1]]=q
            elif q[0]=='P': P[q[1]].append(q)
    return R,S,P
def rate(R,out=False):
    G=collections.defaultdict(list); T={}
    for k in R: G[group(k)].append(k)
    for g in ('лента','свои','dev','devfz','hold','holdfz'):
        if g not in G: continue
        tot=ok=good=0; miss=[]; bad=[]
        for k in sorted(G[g]):
            for a,b in A.get(k,[]):
                tot+=1; L=[(iou(x,y,a,b),x,y) for x,y in R[k]]; q=max(L+[(0,0,0)]); ok+=q[0]>=.5; good+=q[0]>=.8
                if q[0]<.8: miss.append('%s %.1f-%.1f%s'%(k,a,b,' -> %.1f-%.1f'%q[1:] if q[0] else ''))
            for a,b in R[k]:
                if not any(min(b,y)-max(a,x)>.3*min(b-a,y-x) for x,y in A.get(k,[])+N.get(k,[])): bad.append((k,a,b))
        print('%-7s вставок %d из %d, точно %d; ложных %d в %d роликах из %d'%(g,ok,tot,good,len(bad),len(set(x[0] for x in bad)),len(G[g])))
        if out: print('   не точно:',', '.join(miss)); print('   ложные:',', '.join('%s %.1f-%.1f'%x for x in bad))
        T[g]=(ok,good,len(bad))
    return T
if __name__=='__main__':
    R,S,P=load([a for a in sys.argv[1:] if not a.startswith('-')]); T=rate(R,'-v' in sys.argv)
    for a in sys.argv[1:]:
        if a.startswith('-least='):
            ok,good,bad=map(int,a[7:].split(',')); now=T['лента']; sys.exit(0 if now[0]>=ok and now[1]>=good and now[2]<=bad else 1)
    for g in ('лента','свои'):
        Q=[q for k,q in S.items() if group(k)==g]; n=len(Q)
        if Q: print(g,'страниц до обхода %.1f, всего %.1f на ролик %.0f с; мс %.0f; сбои %s'%(sum(int(q[3]) for q in Q)/n,sum(int(q[4]) for q in Q)/n,sum(float(q[2]) for q in Q)/n,sum(float(q[5]) for q in Q)/n,[q[1] for q in Q if q[6]]))
