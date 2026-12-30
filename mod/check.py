"""Сверяет APK со страницы Releases с исходниками из этого репозитория.

    python mod/check.py                                         скачает APK и TikTok сам
    python mod/check.py TikTok-AdSkip.apk TikTok-48.3.3.apk     возьмёт готовые файлы

Сначала собирает из исходников установщик и код мода и сравнивает с выложенными байт в байт. Потом собирает мод из настоящего TikTok, тем же
кодом, что и телефон, и сравнивает готовый мод с TikTok: какие файлы другие и какие команды в них добавлены. Первое же расхождение
останавливает проверку с ошибкой.

Запускать из корня репозитория. Нужны Python 3.12 или новее, JDK 26 и Android SDK с build-tools 36.0.0 и platform 36: его папка в ANDROID_HOME
или tools/sdk. Места на диске уйдёт 2 ГБ, свободной памяти нужно 4 ГБ. Всё лежит в mod/check, потом её можно удалить. Телефон не нужен.
На серверах GitHub то же самое запускает .github/workflows/check.yml.
"""
import difflib, hashlib, http.client, json, os, re, secrets, shutil, struct, subprocess, sys, time, urllib.request, zipfile, zlib
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

sys.path.insert(0, 'mod')
import rename

WORK = Path('mod/check')
PACKAGE, LABEL = 'com.zhiliaoapp.musically', 'TikTok AdSkip'
# Отпечатки подписей: настоящий TikTok, тот же, что в Google Play, и этот проект
TIKTOK = '9041803e91bcb814b4b4399fb5c85a91640b755e5e8ba76813814bf4cf2ab5ba'
ADSKIP = 'a332143b4f22bcbbd78097c2a6d1cef665c6d255808bcdbf21b308debec30429'
CENTRAL, GOOGLE = 'https://repo1.maven.org/maven2/', 'https://dl.google.com/dl/android/maven2/'
ONNX = CENTRAL + 'com/microsoft/onnxruntime/onnxruntime-android/1.27.0/onnxruntime-android-1.27.0.aar'
# Библиотеки, которыми читаем и правим код TikTok. В мод они не попадают
LIBS = {
    GOOGLE + 'com/android/tools/smali/smali-dexlib2/3.0.9/smali-dexlib2-3.0.9.jar': '8b547506f62f91d74b70f4beb4989b99e1ff61fc50b2525e9796ca35f0a351dc',
    CENTRAL + 'com/google/guava/guava/33.4.0-jre/guava-33.4.0-jre.jar': 'b918c98a7e44dbe94ebd9fe3e40cddaadb5a93e6a78eb6008b42df237241e538',
    CENTRAL + 'com/google/guava/failureaccess/1.0.2/failureaccess-1.0.2.jar': '8a8f81cf9b359e3f6dfa691a1e776985c061ef2f223c9b2c80753e1b458e8064',
}
# Нейросети: как файл называется в моде и где лежит оригинал. Версия указана точно, иначе сверка сломалась бы от любой правки на той странице
NETS = {
    'find.onnx': 'PaddlePaddle/PP-OCRv5_mobile_det_onnx/tree/e6f4fa85f00e168c862bc462aebca69eef9b3d3d',
    'read.onnx': 'PaddlePaddle/eslav_PP-OCRv5_mobile_rec_onnx/tree/9a32171fc5718746875e1a261818884517975013',
}

SDK = Path('tools/sdk') if Path('tools/sdk').is_dir() else Path(os.environ.get('ANDROID_HOME', 'tools/sdk'))
TOOLS, ANDROID = SDK / 'build-tools/36.0.0', SDK / 'platforms/android-36/android.jar'
JDK = Path(os.environ['JAVA_HOME']) / 'bin' if 'JAVA_HOME' in os.environ else Path()
done = []


def stop(text):
    sys.exit('НЕ СОВПАЛО: ' + text)


