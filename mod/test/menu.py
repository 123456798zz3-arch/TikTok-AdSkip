# menu.py: карточка в меню профиля. au, yt и qx0 списаны с кода TikTok 48.3.3, остальное с Card.java. Проверяем порядок групп и линии между ними после любых изменений списка
import itertools
class V:
    def __init__(s,name,tag=None): s.name,s.tag,s.lines=name,tag,None
class Menu:
    def __init__(s,card): s.kids,s.count,s.index,s.card=[],0,{},card
    def au(s,name,index,view):
        k=s.kids; div=V('-')
        if view in k: k.remove(view)
        if s.count==0: s.yt(view,div,len(s.index)==1,0,s.count+1==len(s.index)); s.count+=1; return
        pos=divs=0
        for i,ch in enumerate(list(k)):
            if ch.tag=='divider': pos+=1; divs+=1
            elif i<index+divs: pos+=1
            else: break
        later=any(v>index for v in s.index.values()); s.count+=1; last=s.count==len(s.index) and not later; s.yt(view,div,last or later,pos,last)
    def yt(s,view,div,flag,pos,last):
        k=s.kids; prev=k[pos-1] if 0<=pos-1<len(k) else None
        if flag and k and prev is not None and prev.tag!='divider': k.insert(pos,div); k.insert(pos+1,view); return
        k.insert(pos,view)
        if not last: div.tag='divider'; k.insert(pos+1,div)
    def qx0(s,view):
        k=s.kids; i=k.index(view); i=i-1 if i==len(k)-1 else i+1
        if 0<=i<len(k): k.pop(i)
        k.remove(view)
    def update(s,names):
        have={v.name:v for v in s.kids if v.name not in ('-','CARD')}
        for n in list(have):
            if n not in names:
                s.qx0(have[n]); gone=s.index.pop(n)
                for m in s.index: s.index[m]-=s.index[m]>gone
        for i,n in enumerate(names): s.index[n]=i
        for i,n in enumerate(names):
            if n not in have: s.au(n,i,V(n))
        for _ in range(3): s.layout()
    # Card.java. Линия, которую TikTok вставил перед группой, метки не несёт
    def layout(s):
        if not s.card: return
        k=s.kids; o=[v for v in k if v.name!='CARD']; card=next((v for v in k if v.name=='CARD'),None); div=lambda v: v.tag=='divider' or v.name=='-'
        at=0
        for i,v in enumerate(o):
            if not div(v): at=0 if v.name!='W' else i+2 if i+1<len(o) and div(o[i+1]) else i+1; break
        lines=(1 if at>0 and not div(o[at-1]) else 0)+(2 if at<len(o) and not div(o[at]) else 0)
        if not o or card and k.index(card)==at and card.lines==lines: return
        if card: k.remove(card)
        c=V('CARD','divider'); c.lines=lines; k.insert(at,c)
def show(k):
    r=[]
    for v in k: r+=(['-'] if v.lines and v.lines&1 else [])+[v.name]+(['-'] if v.lines and v.lines&2 else [])
    return r
def bad(k,want,card):
    r=show(k); g=[x for x in r if x not in ('-','CARD')]; e=[]
    if g!=want: e.append('порядок')
    s=' '.join(r)
    if '- -' in s: e.append('двойная линия')
    for a,b in zip(r,r[1:]):
        if a!='-' and b!='-': e.append('нет линии'); break
    if card and r and [x for x in r if x!='-'].index('CARD')!=(1 if want[0]=='W' else 0): e.append('карточка не там')
    return e
names=['W','A','B','C','O']; subs=[list(c) for r in range(1,6) for c in itertools.combinations(names,r)]
for card in (False,True):
    c={}; ex={}
    for a in subs:
        for b in subs:
            m=Menu(card); m.update(a); m.update(b)
            for e in bad(m.kids,b,card): c[e]=c.get(e,0)+1; ex.setdefault(e,(a,b,' '.join(show(m.kids))))
    print('с карточкой' if card else 'без карточки','из',len(subs)**2,c); [print('  ',e,x) for e,x in ex.items()]
worse=[]
for a in subs:
    for b in subs:
        r=[]
        for card in (False,True): m=Menu(card); m.update(a); m.update(b); r.append(bad(m.kids,b,card))
        if r[1] and not r[0]: worse.append((a,b,r[1],' '.join(show(m.kids))))
for x in worse[:4]: print('хуже, чем без карточки:',*x)
print('%d из %d перестановок не хуже, чем без неё'%(len(subs)**2-len(worse),len(subs)**2)); raise SystemExit(1 if worse else 0)
