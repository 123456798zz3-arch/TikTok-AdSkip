# hope.py ФАЙЛЫ t… [-n=разбивок]: порог балла «до чтения». Место ниже порога мод не читает, если на него не указали слова
from many import *
n=int(opt.get('n','6')); BW=NAMES.index('barewords'); FULL=TX+([] if BW in TX else [BW])
def early_of(seed,cols):
    f=split(seed); ea=np.zeros(len(T))
    for g in range(5):
        at=f==g; (M,b),_,_=models(~at); ea[at]=X[at]@np.where(np.isin(range(len(NAMES)),cols),0,M)+b
    return ea
S=[fold_scores(i) for i in range(n)]; E1=[early_of(i,FULL) for i in range(n)]
by=collections.defaultdict(list)
for i,t in enumerate(T): by[t[0]].append(i)
near=(WORDS>=.3)|(X[:,[ix(n) for n in ('brand','mark','link')]]>0).any(1) # на страницах места рекламные слова или слова нашли место рядом: Scan.wake читает и отсеянные
for k,L in by.items():
    W=[i for i in L if told[i]]
    for i in L:
        if not told[i]: near[i]|=any(min(T[i][2],T[j][2])-max(T[i][1],T[j][1])>=.7*(T[j][2]-T[j][1]) for j in W)
real=(v>=.8)&~told&~synth
for H in (-2.4,-3.4,-4.4,-5.4,-6.4,-8.4,-99):
    Q=[]; opened=[]
    for (s,e),ea in zip(S,E1):
        shut=~told&(ea<H)&~near; z=s.copy(); z[shut]=-99; Q.append((z,e)); opened.append(np.mean([sum(1 for i in L if not told[i] and ea[i]>=H) for k,L in by.items() if group(k)=='лента']))
    show('порог %.1f, мест на ролик %.2f'%(H,np.mean(opened)),Q,~src)
low=[]
for (s,e),ea in zip(S,E1):
    for k in A:
        if '-' in k or k not in by: continue
        for a,b in A[k]:
            C=[i for i in by[k] if real[i] and iou(T[i][1],T[i][2],a,b)>=.8]
            if C: low.append((max(ea[i] for i in C),k,a))
c=collections.defaultdict(list)
for x,k,a in low: c[(k,a)].append(x)
print('слабейшие настоящие, лучший вариант до чтения:',' '.join('%s@%.0f:%.1f'%(k[0],k[1],np.mean(x)) for k,x in sorted(c.items(),key=lambda q:np.mean(q[1]))[:14]),'всего',len(c))