def good(what, how):
    done.append((what, how))
    print(f'совпало: {what}. {how}', flush=True)


def note(kind, title, text):
    """Пометка на странице запуска в GitHub. Журнал и таблицу с итогом он показывает только вошедшим, а пометки всем."""
    if 'GITHUB_ACTIONS' in os.environ: print(f'::{kind} title={title}::' + text.replace('%', '%25').replace('\r', '%0D').replace('\n', '%0A'), flush=True)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def same(what, ours, theirs):
    if ours != theirs: stop(f'{what}: из исходников {len(ours)} байт, SHA-256 {sha(ours)}, в APK {len(theirs)} байт, SHA-256 {sha(theirs)}')


def run(*words, fine=(0,)):
    """Запускает программу и отвечает тем, что она напечатала."""
    p = subprocess.run([str(w) for w in words], capture_output=True)
    if p.returncode not in fine: sys.exit(f'не сработало: {words[0]}\n' + (p.stdout + p.stderr).decode('utf-8', 'replace')[-4000:])
    return p.stdout.decode('utf-8', 'replace').replace('\r\n', '\n')


def java(*words, **more):
    return run(JDK / 'java', '-Dstdout.encoding=UTF-8', '-Dstderr.encoding=UTF-8', '-Dfile.encoding=UTF-8', *words, **more)


def path(*parts):
    return os.pathsep.join(str(p) for p in parts)


def files(folder, kind):
    """Файлы папки в порядке, который одинаков на всех системах."""
    return sorted((p for p in Path(folder).rglob(kind) if p.is_file()), key=Path.as_posix)


def javac(to, sources, *words):
    """Собирает исходники Java и отвечает списком готовых классов."""
    run(JDK / 'javac', '-encoding', 'UTF-8', *words, '-d', to, *sources)
    return files(to, '*.class')


def dex(to, *words):
    """Переводит классы Java в код для Android."""
    to.mkdir()
    java('-cp', TOOLS / 'lib/d8.jar', 'com.android.tools.r8.D8', '--release', '--lib', ANDROID, '--output', to, *words)
    return (to / 'classes.dex').read_bytes()


def get(name, *links, want=None):
    """Скачивает файл в рабочую папку, адреса пробует по очереди. Если известен отпечаток, сверяет его."""
    to = WORK / name
    for n in range(6):
        link = links[n % len(links)]
        print('качаю', link, flush=True)
        try:
            with urllib.request.urlopen(urllib.request.Request(link, headers={'User-Agent': 'TikTokAdSkipSetup/1'}), timeout=60) as r, open(to, 'wb') as f:
                shutil.copyfileobj(r, f, 1 << 20)
                size = r.headers['Content-Length']
            if size and int(size) != to.stat().st_size: raise OSError(f'пришло {to.stat().st_size} байт из {size}')
            break
        except (OSError, http.client.HTTPException) as e:
            if n == 5: sys.exit(f'не скачалось: {link}\n{e}')
            # 429 и 503 значат «слишком много запросов»: на GitHub несколько проверок могут качать одно и то же разом. Тогда ждём дольше
            wait = 20 * 2 ** n if getattr(e, 'code', 0) in (429, 503) else 5
            print(f'не вышло, пробую ещё раз через {wait} с:', e, flush=True)
            time.sleep(wait)
    if want and sha(to.read_bytes()) != want: stop(f'отпечаток файла {link}')
    return to


def signed(apk, who):
    """Проверяет подпись APK и чья она."""
    text = java('-jar', TOOLS / 'lib/apksigner.jar', 'verify', '--print-certs', '--min-sdk-version', '28', WORK / apk)
    return re.findall(r'^Signer #\d+ certificate SHA-256 digest: (\w+)', text, re.M) == [who]


