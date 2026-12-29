# like.py НУЖНО НАЙДЕНО: совпадает ли найденная реклама с тем, что должно найтись. Разница в один кадр глазу не видна и не считается
import sys
def load(p):
    R={}
    for l in open(p,encoding='utf8'):
        q=l.replace('\t',' ').split(); R[q[0]]=sorted(tuple(map(float,x.split('-'))) for x in q[1:])
    return R
want,got=load(sys.argv[1]),load(sys.argv[2]); good=0
for k in want:
    g=got.get(k); ok=g is not None and len(g)==len(want[k]) and all(abs(a-b)<.05 for x,y in zip(want[k],g) for a,b in zip(x,y)); good+=ok
    if not ok: print('%s: нужно %s, найдено %s'%(k,want[k],'ничего' if g is None else g))
print(good)
sys.exit(good!=len(want))
