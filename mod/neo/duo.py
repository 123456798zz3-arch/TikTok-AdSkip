# duo.py ФАЙЛЫ t…: отдельная оценка мест из монтажа и мест, найденных словами, и выбор точных краёв. Проверка на роликах, которых веса не видели
import sys,json,collections,numpy as np; sys.path.insert(0,'mod/neo')
from score import A,N,iou,group,rate,lines
from sklearn.linear_model import LogisticRegression
S=open('mod/neo/app/adskip/Traits.java',encoding='utf8').read(); arr=lambda n: S.split(n+' = {')[1].split('}')[0].replace('"','').replace('\n','').replace(' ','').split(',')
NAMES=arr('NAMES'); EDGES=arr('EDGES'); T=[]; D={}
opt={a[1:2]:a[3:] for a in sys.argv[1:] if a.startswith('-') and '=' in a}
for p in sys.argv[1:]:
    if p.startswith('-'): continue
    for l in lines(p):
        q=l.rstrip('\n').split('\t')
        if q[0]=='S': D[q[1]]=float(q[2])
        elif q[0]=='P': T.append((q[1],float(q[2]),float(q[3]),int(q[6]),np.array(list(map(float,q[7].split()))),q[8],np.array(list(map(float,q[10].split()))),q[9].split()))
pad=lambda L,n: np.array([np.r_[x,np.zeros(n-len(x))] for x in L]); X=pad([t[4] for t in T],len(NAMES)); E=pad([t[6] for t in T],len(EDGES)); told=np.array([t[3]==2 for t in T]); key=np.array([t[0] for t in T])
foldof=lambda k:(int(k) if k.isdigit() else int(k.split('-')[1]) if '-' in k else sum(map(ord,k)))%5
fold=np.array([foldof(k) for k in key]); synth=np.array(['-' in k for k in key]); own=np.array([group(k)=='свои' for k in key])
v=np.array([max([iou(t[1],t[2],a,b) for a,b in A.get(t[0],[])]+[0]) for t in T]); ln=np.array([t[2]-t[1] for t in T])
err=np.array([min([abs(t[1]-a)+abs(t[2]-b) for a,b in A.get(t[0],[])]+[99]) for t in T]); whole=np.array([len(t[6])==len(EDGES) for t in T]) # на сколько секунд ошибаются края; whole: запись сделана с нынешними приметами краёв
touch=np.array([any(min(t[2],b)-max(t[1],a)>.15*(t[2]-t[1]) for a,b in A.get(t[0],[])) for t in T]); neu=np.array([any(min(t[2],b)-max(t[1],a)>.3*(t[2]-t[1]) for a,b in N.get(t[0],[])) for t in T])
TX=[NAMES.index(n) for n in ('words','brand','mark','name','link','talk','fresh','stuck','sum','empty','leak','barewords')]
def fit(X,y,use,w,C,shift):
    """Веса и сдвиг; shift: лишние столбцы, которые берут на себя разницу наборов"""
    Q=np.c_[X,shift]; mu,sd=Q[use].mean(0),Q[use].std(0)+1e-6; m=LogisticRegression(C=C,max_iter=4000).fit((Q[use]-mu)/sd,y[use],sample_weight=w[use])
    q=m.coef_[0]/sd; b=m.intercept_[0]-(q*mu).sum(); return q[:X.shape[1]],b
def weights(y,use,pos,syn):
    w=np.ones(len(T)); c=collections.Counter((key[i],round(T[i][1]/3)) for i in np.where(use)[0])
    for i in np.where(use)[0]: w[i]=1/c[(key[i],round(T[i][1]/3))]**.5
    w[y]*=pos; w[synth]*=syn; return w
X[:,NAMES.index('short')]*=1-np.maximum(X[:,NAMES.index('head')],X[:,NAMES.index('tail')]) # в старых записях обучения коротким считалось и место, которое обрывает край ролика
for n in ('middle','late'): X[synth,NAMES.index(n)]=0 # в коротких роликах с наложенной рекламой её место задал я, о настоящем оно не говорит
if 'p' in opt: # проба: голос не может весить больше этого
    pr,bp=NAMES.index('promo'),NAMES.index('barepromo'); r=np.where(X[:,pr]>1e-6,X[:,bp]/np.maximum(X[:,pr],1e-6),0); X[:,pr]=np.minimum(X[:,pr],float(opt['p'])); X[:,bp]=r*X[:,pr]
if 'k' in opt: X[:,NAMES.index('talk')]=np.minimum(X[:,NAMES.index('talk')],float(opt['k']))
for n in opt.get('x','').split(','): # проба: без этих примет
    if n in NAMES: X[:,NAMES.index(n)]=0
    if n in EDGES: E[:,EDGES.index(n)]=0