def solid(name):
    """Между файлами архива и после них не должно быть ничего, кроме подписи APK: в списке файлов такое не видно. Ничего не должно быть и
    после сжатых данных внутри самого файла, а сжатие только то, которое понимает Android."""
    data, at = (WORK / name).read_bytes(), 0
    # Служебное поле файла: время или нули, которыми файл выровнен
    spare = re.compile(rb'(?:UT\x05\0\x01.{4})?(?:\x35\xd9.\0\x04\0\0*)?', re.S)
    with zipfile.ZipFile(WORK / name) as z: entries, start = sorted(z.infolist(), key=lambda i: i.header_offset), z.start_dir
    for i in entries:
        if i.header_offset != at or i.filename != i.orig_filename or i.comment: stop(f'{name}: лишнее возле {i.filename}')
        n, more = struct.unpack_from('<HH', data, at + 26)
        at += 30 + n + more
        if not spare.fullmatch(data[at - more:at]) or not spare.fullmatch(i.extra): stop(f'{name}: лишнее в служебном поле {i.filename}')
        packed, at = data[at:at + i.compress_size], at + i.compress_size
        if i.compress_type == zipfile.ZIP_DEFLATED:
            z = zlib.decompressobj(-15)
            z.decompress(packed)
            if z.unused_data or not z.eof: stop(f'{name}: лишнее после сжатых данных {i.filename}')
        elif i.compress_type != zipfile.ZIP_STORED: stop(f'{name}: незнакомое сжатие у {i.filename}')
        if i.flag_bits & 8:
            if data[at:at + 16] != struct.pack('<4s3I', b'PK\7\x08', i.CRC, i.compress_size, i.file_size): stop(f'{name}: лишнее после {i.filename}')
            at += 16
    if data[start - 16:start] == b'APK Sig Block 42':
        size, end = struct.unpack_from('<Q', data, start - 24)[0], start - 24
        if at > start - size - 8 or data[at:start - size - 8].strip(b'\0'): stop(f'{name}: лишнее перед подписью')
        at = start - size
        while at < end:
            size, kind = struct.unpack_from('<QI', data, at)
            # Подпись второго и третьего вида и нули, которыми её дополняют до ровного размера
            if kind not in (0x7109871A, 0xF05368C0, 0x42726577) or kind == 0x42726577 and data[at + 12:at + 8 + size].strip(b'\0'): stop(f'{name}: лишнее в подписи')
            at += 8 + size
        at += 24
    count, length, where, note = struct.unpack_from('<H2IH', data, len(data) - 12)
    if at != start or where != start or start + length != len(data) - 22 or count != len(entries) or note: stop(f'{name}: лишнее в конце')


def content(z):
    """Оглавление архива: имя → запись. Двух записей с одним именем быть не должно, иначе за одной можно спрятать другую."""
    names = {i.filename: i for i in z.infolist()}
    if len(names) != len(z.infolist()): stop('в архиве два файла с одним именем')
    return names


def visible():
    """В исходниках не должно быть знаков, которых не видно на экране: с ними человек читает не тот код, который соберётся.
    Ещё Java до разбора кода меняет запись \\u000a на настоящий конец строки, и строка из комментария становится кодом. То же с кавычками,
    косой чертой и звёздочкой, поэтому так их писать нельзя."""
    hidden = re.compile(r'[\x00-\x08\x0b-\x1f\x7f-\x9f\xad\u034f\u061c\u115f\u1160\u180b-\u180f\u200b-\u200f\u2028-\u202e\u2060-\u206f\u3164\ufe00-\ufe0f\ufeff\uffa0\ufff0-\ufffb]')
    texts = [p for kind in ('*.java', '*.xml', '*.py', 'edits.txt', 'source.txt') for p in files('mod', kind) if WORK not in p.parents]
    for p in texts:
        for n, line in enumerate(p.read_bytes().decode('utf-8').split('\n'), 1):
            if hidden.search(line) or p.suffix == '.java' and re.search(r'\\u+00(0[ad]|2[27af]|5c)', line, re.I):
                stop(f'знак, который прячет код, в {p.as_posix()}, строка {n}')
    good('Исходники', f'Невидимых знаков, которые прячут код от читателя, нет. Просмотрено файлов: {len(texts)}')


