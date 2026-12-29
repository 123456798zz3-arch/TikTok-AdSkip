# hold.py ФАЙЛЫ t… [-n=]: сколько находим и сколько ложных при разных порогах, среднее по разбивкам. Ролики, где ошибаемся чаще всего
from many import *
n=int(opt.get('n','6')); S=[fold_scores(i) for i in range(n)]
for th in (1,1.5,2,2.5,3): show('порог %.2f'%th,S,~src,least=th)
if '-v' in sys.argv:
    bad=collections.Counter(); miss=collections.Counter()
    for s,e in S:
        R=choose(s,e,~src)
        for k in R:
            if group(k) not in ('лента','свои'): continue
            for a,b in R[k]:
                if not any(min(b,y)-max(a,x)>.3*min(b-a,y-x) for x,y in A.get(k,[])+N.get(k,[])): bad['%s ~%d'%(k,round((a+b)/6)*3)]+=1
            for a,b in A.get(k,[]):
                if max([iou(x,y,a,b) for x,y in R[k]]+[0])<.5: miss['%s %.1f-%.1f'%(k,a,b)]+=1
    print('ложные',bad.most_common(30)); print('пропущенные',miss.most_common(30))