base=(ln>=1.2)&(ln<=22)&~neu; shift=np.c_[synth*1.,own*1.]
EX=['exact','paused','sum','told','middle']; mx=[i for i,n in enumerate(NAMES) if n not in EX+['seen']]
tx=[NAMES.index(n) for n in ('words','brand','mark','name','link','talk','fresh','stuck','voice','promo','pause','mute','paid','short','long','head','tail','calm','area','both','fill','loose','usual','alien','sum','exact','paused','empty','leak','wide','perfect','gap','scenes','crowd')]
MARK=NAMES.index('mark'); PAID=NAMES.index('paid')
def models(tr):
    """Обучает три модели на части tr"""
    y=v>=.7; use=(y|~touch)&base&tr
    a=use&~told; q,b=fit(X[:,mx],y,a,weights(y,a,6,float(opt.get('s','.08'))),float(opt.get('c','.2')),shift); M=np.zeros(len(NAMES)); M[mx]=q; M[MARK]=max(M[MARK],7); M[PAID]=3 # отметка есть у одного ролика из двухсот, подобрать вес не на чем. 3: с ней вставка вероятнее раз в двадцать
    a=use&told; q,b2=fit(X[:,tx],y,a,weights(y,a,1,float(opt.get('u','.2'))),float(opt.get('d','.1')),shift); W=np.zeros(len(NAMES)); W[tx]=q; W[MARK]=max(W[MARK],7); W[PAID]=2
    # края: среди вариантов одной вставки лучшие против остальных. Учим только там, где есть все приметы краёв
    e=(v>=.45)&base&tr&whole; good=np.zeros(len(T),bool)
    best={}
    for i in np.where(e)[0]:
        k=(key[i],max(range(len(A[key[i]])),key=lambda j:iou(T[i][1],T[i][2],*A[key[i]][j]))); best.setdefault(k,[]).append(i)
    w=np.zeros(len(T)); use2=np.zeros(len(T),bool)
    for k,L in best.items():
        least=min(err[i] for i in L)
        if least>.8 or max(err[i] for i in L)<least+.15: continue
        for i in L: use2[i]=True; good[i]=err[i]<=least+.3; w[i]=1/len(L)**.5 # от .2 до .4 средняя ошибка края на незнакомых роликах одинаково мала, строже и мягче хуже
    q,b3=fit(E,good,use2,w,float(opt.get('f','.1')),shift[:, :1]*0)
    return (M,b),(W,b2),(q,b3)
def apply(mod,at):
    (M,b),(W,b2),(Q,b3)=mod; s=np.where(told[at],X[at]@W+b2,X[at]@M+b); early=np.where(told[at],0,X[at]@np.where(np.isin(range(len(NAMES)),TX),0,M)+b); return s,E[at]@Q+b3,early
def pick(score,edge,th,near=4):
    R={k:[] for k in D}; I=collections.defaultdict(list); by=collections.defaultdict(list)
    for i in np.where((score>=th-near)&base|(score>=th)&(ln>=1.2)&(ln<=22))[0]: by[key[i]].append(i)
    for k,L in by.items():
        L.sort(key=lambda i:-score[i]); taken=[]
        for i in L:
            if score[i]<th: break
            if any(min(T[i][2],b)>max(T[i][1],a) for a,b in taken): continue
            C=[j for j in L if iou(T[i][1],T[i][2],T[j][1],T[j][2])>=.45 and score[j]>=max(th-near,score[i]-near) and not any(min(T[j][2],b)>max(T[j][1],a) for a,b in taken)]
            j=max(C,key=lambda j:edge[j]+.3*(score[j]-score[i])); taken.append((T[j][1],T[j][2])); R[k].append((T[j][1],T[j][2])); I[k].append(j)
    return R,I
if __name__=='__main__':
    s=np.zeros(len(T)); e=np.zeros(len(T)); early=np.zeros(len(T))
    for g in range(5):
        m=models(fold!=g); at=fold==g; s[at],e[at],early[at]=apply(m,at)
    full=models(np.ones(len(T),bool))
    for n,(q,b),L in (('монтаж',full[0],NAMES),('слова',full[1],NAMES),('края',full[2],EDGES)): print(n,'сдвиг %.2f'%b,' '.join('%s %.2f'%(L[i],q[i]) for i in np.argsort(-abs(q*(E if L is EDGES else X).std(0))) if abs(q[i])>1e-6))
    for th in map(float,opt.get('t','0,1,2').split(',')):
        print('== порог',th); R,I=pick(s,e,th); rate(R,'-v' in sys.argv)
        if '-v' in sys.argv:
            for k in sorted(I):
                for i in I[k]:
                    if group(k) in ('лента','свои') and not touch[i] and not neu[i]:
                        W=full[1][0] if told[i] else full[0][0]; print('   %s %.1f-%.1f %.1f %s | %s | %s'%(k,T[i][1],T[i][2],s[i],'слова' if told[i] else 'монтаж',' '.join('%s %.1f'%(NAMES[j],W[j]*X[i][j]) for j in np.argsort(-abs(W*X[i]))[:8]),T[i][5][:80]))