def setup(apk):
    """Установщик: собираем заново и сравниваем все файлы APK, кроме начинки."""
    res, unsigned, own = WORK / 'res.zip', WORK / 'setup.apk', 'app.adskip.setup'
    aapt = TOOLS / ('aapt2.exe' if os.name == 'nt' else 'aapt2')
    run(aapt, 'compile', *files('mod/setup/res', '*'), '-o', res)
    run(aapt, 'link', '-o', unsigned, '-I', ANDROID, '--manifest', 'mod/setup/AndroidManifest.xml', '--rename-manifest-package', own, res)
    classes = javac(WORK / 'setup', files('mod/setup/java', '*.java'), '--release', '11', '-cp', ANDROID)
    code = dex(WORK / 'setup-dex', '--min-api', '28', *classes)
    with zipfile.ZipFile(unsigned) as z: ours = {n: z.read(n) for n in content(z)}
    ours |= {'classes.dex': code, 'assets/THIRD-PARTY.txt': Path('THIRD-PARTY.txt').read_bytes()}
    if set(content(apk)) != set(ours) | {'assets/recipe.txt', 'assets/mod.zip'}: stop('список файлов в APK: ' + ', '.join(content(apk)))
    for n, data in ours.items(): same(n, data, apk.read(n))
    good('Установщик', 'Код, манифест и ресурсы собраны из mod/setup и равны выложенным байт в байт. Лишних файлов в APK нет, между файлами тоже ничего')


def mod(pack, number):
    """Начинка установщика: код мода, библиотека и нейросети. Правки TikTok проверим потом, на готовом моде."""
    onnx = get('onnxruntime.aar', ONNX)
    with zipfile.ZipFile(onnx) as z:
        (WORK / 'onnxruntime.jar').write_bytes(z.read('classes.jar'))
        libs = {f'lib/arm64-v8a/{n}': z.read(f'jni/arm64-v8a/{n}') for n in ('libonnxruntime.so', 'libonnxruntime4j_jni.so')}
    stub = [p for p in files('mod/stub', '*.java') if p.parts[2] != 'android']
    javac(WORK / 'stub', stub, '--release', '11', '-cp', ANDROID)
    sources = files('mod/src', '*.java') + files('mod/neo/app', '*.java')
    classes = javac(WORK / 'mod', sources, '--release', '11', '-cp', path(WORK / 'stub', ANDROID, WORK / 'onnxruntime.jar'))
    code = dex(WORK / 'mod-dex', '--min-api', '26', '--classpath', WORK / 'stub', WORK / 'onnxruntime.jar', *classes)
    names = {n[4:]: n for n in content(pack) if n.startswith('add/')}
    if [n for n in content(pack) if not n.startswith(('add/', 'diff/'))]: stop('лишнее в mod.zip: ' + ', '.join(content(pack)))
    own = [n for n in names if re.fullmatch(r'classes\d+\.dex', n)]
    if len(own) != 1: stop(f'файлов кода мода {len(own)} вместо одного')
    ours = libs | {own[0]: code, 'assets/adskip/build.txt': number.encode()}
    ours |= {'assets/adskip/' + n: Path('mod/lib/models', n).read_bytes() for n in (*NETS, 'chars.json')}
    if set(names) != set(ours): stop('список файлов мода: ' + ', '.join(names))
    for n, data in ours.items(): same(n, data, pack.read(names[n]))
    good('Код мода', f'{own[0]} собран из mod/src и mod/neo/app и равен выложенному байт в байт, SHA-256 {sha(code)}')
    good('Библиотека ONNX Runtime', f'Та же, что выложила Microsoft на Maven Central: {ONNX}')
    for n, page in NETS.items():
        listed = json.loads(get(n + '.json', f'https://huggingface.co/api/models/{page}').read_text('utf-8'))
        if [x['lfs']['oid'] for x in listed if x['path'] == 'inference.onnx'] != [sha(ours['assets/adskip/' + n])]: stop(f'нейросеть {n} не та, что на {page}')
    good('Нейросети', 'Те же, что выложила PaddlePaddle: ' + ', '.join('https://huggingface.co/' + p for p in NETS.values()))
    return ours


