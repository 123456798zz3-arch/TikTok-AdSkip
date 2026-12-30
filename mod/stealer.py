"""Ищет в готовом APK то, что делают стилеры: чтение паролей, куки, токенов, СМС, контактов, буфера обмена и аккаунтов, отправку данных
в сеть, запуск скачанного кода и соединения не из известных мест.

    python mod/stealer.py TikTok-AdSkip.apk     проверит APK со страницы Releases. Кроме Python 3.12 ничего не нужно
    python mod/stealer.py                       то же после mod/check.py, вместе с готовым модом, который он собрал

Смотрит не исходники, а готовый код: classes.dex установщика, classes58.dex, то есть весь код мода, и команды, которые мод добавил в код
TikTok. Ищет не слова, а вызовы: кто, откуда и что вызывает. Проверка красная, если:

1. Есть вызов из списка RULES, которого нет среди исключений. Исключения с причинами лежат в mod/stealer.txt. Каждое привязано к одному
   месту в коде: тот же вызов из другого места или лишний раз из того же места уже ошибка.
2. Мод взял у TikTok, Android, Java или библиотеки ONNX Runtime что-то кроме перечисленного там же, хотя бы один новый метод. Методы с
   одним именем и разными параметрами считаются разными. Сюда же попадает класс мода с чужим именем: на телефоне вместо него сработал бы
   настоящий.
3. В APK есть лишний файл, лишнее разрешение или новый адрес: адреса ищутся и в самом коде, и в списке для скачивания.

Чего проверка не видит. Этот сценарий написал автор мода, и ловит он только то, что в нём перечислено. Он видит, какие вызовы есть в коде,
но не знает, какие именно данные через них пройдут. Адрес, склеенный из кусочков, он не узнает. Внутрь библиотеки ONNX Runtime и нейросетей он не заглядывает: их байт в байт
сравнивает с оригиналами mod/check.py, и он же сверяет готовый код с исходниками. Команды, добавленные в TikTok, берутся не из самого APK,
а из списка, который составил mod/check.py. Если запустить этот сценарий отдельно, список будет готовый, из docs/changes.txt. Как проверка ловит подделки, видно в mod/stealer_test.py.
"""
import functools, io, os, re, struct, sys, zipfile
from collections import Counter
from pathlib import Path

sys.path.insert(0, 'mod')
import calls, check

LIST = Path('mod/stealer.txt')
OURS = 'app.adskip.', 'ai.onnxruntime.'

