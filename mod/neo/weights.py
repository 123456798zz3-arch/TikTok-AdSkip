# weights.py ЗАПИСИ…: считает веса для мода (Weights.java) по записям обучения mod/neo/train. Обороты речи и надписи на плашках (mod/neo/voice) остаются прежними. Честная проверка на роликах, которых веса не видели: hold.py
import sys; sys.path.insert(0,'mod/neo')
from duo import *
def table(q,b,L): return '%.4f\n'%b+''.join('%s %.4f\n'%(n,x) for n,x in zip(L,q) if abs(x)>1e-4)
SHIFT=1.2 # плашкам, найденным по словам, хватает меньшего балла: слова уже проверены правилами Bounds
def lower(m): return m[0],(m[1][0],m[1][1]+SHIFT),m[2]
# С меньшим баллом по одному монтажу место не читаем, пока на нём не найдутся рекламные слова (Scan.wake). Порог выбирают по hope.py: сейчас от -4.4 и ниже находки одни и те же, а страниц читать больше
HOPE=-5.4
full=lower(models(np.ones(len(T),bool)))
def small(p,least):
    r=open(p,encoding='utf8').read().split('\n'); out=[r[0]]
    for l in r[1:]:
        if not l.strip(): continue
        k,x=l.rsplit(' ',1)
        if abs(float(x))>=least: out.append('%s %.2f'%(k,float(x)))
    return '\n'.join(out)+'\n'
esc=lambda s: '"%s"'%s.replace('\\','\\\\').replace('"','\\"').replace('\n','\\n')
def java(name,text,note):
    parts=[]; cur=''
    for l in text.split('\n')[:-1]:
        if len((cur+l).encode('utf8'))>30000: parts.append(cur); cur=''
        cur+=l+'\n'
    parts.append(cur); return '    /** %s */\n    static final String[] %s = {\n        '%(note,name)+',\n        '.join(map(esc,parts))+'};\n'
one=lambda name,m,L,note: '    /** %s */\n    static final String %s = %s;\n'%(note,name,esc(table(m[0],m[1],L)))
s='package app.adskip;\n\n/** Веса, подобранные на размеченных роликах. Файл пишет weights.py, руками его не правят. Первое число сдвиг, дальше «слово вес». */\nfinal class Weights {\n    private Weights() {}\n\n'+one('SCENES',full[0],NAMES,'Места, найденные по монтажу.')+'\n'+one('WORDS',full[1],NAMES,'Места, найденные по словам.')+'\n'+one('EDGES',full[2],EDGES,'Точность краёв.')+'\n    /** С меньшим баллом по монтажу место не читаем, пока на него не укажут слова. */\n    static final double HOPE = %.1f;\n'%HOPE+'\n'+java('VOICE',small('mod/neo/voice/promo.txt',.05),'Обороты речи: слова до пяти букв и пары слов.')+'\n'+java('PLATE',small('mod/neo/voice/plate.txt',.05),'Надписи на плашках.')+'}\n'
open('mod/neo/app/adskip/Weights.java','w',encoding='utf8',newline='\n').write(s); print('Weights.java',len(s.encode('utf8'))//1024,'КБ')
