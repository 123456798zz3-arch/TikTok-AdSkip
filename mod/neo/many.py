# many.py ФАЙЛЫ t… [-x=приметы] [-n=разбивок] [-o=куда]: сравнение на многих случайных разбивках роликов, среднее по ним. Одна разбивка шумит: место на грани решает случай
import sys,os,zlib; os.environ.setdefault('OMP_NUM_THREADS','2'); sys.path.insert(0,'mod/neo')
from duo import *
files=[p for p in sys.argv[1:] if not p.startswith('-')]
src=np.concatenate([np.full(sum(1 for l in lines(p) if l.startswith('P\t')),'b-' in p.split('/')[-1].split('\\')[-1]) for p in files])
ix=NAMES.index; OVER=ix('over'); LEN=ln; OUTER=X[:,ix('outer')]>0; WORDS=X[:,ix('words')]
# Без единого доказательства место рекламой не бывает, как в Traits.proof
PROOF=(WORDS>=.6)|(X[:,[ix(n) for n in ('brand','mark','link','promo','paid')]]>0).any(1)|(X[:,[ix(n) for n in ('perfect','ending','over')]]>.3).any(1)
LAST=X[:,ix('tail')]>0
def base_of(k): return k.split('-')[1] if '-' in k else k
def split(seed): return np.array([zlib.crc32(('%s/%d'%(base_of(k),seed)).encode())%5 for k in key])
def choose(score,edge,rows,least=2,safe=3,scene=2,near=4,far=1,k=.1,cut=1):
    """выбор мест, как в Scan.choose: сначала вставки, крайние сцены в запасе. У края ролика край рекламы переносим на ближайшую склейку, как в Scan.cut"""
    need=least-safe*X[:,OVER]*~told+scene*OUTER+99*(~PROOF); by=collections.defaultdict(list); R={q:[] for q in D}
    for i in np.where((LEN>=1.2)&(LEN<=22)&rows)[0]: by[key[i]].append(i)
    for q,L in by.items():
        L.sort(key=lambda i:(OUTER[i],-score[i])); taken=[]; free=lambda i: not any(min(T[i][2],b)>max(T[i][1],a) for a,b in taken)
        for i in L:
            if score[i]<need[i] or not free(i): continue
            if OUTER[i]:
                C=[j for j in L if OUTER[j] and (abs(T[j][2]-T[i][2])<.1 or abs(T[j][1]-T[i][1])<.1) and free(j)]; most=max(WORDS[j] for j in C); j=min([j for j in C if WORDS[j]>=.95*most],key=lambda j:LEN[j])
            else:
                C=[j for j in L if not OUTER[j] and iou(T[i][1],T[i][2],T[j][1],T[j][2])>=.45 and (told[j] and score[j]>=need[j] or score[j]>=max(need[i],score[i])-near) and free(j)]
                j=max(C,key=lambda j: edge[j]+max(-far if told[j] else -99,k*(score[j]-score[i])))
                C=[o for o in L if OUTER[o] and free(o) and (LAST[o] and T[j][2]>T[o][2]-.1 and 0<T[j][1]-T[o][1]<=cut or not LAST[o] and T[j][1]<.1 and 0<T[o][2]-T[j][2]<=cut)]
                if C: j=min(C,key=lambda o:LEN[o])
            taken.append((T[j][1],T[j][2])); R[q].append((T[j][1],T[j][2]))
    return R
def count(R):
    out={}
    for g in ('лента','свои','dev','devfz','hold','holdfz'):
        tot=ok=good=bad=0
        for k in R:
            if group(k)!=g: continue
            for a,b in A.get(k,[]):
                q=max([iou(x,y,a,b) for x,y in R[k]]+[0]); tot+=1; ok+=q>=.5; good+=q>=.8
            for a,b in R[k]: bad+=not any(min(b,y)-max(a,x)>.3*min(b-a,y-x) for x,y in A.get(k,[])+N.get(k,[]))
        out[g]=(ok,good,bad,tot)
    return out
def fold_scores(seed):
    f=split(seed); s=np.zeros(len(T)); e=np.zeros(len(T))
    for g in range(5):
        at=f==g; s[at],e[at],_=apply(models(~at),at)
    s[told]+=1.2; return s,e
def error(R):
    """ошибка краёв там, где разметка до кадра: доля до 0.1 с, до 0.2 с, сколько дальше 0.6 с, средняя; пропуск считаем за 2 с"""
    z=[]
    for q in FINE:
        for a,b in A.get(q,[]):
            g=max([(iou(x,y,a,b),x,y) for x,y in R.get(q,[])]+[(0,0,0)]); z.append(2 if g[0]<.3 else min(2,max(abs(g[1]-a),abs(g[2]-b))))
    z=np.array(z); return (z<=.101).mean()*100,(z<=.21).mean()*100,((z>.6)&(z<2)).sum(),z.mean()
FINE={k for k,w in zip(key,whole) if w and group(k) in ('лента','свои')}
def show(name,S,rows,**kw):
    L=[choose(s,e,rows,**kw) for s,e in S]; C=[count(R) for R in L]; line='%-34s'%name
    for g in ('лента','свои','dev','devfz','hold','holdfz'): m=np.mean([c[g] for c in C],0); line+=' | %s %.1f/%.1f лож %.1f'%(g,m[0],m[1],m[2])
    print(line+' | края до 0.1 с %.0f%%, до 0.2 с %.0f%%, дальше 0.6 с %.1f, ошибка %.3f с'%tuple(np.mean([error(R) for R in L],0)),flush=True); return C
if __name__=='__main__':
    n=int(opt.get('n','6')); S=[fold_scores(i) for i in range(n)]
    if 'o' in opt: np.savez(opt['o'],S=np.array(S))
    show(opt.get('m','')+' обычные',S,~src); show(opt.get('m','')+' без названий',S,src)
