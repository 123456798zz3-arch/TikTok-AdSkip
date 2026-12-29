"""Меняет имя пакета TikTok, чтобы мод встал рядом с оригиналом.
python rename.py ПАПКА_ОРИГИНАЛА ПАПКА_РЕЗУЛЬТАТА НОВОЕ_ИМЯ НАЗВАНИЕ [ПАПКА_КОДА]
Меняет манифесты и имя пакета в таблицах ресурсов. Файлы из ПАПКА_КОДА/часть/ заменяют одноимённые или добавляются."""
import re,struct,sys,zipfile,zlib
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

OLD="com.zhiliaoapp.musically"
# Два поставщика данных не могут носить одно имя, поэтому меняем и чужие имена.

class Pool:
    def __init__(s,d,at):
        kind,head,s.size,n,styles,s.flags,start,_=struct.unpack_from("<HHIIIIII",d,at)
        if kind!=1 or styles: raise ValueError("неожиданная таблица строк")
        s.items=[]
        for i in range(n):
            p=at+start+struct.unpack_from("<I",d,at+head+4*i)[0]
            if s.flags&256:
                p+=2 if d[p]&128 else 1
                k=d[p]; p+=1
                if k&128: k=(k&127)<<8|d[p]; p+=1
                s.items.append(d[p:p+k].decode("utf8","surrogatepass"))
            else:
                k=struct.unpack_from("<H",d,p)[0]; p+=2
                if k&0x8000: k=(k&0x7fff)<<16|struct.unpack_from("<H",d,p)[0]; p+=2
                s.items.append(d[p:p+2*k].decode("utf-16le","surrogatepass"))
    def add(s,t):
        # Новая строка в конец: старые номера и таблица атрибутов не сдвигаются.
        s.items.append(t); return len(s.items)-1
    def pack(s):
        offs,body=[],bytearray()
        for t in s.items:
            offs.append(len(body))
            if s.flags&256:
                b=t.encode("utf8","surrogatepass")
                for k in (len(t.encode("utf-16le","surrogatepass"))//2,len(b)): body+=bytes([k]) if k<128 else bytes([k>>8|128,k&255])
                body+=b+b"\0"
            else:
                b=t.encode("utf-16le","surrogatepass"); k=len(b)//2
                body+=(struct.pack("<H",k) if k<0x8000 else struct.pack("<HH",k>>16|0x8000,k&0xffff))+b+b"\0\0"
        body+=b"\0"*(-len(body)%4)
        start=28+4*len(offs)
        # Признак сортировки снимаем: новые строки стоят в конце.
        return struct.pack("<HHIIIIII",1,28,start+len(body),len(offs),0,s.flags&~1,start,0)+struct.pack(f"<{len(offs)}I",*offs)+bytes(body)

def manifest(d,new,label):
    d=bytearray(d); pool=Pool(d,8); at=8+pool.size; body=d[at:]; log=[]; p=0; icon=None
    def text(i): return pool.items[i] if i!=0xffffffff else None
    def swap(q,value):
        i=pool.add(value); log.append((text(struct.unpack_from("<I",body,q+8)[0]),value))
        struct.pack_into("<I",body,q+8,i); struct.pack_into("<HBBI",body,q+12,8,0,3,i)
    while p<len(body):
        kind,_,size=struct.unpack_from("<HHI",body,p)
        if kind==0x102:
            tag=text(struct.unpack_from("<I",body,p+20)[0]); start,step,n=struct.unpack_from("<HHH",body,p+24)
            for i in range(n):
                q=p+16+start+step*i; key=text(struct.unpack_from("<I",body,q+4)[0]); typ,val=struct.unpack_from("<BI",body,q+15)
                if key=="label" and typ==1 and label:
                    if tag=="application": icon=val
                    if val==icon: swap(q,label)
                    continue
                if typ!=3: continue
                v=pool.items[val]; own=v==OLD or v.startswith(OLD+".")
                if tag=="manifest" and key=="package": swap(q,new)
                elif key=="authorities":
                    w=";".join(new+a[len(OLD):] if a.startswith(OLD) else a+"."+new for a in v.split(";"))
                    if w!=v and new!=OLD: swap(q,w)
                elif own and (key in ("permission","readPermission","writePermission","taskAffinity","process") or key=="name" and tag in ("permission","uses-permission","permission-group","permission-tree")): swap(q,new+v[len(OLD):])
                elif key=="name" and v.startswith("."): raise ValueError("короткое имя класса "+v)
        p+=size
    out=pool.pack()+bytes(body)
    return struct.pack("<HHI",3,8,8+len(out))+out,log

def table(d):
    d=bytearray(d); p=struct.unpack_from("<H",d,2)[0]; hits=0
    while p<len(d):
        kind,_,size=struct.unpack_from("<HHI",d,p)
        if kind==0x200 and d[p+12:p+268].decode("utf-16le").split("\0")[0]==OLD:
            d[p+12:p+268]=NEW.encode("utf-16le").ljust(256,b"\0"); hits+=1
        p+=size
    return bytes(d),hits

NEW=""
def job(a):
    global NEW
    src,dst,NEW,label,code=a; info=[]
    root=Path(code,Path(src).stem)
    # Библиотеки сжимаем: система всё равно распаковывает их при установке. Остальное кладём как есть, чтобы читать прямо из APK.
    extra={f.relative_to(root).as_posix():f for f in root.rglob("*") if f.is_file()} if code else {}
    # Остальные части переносим как есть, без повторного сжатия.
    with open(src,"rb") as raw, zipfile.ZipFile(src) as z, open(dst,"wb") as out:
        names=[]
        for i in z.infolist():
            if i.filename=="stamp-cert-sha256" or re.fullmatch(r"META-INF/[^/]+\.(RSA|SF|MF|EC|DSA)",i.filename): continue
            data=None
            if i.filename=="AndroidManifest.xml": data,log=manifest(z.read(i),NEW,label); info.append(log)
            elif i.filename=="resources.arsc": data,n=table(z.read(i)); info.append(n)
            elif i.filename in extra: data=extra.pop(i.filename).read_bytes()
            if data is None:
                raw.seek(i.header_offset); h=raw.read(30); n,e=struct.unpack_from("<HH",h,26); raw.seek(n+e,1)
                packed,crc,full,method=raw.read(i.compress_size),i.CRC,i.file_size,i.compress_type
            else:
                crc,full,method=zlib.crc32(data),len(data),i.compress_type
                packed=data
                if method:
                    c=zlib.compressobj(9,8,-15); packed=c.compress(data)+c.flush()
            name=i.filename.encode("utf8"); flags=0x800 if not name.isascii() else 0
            names.append((name,flags,method,crc,len(packed),full,out.tell(),i.external_attr))
            out.write(struct.pack("<IHHHHHIIIHH",0x04034b50,20,flags,method,0,0x21,crc,len(packed),full,len(name),0)+name+packed)
        for n,f in sorted(extra.items()):
            data=f.read_bytes(); name=n.encode(); crc,full,method=zlib.crc32(data),len(data),8 if n.endswith(".so") else 0
            if method:
                c=zlib.compressobj(9,8,-15); data=c.compress(data)+c.flush()
            names.append((name,0,method,crc,len(data),full,out.tell(),0))
            out.write(struct.pack("<IHHHHHIIIHH",0x04034b50,20,0,method,0,0x21,crc,len(data),full,len(name),0)+name+data)
        at=out.tell()
        for name,flags,method,crc,k,full,off,attr in names: out.write(struct.pack("<IHHHHHHIIIHHHHHII",0x02014b50,20,20,flags,method,0,0x21,crc,k,full,len(name),0,0,0,0,attr,off)+name)
        out.write(struct.pack("<IHHHHIIH",0x06054b50,0,0,len(names),len(names),out.tell()-at,at,0))
    return Path(src).name,info

if __name__=="__main__":
    src,dst,new,label=Path(sys.argv[1]),Path(sys.argv[2]),sys.argv[3],sys.argv[4]
    code=sys.argv[5] if len(sys.argv)>5 else ""
    dst.mkdir(parents=True,exist_ok=True)
    with ProcessPoolExecutor(6) as ex:
        for name,info in ex.map(job,[(str(f),str(dst/f.name),new,label if f.name=="base.apk" else "",code) for f in sorted(src.glob("*.apk"))]):
            if name=="base.apk":
                for a,b in info[0]: print(" ",a,"->",b)
                print("base: таблиц ресурсов",info[1:])
            elif not any(x[1]==new for x in info[0]): raise SystemExit("не переименован "+name)
