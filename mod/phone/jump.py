# jump.py ЗАПИСЬ.mp4 ИТОГ.png [секунда …]: что было на экране вокруг каждого пропуска, все новые кадры подряд и сколько каждый стоял.
# Запись делает rec.sh. Без секунд пропуски находятся сами, по уведомлению «Реклама пропущена». Видно, не мелькнула ли реклама и не потерялся ли сюжет
import av,sys,numpy as np
from PIL import Image,ImageDraw
def frames():
    with av.open(sys.argv[1]) as c:
        for f in c.decode(video=0): yield float(f.pts*f.time_base),f
def pill(f):
    """тёмное уведомление с белой надписью: сверху ровный тёмный цвет, в строке надписи буквы и просвет перед «Вернуть»"""
    g=f.to_ndarray(format='gray').astype(float); h,w=g.shape; X=lambda a,b:slice(int(w*a),int(w*b)); y=int(h*.1515); top=g[int(h*.1435)-1:int(h*.1435)+2,X(.2,.76)]
    return top.mean()<70 and top.std()<16 and g[y-3:y+7,X(.488,.52)].max(0).mean()>200 and g[y-3:y+7,X(.592,.622)].mean()<70 and g[y-3:y+7,X(.632,.638)].max(0).mean()>130
at=[float(a) for a in sys.argv[3:]]
if not at:
    seen=[(t,pill(f)) for t,f in frames()]; last=-9
    for i,(t,on) in enumerate(seen):
        # уведомление стоит три секунды, а тёмное место в самом ролике обычно меньше
        if on and t-last>2 and np.mean([x for u,x in seen[i:] if u<t+1.5])>.9: at.append(t); last=t
        elif on: last=t
B={a:[] for a in at}
for t,f in frames():
    for a in at:
        if a-.45<=t<=a+.55: B[a].append((t,f.to_image()))
rows=[]
for a,L in B.items():
    K=[]; last=None
    for t,i in L:
        g=np.asarray(i.convert('L').resize((54,117)),float)[18:98,:44]
        if last is None or np.abs(g-last).mean()>.35: K.append((t,i)); last=g
    W=Image.new('RGB',(16*137,((len(K)+15)//16)*306+4),'red'); D=ImageDraw.Draw(W); D.rectangle((0,0,W.width,W.height-5),fill='black')
    for n,(t,i) in enumerate(K):
        x,y=n%16*137,n//16*306; hold=(K[n+1][0] if n+1<len(K) else a+.55)-t; W.paste(i.resize((135,292)),(x,y+12)); D.text((x,y),'%.2f +%d ms'%(t,hold*1000),fill='yellow' if hold>.07 else 'white')
    rows.append(W)
if not rows: sys.exit('пропусков на записи нет')
O=Image.new('RGB',(rows[0].width,sum(w.height for w in rows))); y=0
for w in rows: O.paste(w,(0,y)); y+=w.height
O.save(sys.argv[2]); print('пропуски на',*['%.2f'%a for a in at])
