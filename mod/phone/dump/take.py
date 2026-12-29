# take.py ИМЯ=КЛЮЧ …: забрать с телефона записи «запись like…» и положить в mod/neo/like под своими короткими именами (латинские буквы и цифры).
# Без параметров: показать, что записано. Запуск из корня исходников, телефон подключён
import sys,os,struct,subprocess,tempfile
D='/sdcard/Android/data/com.zhiliaoapp.musically/files/adskip-like/'; ADB=os.path.join('tools','sdk','platform-tools','adb.exe'); L='mod/neo/like/'
def adb(*a):
    p=subprocess.run([ADB,*a],capture_output=True,encoding='utf-8',errors='replace')
    if p.returncode: sys.exit('adb: '+(p.stderr or p.stdout).strip())
    return p.stdout
def text(s): b=s.encode('utf-16-be'); return struct.pack('>i',len(b)//2)+b
have=adb('shell','ls',D).split()
if len(sys.argv)<2: print('\n'.join(f for f in have if f.endswith('.case'))); sys.exit()
for q in sys.argv[1:]:
    name,key=q.split('=')
    if name+'.case' not in have: sys.exit('на телефоне нет записи '+name)
    with tempfile.TemporaryDirectory() as d:
        for f in have:
            if f.split('.')[0]!=name: continue
            end=f[len(name):]; p=os.path.join(d,'f'); adb('pull',D+f,p); b=open(p,'rb').read()
            if end=='.case':
                # в начале имя ролика и путь к его кадрам, оба меняем на свои
                n=0
                for _ in range(2): n+=4+2*struct.unpack_from('>i',b,n)[0]
                b=text(key)+text(L+key)+b[n:]
            if end in ('.case','.npy','.t','.vtt','.paid'): open(L+key+end,'wb').write(b)
            elif end=='.found': print(key,'на телефоне нашлось:',b.decode() or 'ничего')