# Что искать. Звёздочка: любые знаки. Параметры не пишем: ищется любой вызов с таким именем. method: такой метод есть у самого мода, и вызовет
# его Android. new, extends, implements и native: как в Java. Вызов относится к первому подошедшему правилу
RULES = {
    'Пароли и набор текста': '''
        *.getText  *.getEditableText  *.extractText  *.addTextChangedListener  android.text.TextWatcher  android.widget.EditText*
        *.setOnKeyListener  *.setOnEditorActionListener  *.addOnUnhandledKeyEventListener  *.dispatchKey*  *.takeKeyEvents
        android.view.KeyEvent*  method onKey*  method dispatchKey*  method onCreateInputConnection  method *TextChanged
        android.view.inputmethod.*  android.inputmethodservice.*  *.findFocus  *.getCurrentFocus  *.findViewsWithText  *.setCallback
        android.view.accessibility.*  android.accessibilityservice.*  *.getAutofill*  android.view.autofill.*  android.service.autofill.*
        android.credentials.*  android.service.credentials.*  java.security.KeyStore*  android.security.*''',
    'Аккаунты': '''
        android.accounts.*''',
    'Куки и страницы входа': '''
        android.webkit.*  java.net.Cookie*  java.net.HttpCookie*  *.getHeaderField*  *.getRequestPropert*''',
    'Токены: настройки, файлы и базы': '''
        *.getSharedPreferences  *.getPreferences  android.preference.*  *.getIntent  android.database.*  *.openOrCreateDatabase
        *.getDatabasePath  *.databaseList  *.getFilesDir  *.getDataDir  *.getCacheDir  *.getCodeCacheDir  *.getNoBackupFilesDir  *.getDir
        *.getFileStreamPath  *.getExternal*  *.getObbDir*  *.dataDir  *.deviceProtectedDataDir  *.createDeviceProtectedStorageContext
        android.os.Environment.*  *.openFileInput  *.openFileOutput  *.fileList  new java.io.FileInputStream  new java.io.FileOutputStream
        new java.io.RandomAccessFile  new java.io.FileReader  new java.io.FileWriter  new java.io.Print*  new java.util.Scanner
        new java.util.Formatter  java.io.File.list*  java.nio.file.Files.*  java.nio.channels.FileChannel.open
        android.os.ParcelFileDescriptor*  android.system.Os.*  java.util.zip.ZipFile*  java.util.jar.*  *.decodeFile
        *.createFromPath''',
    'СМС и звонки': '''
        android.telephony.Sms*  android.telephony.gsm.*  android.telephony.PhoneStateListener*  android.telephony.TelephonyCallback*
        android.provider.Telephony*  android.provider.CallLog*  android.telecom.*''',
    'Номер телефона, SIM и приметы телефона': '''
        android.telephony.*  android.provider.Settings*  android.os.Build.*  android.net.wifi.*  java.net.NetworkInterface*
        android.media.MediaDrm*  android.app.ActivityManager.*  android.app.usage.*  android.app.admin.*  android.content.pm.PackageManager.*
        android.content.pm.LauncherApps*  android.os.UserManager*''',
    'Контакты, календарь, галерея и другие чужие данные': '''
        android.provider.*  *.getContentResolver  android.content.ContentResolver*  android.content.ContentProvider*
        android.content.CursorLoader*  *.managedQuery''',
    'Буфер обмена': '''
        android.content.Clip*  android.text.ClipboardManager*  *.onTextContextMenuItem''',
    'Место, камера, микрофон, экран и уведомления': '''
        android.location.*  android.hardware.*  android.media.MediaRecorder*  android.media.AudioRecord*  android.media.projection.*
        android.media.session.*  android.view.PixelCopy*  *.getDrawingCache  *.draw  android.service.notification.*
        *.getActiveNotifications''',
    'Нажатия вместо человека': '''
        *.perform*Click  *.performAccessibilityAction*  *.callOnClick  *.dispatchTouchEvent  *.injectInputEvent''',
    'Отправка данных в сеть': '''
        *.setDoOutput  *.getOutputStream  *.setRequestMethod  *.setRequestProperty  *.addRequestProperty  *.setFixedLengthStreamingMode
        *.setChunkedStreamingMode''',
    'Соединения': '''
        new java.net.URL  java.net.URL.*  java.net.*Connection.*  java.net.*Socket*  java.net.Inet*  java.net.Datagram*  java.net.Proxy*
        javax.net.*  java.nio.channels.*Socket*  java.nio.channels.Datagram*  android.net.Network.*  android.net.ConnectivityManager.*
        android.net.http.*  android.net.DnsResolver*  android.net.LocalS*  android.net.SSL*  android.net.Vpn*  android.app.DownloadManager*
        android.bluetooth.*  android.nfc.*  android.media.MediaPlayer*  android.widget.VideoView*  *.setDataSource  app.adskip.Load.open
        app.adskip.Load.get  app.adskip.Load.text  app.adskip.Fetch$Door.open  app.adskip.Fetch.file  app.adskip.setup.Fetch.run''',
    'Передача другим приложениям': '''
        *.startActivit*  *.startNextMatchingActivity  *.startSearch  *.triggerSearch  android.content.Intent.parseUri  *.startIntentSender*  *.send*Broadcast*  *.startService  *.startForegroundService  *.bind*Service*
        *.registerReceiver*  android.content.BroadcastReceiver*  android.app.PendingIntent.*  android.content.IntentSender.*
        new android.content.Intent  android.content.Intent.set*  *.transact  *.getBinder  *.putBinder  android.os.Binder*
        android.os.Messenger*  android.app.AlarmManager*  android.app.job.*  *.requestPermissions  *.setResult''',
    'Запуск чужого кода': '''
        dalvik.*  *ClassLoader*  java.lang.System.load*  java.lang.Runtime.load*  java.lang.Runtime.exec  java.lang.ProcessBuilder*
        android.content.pm.PackageInstaller*  *.createPackageContext*  *.setExecutable  java.lang.invoke.*  android.app.Instrumentation*
        java.lang.System.set*  ai.onnxruntime.*.registerCustomOpLibrary  native *''',
    'Скрытые вызовы по имени': '''
        java.lang.Class.forName  java.lang.Class.get*Method*  java.lang.Class.get*Field*  java.lang.Class.get*Constructor*
        java.lang.Class.newInstance  java.lang.reflect.Constructor.*  java.lang.reflect.Method.invoke  java.lang.reflect.Field.get*
        java.lang.reflect.Field.set*  *.setAccessible  java.lang.reflect.Proxy.*  java.lang.reflect.InvocationHandler''',
}
# Правила ниже проверяют не вызовы, а всё остальное в APK. Названия те же, что у разделов mod/stealer.txt
TIKTOK, PLAIN, NATIVE, FILES, MANIFEST, LINKS, EDITS = REST = (
    'Код TikTok', 'Остальное из Android и Java', 'Методы ONNX Runtime', 'Файлы внутри APK', 'Манифест установщика', 'Адреса', 'Команды, добавленные в TikTok')
