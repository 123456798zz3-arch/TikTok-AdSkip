# case.py ЖАЛОБА.zip КЛЮЧ: из присланной жалобы делает запись mod/neo/like/КЛЮЧ.case, на которой поиск повторяется на ПК.
# Дальше: java … app.adskip.Run mod/neo/like/КЛЮЧ.case. Кадры уменьшаются тем же способом, что в Tiny.java, надписи и речь берутся из report.txt
import sys,struct,re,zipfile,tempfile,os,numpy as np,av
z,key=sys.argv[1:3]; Z=zipfile.ZipFile(z); txt=Z.read('report.txt').decode('utf-8-sig').replace('\r',''); W=40; O='mod/neo/like/'+key
def cells(p,high):
    h,w=p.shape; y=np.arange(high)*h//high; x=np.arange(W)*w//W
    s=np.add.reduceat(np.add.reduceat(p.astype('i8'),y,0),x,1); n=np.diff(np.r_[y,h])[:,None]*np.diff(np.r_[x,w])[None]
    return (s*256+n//2)//n
def small(f):
    w,h=f.width,f.height; a=f.to_ndarray(format='yuv420p'); high=max(12,min(90,int(np.floor(np.float32(W)*h/w+.5)))); cw,ch=(w+1)//2,(h+1)//2
    flat=a.reshape(-1); Y=a[:h,:w]; U=flat[w*h:w*h+cw*ch].reshape(ch,cw); V=flat[w*h+cw*ch:w*h+2*cw*ch].reshape(ch,cw)
    c=1.164*(cells(Y,high)/256-16); b=cells(U,high)/256-128; r=cells(V,high)/256-128
    return np.clip(np.floor(np.stack([c+1.793*r,c-.213*b-.533*r,c+2.112*b],-1)+.5),0,255).astype('u1')
if 'video.mp4' not in Z.namelist(): sys.exit('в жалобе нет видео')
with tempfile.TemporaryDirectory() as d:
    p=os.path.join(d,'v.mp4'); open(p,'wb').write(Z.read('video.mp4')); T=[]; S=[]
    with av.open(p) as c:
        v=c.streams.video[0]; first=v.start_time or 0; length=float(c.duration or 0)/av.time_base
        for f in c.decode(v): T.append(float((f.pts-first)*v.time_base)); S.append(small(f))
n=max(1,int(length*30)); T=np.array(T); at=np.clip(np.searchsorted(T,(np.arange(n)+.5)/30+1e-4,'right')-1,0,len(T)-1); high=S[0].shape[0]
np.stack([S[i] for i in at]).tofile(O+'.npy'); (np.arange(n)/30).astype('f8').tofile(O+'.t')
pages=[]
for l in txt.split('Надписи: секунда')[1].split('\n')[1:]:
    if not l.strip(): break
    p=l.split(' | '); pages.append((float(p[0].split()[0]),[(q.rsplit(' @',1)[0],*[float(v)/100 for v in q.rsplit(' @',1)[1].split(',')]) for q in p[1:]]))
if not pages: sys.exit('в отчёте нет прочитанных надписей: '+re.search('Что сделал мод: (.*)',txt).group(1))
o=[]; w=lambda c,v:o.append(struct.pack('>'+c,v))
def st(s): b=s.encode('utf-16-be'); w('i',len(b)//2); o.append(b)
st(key); st(O); w('d',length); w('i',high); w('i',n); w('i',1); w('i',len(pages))
for _,Q in pages:
    w('i',len(Q))
    for q in Q: st(q[0]); [w('f',v) for v in q[1:]]
for k in range(n): w('i',min(range(len(pages)),key=lambda i:abs(pages[i][0]-(k+.5)/30)))
for _ in range(3): w('i',0)
clock=lambda v:'%02d:%06.3f'%(v//60,v%60); cues=[m for m in (re.match(r'([\d.]+)-([\d.]+) (.*)',l) for l in txt.split('\nРечь\n')[1].split('\n\n')[0].split('\n')) if m]
if cues: open(O+'.vtt','w',encoding='utf8').write('WEBVTT\n\n'+''.join('%s --> %s\n%s\n\n'%(clock(float(m.group(1))),clock(float(m.group(2))),m.group(3)) for m in cues))
if 'рекламе: есть' in txt: open(O+'.paid','w').close()
open(O+'.case','wb').write(b''.join(o)); print(key,'%.2f с, кадров %d из %d, страниц %d, фраз %d'%(length,n,len(T),len(pages),len(cues))); print(re.search('Жалоба: (.*)',txt).group(1)); print(re.search('Что сделал мод: (.*)',txt).group(1))
