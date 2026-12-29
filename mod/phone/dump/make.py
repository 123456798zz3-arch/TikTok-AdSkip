# make.py: из текущего кода мода делает проверочную копию mod/neo/app-dump. Она ничего не перематывает, а записывает просмотренные ролики
# вместе с надписями в том виде, в каком их читает Run на ПК. Запуск из корня исходников, дальше bash mod/quick.sh mod/neo/app-dump
import shutil,os
A='mod/neo/app'; O='mod/neo/app-dump'
if os.path.exists(O): shutil.rmtree(O)
shutil.copytree(A,O); shutil.copy('mod/phone/dump/Dump.java',O+'/adskip/Dump.java')
def edit(name,*pairs):
    p='%s/adskip/%s.java'%(O,name); s=open(p,encoding='utf-8',newline='').read()
    for a,b in pairs:
        if s.count(a)!=1: raise SystemExit('%s: код изменился, поправьте make.py: %s'%(name,a.strip()[:80]))
        s=s.replace(a,b)
    open(p,'w',encoding='utf-8',newline='').write(s)
say='if (to >= 0) Log.say("проба, без перемотки: " + pos + " -> " + to);\n'
edit('Skip',('            return to < 0 ? STAY : told(c, pos, to, length);\n','            '+say+'            return STAY;\n'),
    ('            if (to >= 0) type.getMethod("LJIILJJIL", float.class).invoke(player, told(c, pos, to, length));\n','            '+say),
    ('        Stats.open(context);\n','        Stats.open(context);\n        Dump.dir = new java.io.File(context.getExternalFilesDir(null), "adskip-like");\n'))
edit('Watch',('        told.add(c);\n        close(c);\n','        told.add(c);\n        Dump.save(c);\n        close(c);\n'))
edit('Scan',('        if (page == null) return null;\n        List<String> texts','        if (page == null) return null;\n        Dump.page(this, t, page.lines);\n        List<String> texts'))
print('готово:',O)
