# strip.py ИТОГ.png КЛЮЧ:СЕКУНДА[:шаг] …: по 14 уменьшенных кадров вокруг секунды, для разметки до кадра. Шаг по умолчанию 1/30 с, сама секунда подписана красным
import sys,zlib,struct,os,numpy as np
from PIL import Image,ImageDraw
def load(k):
    """времена и кадры ролика ленты (.th) или своей записи (.npy и .t)"""
    p='mod/neo/feed/%s.th'%k
    if not os.path.exists(p):
        t=np.fromfile('mod/neo/like/%s.t'%k,'f8'); return t,np.fromfile('mod/neo/like/%s.npy'%k,'u1').reshape(len(t),-1,40,3)
    a=zlib.decompress(open(p,'rb').read())
    # высота кадра в файле не записана: подходит та, при которой время идёт с нуля и только вперёд
    for h in range(20,91):
        size=8+120*h
        if len(a)%size: continue
        t=np.array([struct.unpack_from('>d',a,i)[0] for i in range(0,len(a),size)]); d=np.diff(t[:50])
        if len(t)>2 and abs(t[0])<.2 and (d>0).all() and (d<1.5).all(): break
    else: sys.exit('не разобрал '+p)
    # каждый кадр записан разницей с предыдущим
    b=np.frombuffer(a,'u1').reshape(len(t),size)[:,8:]; return t,np.cumsum(b,0,'u8').astype('u1').reshape(len(t),h,40,3)
if __name__=='__main__':
    rows=[]; C={}
    for q in sys.argv[2:]:
        p=q.split(':'); k,c=p[0],float(p[1]); step=float(p[2]) if len(p)>2 else 1/30; C[k]=t,F=C.get(k) or load(k)
        h=F.shape[1]*2; W=Image.new('RGB',(14*84+70,h+15)); D=ImageDraw.Draw(W); D.text((2,10),'%s\n%.2f'%(k,c),fill='yellow')
        for i in range(14):
            z=(round(c*30)+.5)/30+(i-7)*step; j=max(0,min(len(t)-1,np.searchsorted(t,z+1e-4,'right')-1)); x=70+i*84
            W.paste(Image.fromarray(F[j]).resize((80,h),0),(x,13)); D.text((x,0),'%.2f'%(z-.5/30),fill='red' if i==7 else 'white')
        rows.append(W)
    O=Image.new('RGB',(max(w.width for w in rows),sum(w.height for w in rows))); y=0
    for w in rows: O.paste(w,(0,y)); y+=w.height
    O.save(sys.argv[1]); print(*O.size)