NAMED = TIKTOK, PLAIN, NATIVE  # в этих разделах строка такая: класс, потом имена всего, что из него взято
PATTERNS = [(title, word, re.compile(re.escape(word).replace(r'\*', '.*'))) for title, words in RULES.items()
            for word in re.split(r'\s{2,}', words.strip())]
# С чего начинается файл с кодом. Всё, что начинается иначе, запустить нельзя
MAGIC = {b'dex\n': 'код Android', b'\x7fELF': 'родная библиотека', b'PK\3\4': 'архив', b'\xca\xfe\xba\xbe': 'код Java', b'#!': 'сценарий'}


@functools.cache
def rule(text):
    """По какому правилу вызов опасный: название и слово из RULES. Свои методы мод зовёт как угодно, поэтому их ищем только по полному имени."""
    full = text.split('(')[0].removesuffix(' =')
    own = full.removeprefix('new ').startswith(OURS)
    for title, word, pattern in PATTERNS:
        if own == word.startswith(OURS) and any(map(pattern.fullmatch, (full, full.split(' ', 1)[-1]))): return title, word
    return None


def place(who):
    """Короткое имя места в коде. Номера вложенных классов и лямбд раздаёт сборщик, и от любой правки они меняются, поэтому их здесь нет."""
    who = re.sub(r'\$\$ExternalSyntheticLambda\d+(\.?).*', lambda m: '.::' if m[1] else '', who)
    who = re.sub(r'lambda\$(\w+?)\$\d+\b.*', r'\1', who)
    return re.sub(r'\$\d+', '', who).removeprefix('app.adskip.').replace('$', '.')


def links(text):
    """Адреса в тексте: протокол и сайт."""
    return Counter(set(re.findall(r'\w+://[^/\s]*', text)))


def scan(data):
    """Готовый код одного файла. Отвечает: опасные вызовы {место → вызов: сколько}, {раздел: всё остальное, что нашлось} и всего обращений."""
    code = calls.Code(data)
    uses = code.uses()
    hits, rest = Counter(), {**{part: Counter() for part in NAMED}, LINKS: links('\n'.join(code.strings))}
    whose_kind = lambda name: PLAIN if re.match(r'(java|javax|android|dalvik|org\.json)\.', name) else TIKTOK
    for kind in map(calls.human, code.classes):
        if not kind.startswith(OURS): rest[whose_kind(kind)][f'{kind}.class'] = 1
    for (who, whose, text, name), n in uses.items():
        name = name.replace(' ', '')
        if whose == 'has': text = 'method ' + text
        if text.startswith('native ai.onnxruntime.'): rest[NATIVE][name] = 1
        elif rule(text): hits[f'{place(who)} → {text}'] += n
        elif whose == 'out' and not name.endswith('[].clone()'): rest[whose_kind(name)][name] = 1  # у массива один метод, clone
    return hits, rest, sum(n for (_, whose, *_), n in uses.items() if whose != 'has')