def lines(path):
    """Строки «слово значение». Телефон читает их так же, поэтому ничего, кроме обычных знаков, здесь быть не должно."""
    text, out = path.read_bytes().decode('utf-8'), {}
    if not re.fullmatch(r'(?:[a-z]+ [ -~]+\n)+', text): stop(f'посторонние знаки в {path.name}')
    for line in text[:-1].split('\n'):
        word, value = line.split(' ', 1)
        out.setdefault(word, []).append(value)
    return out


def original(source):
    """Настоящий TikTok: подпись разработчика и каждый кусок, который качает телефон."""
    if not signed('tiktok.apk', TIKTOK): stop('TikTok подписан не разработчиком TikTok')
    recipe = lines(WORK / 'recipe.txt')
    chunks, alone = recipe.pop('chunk'), {k: recipe.pop(k) for k in ('target', 'digest', 'whole', 'size', 'libs')}
    if recipe != source or alone['target'] != [PACKAGE] or any(len(v) != 1 for v in alone.values()): stop('в recipe.txt не то, что в mod/setup/source.txt')
    digest, size = alone['digest'][0], {k: int(alone[k][0]) for k in ('whole', 'size', 'libs')}
    with open(WORK / 'tiktok.apk', 'rb') as f:
        for c in chunks:
            at, n, want = c.split()
            f.seek(int(at))
            if sha(f.read(int(n))) != want: stop(f'кусок TikTok с байта {at}')
        if f.seek(0, 2) != size['whole']: stop('размер TikTok')
    good('Обычный TikTok', f'Подписан разработчиком TikTok. Все куски, которые скачивает телефон ({len(chunks)}), взяты из него')
    return digest, size


def build(digest, size):
    """Собираем мод тем же кодом, что и телефон."""
    os.environ['ADSKIP_KEY_PASSWORD'] = secrets.token_hex(16)
    run(JDK / 'keytool', '-genkeypair', '-keystore', WORK / 'check.p12', '-storetype', 'PKCS12', '-alias', 'check', '-dname', 'CN=Check', '-keyalg', 'EC',
        '-groupname', 'secp256r1', '-validity', '1', '-storepass:env', 'ADSKIP_KEY_PASSWORD')
    own = 'app/adskip/setup'
    javac(WORK / 'phone', [f'mod/setup/java/{own}/{n}.java' for n in ('Zip', 'Delta', 'Seal', 'Recipe', 'Make')] + [f'mod/setup/pc/{own}/Check.java'])
    if java('-Xmx1g', '-cp', WORK / 'phone', 'app.adskip.setup.Check', WORK).strip() != digest: stop('отпечаток готового мода')
    if (WORK / 'mod.apk').stat().st_size != size['size']: stop('размер готового мода')
    good('Готовый мод', f'Собран из TikTok тем же кодом, что и на телефоне. Отпечаток тот, который ждёт установщик: {digest}')


def described(code):
    """Какие классы описаны в файле кода: разбор заголовка .dex."""
    strings, types, own = (struct.unpack_from('<II', code, at) for at in (0x38, 0x40, 0x60))
    for i in range(own[0]):
        kind = struct.unpack_from('<I', code, own[1] + 32 * i)[0]
        at = struct.unpack_from('<I', code, strings[1] + 4 * struct.unpack_from('<I', code, types[1] + 4 * kind)[0])[0]
        while code[at] & 128: at += 1
        yield code[at + 1:code.index(0, at + 1)].decode('utf-8', 'replace')


