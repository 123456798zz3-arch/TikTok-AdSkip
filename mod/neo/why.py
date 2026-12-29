# why.py ФАЙЛЫ t… -r=КЛЮЧ:a-b: из чего сложился балл места у весов, которые этого ролика не видели
from many import *
k,ab=opt['r'].split(':'); a,b=map(float,ab.split('-')); f=split(0); g=f[np.where(key==k)[0][0]]; m=models((f!=g)&(key!=k))
s,e,ea=apply(m,np.ones(len(T),bool)); s=s+1.2*told
L=[i for i in np.where(key==k)[0] if not src[i] and iou(T[i][1],T[i][2],a,b)>.3]; L.sort(key=lambda i:-s[i])
for i in L[:6]:
    W=(m[1][0] if told[i] else m[0][0])*X[i]; print('%.2f-%.2f %s балл %.1f до чтения %.1f края %.2f |'%(T[i][1],T[i][2],'слова' if told[i] else 'монтаж',s[i],ea[i],e[i]),' '.join('%s %.2f(%+.1f)'%(NAMES[j],X[i][j],W[j]) for j in np.argsort(-abs(W))[:16]),'|',T[i][5][:200])