def tags(data):
    """Теги двоичного AndroidManifest.xml с их свойствами. Как он устроен: ResourceTypes.h в исходниках Android."""
    at, strings = struct.unpack_from('<H', data, 2)[0], []
    while at < len(data):
        kind, _, size = struct.unpack_from('<HHI', data, at)
        if kind == 1:
            count, _, flags, start = struct.unpack_from('<4I', data, at + 8)
            for i in range(count):
                p = at + start + struct.unpack_from('<I', data, at + 28 + 4 * i)[0]
                if flags & 256:
                    p += 2 if data[p] & 128 else 1
                    n, p = ((data[p] & 127) << 8 | data[p + 1], p + 2) if data[p] & 128 else (data[p], p + 1)
                    strings.append(data[p:p + n].decode())
                else:
                    n = struct.unpack_from('<H', data, p)[0]
                    if n & 0x8000: raise ValueError('слишком длинная строка в манифесте')
                    strings.append(data[p + 2:p + 2 + 2 * n].decode('utf-16-le'))
        elif kind == 0x102:
            name, first, width, count = struct.unpack_from('<I3H', data, at + 20)
            fields = (struct.unpack_from('<4xIi', data, at + 16 + first + width * i) for i in range(count))
            yield strings[name], {strings[k]: strings[v] for k, v in fields if v >= 0}
        at += size


def command(line):
    """Добавленная команда без номеров регистров. Вызовы и поля записаны так же, как везде, остальное как есть."""
    line = re.sub(r'( v\d+)+|→.*', '', line).strip()
    m = re.fullmatch(r'(\S+) (\[*L\S+?;)->([^(:]+)(?:\((.*)\).*|:.*)', line)
    if not m: return line
    name = f'{calls.human(m[2])}.{m[3]}'
    if m[4] is None: return name + (' =' if 'put' in m[1] else '')
    return f'{name}({", ".join(calls.human(k).rsplit(".", 1)[-1] for k in re.findall(r"\[*(?:L[^;]+;|[A-Z])", m[4]))})'


def edits(text):
    """Команды из списка, который составил mod/check.py. Убранная или непонятная строка остаётся как есть и ни с чем не совпадёт."""
    out = Counter()
    first, *lines, last = text.splitlines()
    for line in lines:
        if line.startswith('   + '): out[command(line[5:])] += 1
        elif line.strip() and not re.fullmatch(r'classes\d*\.dex  L\S+;->\S+', line): out[line.strip()] += 1
    if f'добавлено команд {sum(out.values())},' not in last: out[f'в списке команд {sum(out.values())}, а в его итоге другое: {last}'] += 1
    return out


def listed(text):
    """Читает mod/stealer.txt. Отвечает: {раздел: {строка: сколько раз}} и {(раздел, строка): причина}."""
    out, why, part, words, fresh = {}, {}, '', [], True
    for line in text.splitlines():
        if not line.strip() or line[0] == '#': continue
        if line[0] == '[':
            part = line.strip('[]')
            out[part] = Counter()
        elif line[0] != ' ':
            words = [line] if fresh else words + [line]
            fresh = False
        else:
            fresh = True
            first, *rest = re.split(r'\s{2,}', line.strip())
            n = int(rest.pop()[1:]) if rest and rest[-1][0] == '×' else 1
            for key in [f'{first}.{name}' for name in rest[0].split()] if part in NAMED else [' → '.join([first, *rest])]:
                if key in out[part]: raise ValueError(f'в {LIST} две одинаковые строки: {key}')
                out[part][key], why[part, key] = n, ' '.join(words)
    return out, why


def look(apk, changes):
    """Всё, что есть в APK, разложенное по разделам mod/stealer.txt, и сколько обращений просмотрено в каждом файле кода."""
    real, seen = {part: Counter() for part in REST}, {}
    real[EDITS] = edits(changes)
    with zipfile.ZipFile(apk) as outer, zipfile.ZipFile(io.BytesIO(outer.read('assets/mod.zip'))) as inner:
        for folder, z in ('', outer), ('mod.zip/', inner):
            for name in check.content(z):
                data = z.read(name)
                kind = next((k for magic, k in MAGIC.items() if data.startswith(magic)), 'данные')
                full = folder + name
                real[FILES][f'{full} → {kind}'] = 1
                if kind == 'код Android':
                    real[full], rest, seen[full] = scan(data)
                    for part in rest: real[part] |= rest[part]
        for tag, a in tags(outer.read('AndroidManifest.xml')):
            if 'name' in a: real[MANIFEST][' '.join([tag, a['name'], *([a['permission']] if 'permission' in a else [])])] = 1
        real[LINKS] |= links(outer.read('assets/recipe.txt').decode())
    return real, seen