def compare(ours, size):
    """Сравниваем готовый мод с TikTok файл за файлом. Чем отличаются файлы кода, видно в списке команд."""
    for d in ('before', 'after', 'made', 'edits'): (WORK / d).mkdir()
    with zipfile.ZipFile(WORK / 'tiktok.apk') as old, zipfile.ZipFile(WORK / 'mod.apk') as new:
        a, b = content(old), content(new)
        for n in set(a) - set(b):
            if not re.fullmatch(r'lib/armeabi-v7a/.*|stamp-cert-sha256|META-INF/[^/]+\.(RSA|SF|MF|EC|DSA)', n): stop('в моде пропал файл ' + n)
        if set(b) - set(a) != set(ours): stop('новые файлы в моде: ' + ', '.join(set(b) - set(a)))
        for n in ours: same(n, ours[n], new.read(n))
        if sum(i.file_size for n, i in b.items() if n.startswith('lib/')) != size['libs']: stop('размер библиотек')
        changed = {}
        for n in set(a) & set(b):
            x, y = old.read(n), new.read(n)
            if x != y: changed[n] = x, y
        codes = [n for n in a if re.fullmatch(r'classes\d*\.dex', n)]
        kept = len(set(a) & set(b)) - len(changed)
    with zipfile.ZipFile(WORK / 'mod.zip') as pack:
        if {n[5:] for n in content(pack) if n.startswith('diff/')} != set(changed): stop('изменены файлы ' + ', '.join(changed))
    x, y = changed.pop('AndroidManifest.xml')
    same('AndroidManifest.xml', rename.manifest(x, PACKAGE, LABEL)[0], y)
    if set(changed) - set(codes): stop('изменены файлы ' + ', '.join(set(changed) - set(codes)))
    good('Остальное в TikTok', f'{kept} файлов в моде те же байт в байт. Другие только AndroidManifest.xml и {len(changed)} файлов кода из {len(codes)}. '
         'Убраны прежняя подпись и библиотеки для 32-битных телефонов')

    aapt = TOOLS / ('aapt2.exe' if os.name == 'nt' else 'aapt2')
    x, y = (run(aapt, 'dump', 'xmltree', '--file', 'AndroidManifest.xml', WORK / n).splitlines() for n in ('tiktok.apk', 'mod.apk'))
    lines = [l for l in list(difflib.unified_diff(x, y, lineterm='', n=0))[2:] if l[0] in '+-']
    if not lines or [l for l in lines if not l[1:].strip().startswith('A: http://schemas.android.com/apk/res/android:label(')]: stop('манифест:\n' + '\n'.join(lines))
    good('Разрешения', f'Те же, что у обычного TikTok. В манифесте другое только название приложения: {LABEL}')

    # Каждую правку из edits.txt вносит программа Patch. Должно выйти то же, что в моде
    where = {k: n for n, (x, y) in changed.items() for k in described(x)}
    edits = {n: [] for n in changed}
    for line in Path('mod/edits.txt').read_text('utf-8').splitlines():
        if not line.strip() or line[0] == '#': continue
        word = line.split()
        if word[2].split('->')[0] not in where: stop('правка не в том файле: ' + line)
        edits[where[word[2].split('->')[0]]].append(' '.join(word[2:6]))
    jars = path(*(get(link.rsplit('/', 1)[1], link, want=want) for link, want in LIBS.items()))
    javac(WORK / 'tools', ['mod/java/Patch.java', 'mod/java/Look.java'], '-cp', jars)

    def patch(n):
        for d, data in ('before', changed[n][0]), ('after', changed[n][1]), ('edits', '\n'.join(edits[n]).encode()): (WORK / d / n).write_bytes(data)
        java('-Xmx1g', '-cp', path(WORK / 'tools', jars), 'Patch', WORK / 'before' / n, WORK / 'made' / n, WORK / 'edits' / n)
        same(n, (WORK / 'made' / n).read_bytes(), changed[n][1])
    with ThreadPoolExecutor(2) as pool: list(pool.map(patch, changed))
    good('Правки в TikTok', f'Все {sum(map(len, edits.values()))} взяты из mod/edits.txt. После них {len(changed)} файлов кода равны тем, что в моде, байт в байт')

    text = java('-Xmx2g', '-cp', path(WORK / 'tools', jars), 'Look', WORK / 'before', WORK / 'after', fine=(0, 3)).strip()
    print(text, flush=True)
    if not text.endswith(', других отличий 0.'): stop('в коде TikTok есть отличия, которых быть не должно')
    (WORK / 'changes.txt').write_text(text + '\n', 'utf-8', newline='\n')
    if Path('docs/changes.txt').read_text('utf-8') != text + '\n': stop('список команд в docs/changes.txt, свежий лежит в mod/check/changes.txt')
    good('Что добавлено в TikTok', text.splitlines()[-1] + ' Тот же список лежит в docs/changes.txt')
    return text


