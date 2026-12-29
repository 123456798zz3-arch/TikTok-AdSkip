"""dex.py ПАПКА_ОРИГИНАЛА: достаёт из оригинала файлы кода, которые меняет edits.txt, в mod/dex."""
import pathlib,sys,zipfile
need={tuple(l.split()[:2]) for l in open('mod/edits.txt',encoding='utf8') if l.strip() and l[0]!='#'}
pathlib.Path('mod/dex').mkdir(exist_ok=True)
for part,dex in sorted(need):
    with zipfile.ZipFile(pathlib.Path(sys.argv[1])/(part+'.apk')) as z: pathlib.Path(f'mod/dex/{part}__{dex}').write_bytes(z.read(dex))
print('достал',len(need))