def differ(real, want):
    """Чем найденное отличается от списка: [(правило, раздел, что не так)]. Пусто: всё опасное названо, и ничего лишнего в списке нет."""
    out = []
    for part in {**want, **real}:
        a, b = real.get(part, Counter()), want.get(part, Counter())
        for key in sorted({**a, **b}):
            if a[key] == b[key]: continue
            how = ('в списке этого нет' if not b[key] else 'в APK этого больше нет, строка в списке лишняя' if not a[key]
                   else f'в APK раз: {a[key]}, а в списке {b[key]}')
            out.append((part if part in REST else rule(key.split(' → ')[1])[0], part, f'{key}: {how}'))
    return out


def main():
    sys.stdout.reconfigure(encoding='utf-8')
    if len(sys.argv) > 2: sys.exit(__doc__)
    ready = len(sys.argv) < 2
    apk = check.WORK / 'release.apk' if ready else Path(sys.argv[1])
    text = LIST.read_text('utf-8')
    want, _ = listed(text)
    real, seen = look(apk, (check.WORK / 'changes.txt' if ready else Path('docs/changes.txt')).read_text('utf-8'))
    bad = differ(real, want)
    if ready:
        with zipfile.ZipFile(check.WORK / 'mod.apk') as mod, zipfile.ZipFile(check.WORK / 'mod.zip') as pack:
            if mod.read('classes58.dex') != pack.read('add/classes58.dex'): bad.append((FILES, 'mod.apk', 'в готовом TikTok другой код мода'))
    mark = check.sha(apk.read_bytes())
    print(f'{apk.name}, SHA-256 {mark}\n')
    rows = []
    for title in [*RULES, *REST]:
        named = sum(want[title].values()) if title in REST else sum(n for part in want if part not in REST for key, n in want[part].items()
                                                                    if rule(key.split(' → ')[1])[0] == title)
        rows.append((title, named, sum(t == title for t, _, _ in bad)))
        print(f'{title}: в списке {rows[-1][1]}, чужого {rows[-1][2]}')
    total, holes = sum(seen.values()), sum(n for title, n, _ in rows if title in RULES)
    report = [f'{title}: {what}' if title == part else f'{title}, {part}: {what}' for title, part, what in bad]
    ends = 'Сценарий написал автор мода, и ловит он только то, что в нём перечислено.'
    if 'GITHUB_STEP_SUMMARY' in os.environ:
        table = ''.join(f'| {title} | {n} | {m} |\n' for title, n, m in rows)
        with open(os.environ['GITHUB_STEP_SUMMARY'], 'a', encoding='utf-8') as f:
            f.write(f'## {"Нашлось то, чего нет в списке" if bad else "Ничего не нашли"}\n\nTikTok-AdSkip.apk, SHA-256 `{mark}`\n\n' + ''.join(f'- {r}\n' for r in report)
                    + f'\n| Что искали | Известных мест | Чужого |\n| --- | --- | --- |\n{table}\n{ends}\n\n'
                    f'<details><summary>Весь список с причинами</summary>\n\n```\n{text}```\n\n</details>\n')
    if bad:
        check.note('error', 'Нашлось то, чего нет в списке', '\n'.join(report[:40]) + (f'\n…и ещё {len(report) - 40}' if len(report) > 40 else ''))
        sys.exit('\n' + '\n'.join(report))
    done = (f'Просмотрено обращений к Android, Java и TikTok: {total}, команд, добавленных в TikTok: {sum(real[EDITS].values())}. '
            f'Опасных вызовов, о которых не сказано в mod/stealer.txt: 0. Разрешённых: {holes}, у каждого там записано место и причина.')
    if not ready: ends += ' Команды, добавленные в TikTok, взяты из docs/changes.txt. Такие ли они в этом APK, проверяет mod/check.py.'
    print(f'\nНИЧЕГО НЕ НАШЛИ\n{done}\n{ends}')
    check.note('notice', 'Ничего не нашли', f'TikTok-AdSkip.apk, SHA-256 {mark}\n{done}\n{ends}')


if __name__ == '__main__': main()