def main():
    sys.stdout.reconfigure(encoding='utf-8')
    given = [Path(p).resolve() for p in sys.argv[1:]]
    version = run(JDK / 'javac', '-version').strip()
    if not version.startswith('javac 26'): sys.exit(f'нужен JDK 26, а здесь {version}: другой соберёт другие байты')
    WORK.mkdir(exist_ok=True)
    for p in WORK.iterdir():
        if p.is_dir(): shutil.rmtree(p)
        elif p.resolve() not in given: p.unlink()
    visible()
    source = lines(Path('mod/setup/source.txt'))
    for i, (name, links) in enumerate((('release.apk', [source['home'][0] + '/download/TikTok-AdSkip.apk']), ('tiktok.apk', source['link']))):
        # Java на Windows не понимает путей с русскими буквами, поэтому свои файлы тоже кладём в рабочую папку
        if i >= len(given): get(name, *links)
        elif given[i] != (WORK / name).resolve(): shutil.copyfile(given[i], WORK / name)
    mark = sha((WORK / 'release.apk').read_bytes())
    print('TikTok-AdSkip.apk, SHA-256', mark, flush=True)
    with zipfile.ZipFile(WORK / 'release.apk') as apk:
        for n in ('mod.zip', 'recipe.txt'): (WORK / n).write_bytes(apk.read('assets/' + n))
        for n in ('release.apk', 'mod.zip'): solid(n)
        setup(apk)
    with zipfile.ZipFile(WORK / 'mod.zip') as pack: ours = mod(pack, source['build'][0])
    digest, size = original(source)
    build(digest, size)
    text = compare(ours, size)
    if not signed('release.apk', ADSKIP): stop('APK подписан не ключом этого проекта')
    good('Подпись APK', f'Ключ этого проекта, SHA-256 сертификата {ADSKIP}')
    print('\nВСЁ СОВПАЛО', flush=True)
    note('notice', 'Всё совпало', f'APK из Releases собран из этих исходников. Его SHA-256: {mark}\n' + '\n'.join(f'{a}. {b}' for a, b in done))
    if 'GITHUB_STEP_SUMMARY' in os.environ:
        table = ''.join(f'| {a} | {b} |\n' for a, b in done)
        with open(os.environ['GITHUB_STEP_SUMMARY'], 'a', encoding='utf-8') as f:
            f.write(f'## Выложенный APK собран из этих исходников\n\nTikTok-AdSkip.apk, SHA-256 `{mark}`\n\n| Что сверено | Итог |\n| --- | --- |\n{table}\n'
                    f'<details><summary>Все команды, которые мод добавляет в TikTok</summary>\n\n```\n{text}\n```\n\n</details>\n')


if __name__ == '__main__':
    try: main()
    except SystemExit as e:
        note('error', 'Сверка не прошла', str(e.code))
        raise
