"""Проверяет антивирусом ClamAV установщик и готовый мод.

    python3 mod/clamav.py        после mod/check.py, на Linux, где стоит ClamAV со свежими базами

Сначала ClamAV смотрит оба APK целиком, потом каждый файл из них по отдельности: вдруг он разобрал архив не до конца.

Файл больше своего предела ClamAV пропускает и пишет, что он чистый. Готовый мод весит около 642 МБ и в обычный предел не влезает, поэтому
пределы здесь подняты выше его размера, а пропуск считается ошибкой. Сколько файлов и мегабайт проверено на самом деле, сценарий сверяет сам.

В конце он проверяет себя: кладёт в копии обоих APK тестовый вирус EICAR и ставит маленькие пределы. Каждая такая проба должна стать красной.
"""
import datetime, email.utils, io, os, re, shutil, struct, subprocess, sys, zipfile
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

sys.path.insert(0, 'mod')
import check
from stealer_test import copy

WORK = check.WORK / 'clamav'
BASES = Path('/var/lib/clamav')
OLD = 3  # дней: если базы старше, проверка не считается
LIMIT = 2000 << 20  # больше ClamAV не умеет
COMMON = '--stdout', '--recursive', '--alert-exceeds-max=yes', '--alert-encrypted-archive=yes', f'--fail-if-cvd-older-than={OLD}'
# Ноль здесь означает «без предела». Там, где стоит 2000M, ноль означал бы «не смотреть вовсе»
LIMITS = {'max-filesize': '2000M', 'max-scansize': '0', 'max-files': '0', 'max-recursion': '100', 'max-dir-recursion': '100', 'max-scantime': '0',
          'pcre-max-filesize': '0', 'max-embeddedpe': '2000M', 'max-htmlnormalize': '2000M', 'max-htmlnotags': '2000M', 'max-scriptnormalize': '2000M',
          'max-ziptypercg': '2000M',
          # Кроме подписей в базах лежат маленькие программы. По умолчанию каждой дают 10 секунд, здесь минуту. Не успела: ошибка
          'bytecode-timeout': str(60 * 1000)}
# Кроме одной. Она ищет в APK две дыры Android 2013 года и для этого сравнивает имена файлов каждое с каждым:
# https://blog.talosintelligence.com/bytecode-covering-android/. В готовом моде 23 тысячи файлов, и ей не хватило даже получаса. На установщике
# она успевает, а в готовом моде те же две дыры ищет функция holes
SLOW = 'BC.Legacy.Exploit.Andr-2.{Extra_Field,Master_Key}'
UNITS = {'B': 1, 'KB': 1 << 10, 'KIB': 1 << 10, 'MB': 1 << 20, 'MIB': 1 << 20, 'GB': 1 << 30, 'GIB': 1 << 30}


def run(*words):
    """Запускает программу. Отвечает: код и всё, что она написала."""
    p = subprocess.run(list(map(str, words)), stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, encoding='utf-8', errors='replace')
    return p.returncode, p.stdout


def number(n): return f'{n:,}'.replace(',', ' ')


def size(n): return f'{n / 1e9:.2f} ГБ'.replace('.', ',') if n >= 1e9 else f'{n / 1e6:.0f} МБ'


def bases(now):
    """Какие базы стоят. Отвечает: версия ClamAV, номер и дата ежедневной базы. Старые или битые базы останавливают проверку."""
    code, text = run('clamscan', '--version')
    engine = re.match(r'ClamAV ([\d.]+)', text)
    if code or not engine: stop('ClamAV не запускается: ' + text[:300])
    found = {}
    for name in 'main', 'daily', 'bytecode':
        file = next((p for kind in ('cld', 'cvd') if (p := BASES / f'{name}.{kind}').exists()), None)
        if not file: stop(f'нет базы {name}: freshclam её не скачал')
        code, text = run('sigtool', '--info', file)
        facts = dict(re.findall(r'^([A-Z][\w ]+): *(.+?)\s*$', text, re.M))
        if code or not re.search(r'^Verification:? OK', text, re.M) or not {'Version', 'Build time'} <= facts.keys():
            stop(f'база {file.name} не прошла свою проверку подписи: {text[-300:]}')
        found[name] = facts['Version'], email.utils.parsedate_to_datetime(facts['Build time'])
    version, built = found['daily']
    if now - built > datetime.timedelta(days=OLD): stop(f'базы от {built:%d.%m.%Y}: старше {OLD} дней, freshclam их не обновил')
    return engine[1], version, built


def unpack(apk, to):
    """Раскладывает архив и архивы внутри него по отдельным файлам. Отвечает: {путь: чем был}.

    Файлы получают номера: так не потеряется ни один, даже если имена совпадут или отличаются только большими буквами."""
    out = {}
    with zipfile.ZipFile(apk) as z:
        for n, item in enumerate(z.infolist()):
            if item.is_dir(): continue
            if item.compress_type not in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED) or item.flag_bits & 1 or item.file_size >= LIMIT:
                stop(f'{item.filename} в {apk.name} ClamAV мог бы не прочитать: сжатие {item.compress_type}, размер {item.file_size}')
            file = to / f'{n:05}-{re.sub(r"[^A-Za-z0-9._-]", "_", item.filename)[-80:]}'
            file.parent.mkdir(parents=True, exist_ok=True)
            with z.open(item) as src, open(file, 'xb') as dst: shutil.copyfileobj(src, dst, 1 << 20)
            if file.stat().st_size != item.file_size: stop(f'{item.filename} распакован не целиком')
            out[file] = item.filename
            if item.filename == 'assets/mod.zip': out |= {p: f'mod.zip/{name}' for p, name in unpack(file, to / 'mod.zip').items()}
    return out


def scan(path, **limits):
    """Проверяет файл или папку. Отвечает: код ClamAV, что он нашёл, ошибки, итог в числах."""
    code, text = run('clamscan', *COMMON, *(f'--{k}={v}' for k, v in {**LIMITS, **{k.replace('_', '-'): v for k, v in limits.items()}}.items()), path)
    body, _, end = text.partition('SCAN SUMMARY')
    found = re.findall(r'^(.+?): (\S+) FOUND$', body, re.M)
    errors = [line for line in body.splitlines() if re.match(r'(ERROR|LibClamAV Error)\b', line) or line.endswith(' ERROR')]
    warnings = sorted({line for line in body.splitlines() if re.match(r'(WARNING|LibClamAV Warning)\b', line)})
    return code, found, errors, dict(re.findall(r'^([A-Z][\w ]+): *(.+?)\s*$', end, re.M)), warnings


def volume(text):
    """«1.87 GiB (…)» в байты."""
    m = re.match(r'([\d.]+) *([KMG]?i?B)', text or '', re.I)
    return float(m[1]) * UNITS[m[2].upper()] if m else 0


def holes(file):
    """Две дыры Android 2013 года, из-за которых в подписанный APK подкладывали чужие файлы: Master Key и Extra Field. Отвечает, где они есть.

    Первая: два файла с одним именем, Android проверял один, а запускал другой. Вторая: длина в заголовке от 32768, Android считал её
    отрицательной и читал не то место. Заодно имя файла сверяется с тем, что записано перед самим файлом.
    """
    out, seen = [], set()
    with zipfile.ZipFile(file) as z:
        for item in z.infolist():
            z.fp.seek(item.header_offset)
            name, extra = struct.unpack('<26xHH', z.fp.read(30))
            if item.filename in seen: out.append(f'два файла с именем {item.filename}')
            seen.add(item.filename)
            if max(name, extra, len(item.extra), len(item.comment)) >= 0x8000: out.append(f'слишком длинный заголовок у {item.filename}')
            if z.fp.read(name) != item.orig_filename.encode('utf-8' if item.flag_bits & 0x800 else 'cp437'): out.append(f'два разных имени у {item.filename}')
    return out


def holed():
    """Крошечные архивы с такими дырами: на каждом holes обязана сработать."""
    def pack(*names, extra=b''):
        data = io.BytesIO()
        with zipfile.ZipFile(data, 'w') as z:
            for name in names:
                item = zipfile.ZipInfo(name)
                item.extra = extra
                z.writestr(item, b'dex')
        return data.getvalue()
    pair = pack('classes.dex', 'classes.dey')
    return {'Master Key': pair.replace(b'classes.dey', b'classes.dex'), 'Extra Field': pack('classes.dex', extra=struct.pack('<HH', 0xcafe, 0x7ffc) + bytes(0x7ffc)),
            'другое имя в заголовке': pair.replace(b'classes.dey', b'classes.dez', 1)}


def doubts(result, files, weight, slow=False):
    """Почему эту проверку нельзя назвать чистой. Пустой список: ClamAV посмотрел всё и ничего не нашёл. slow: программе SLOW можно не успеть."""
    code, found, errors, total, warnings = result
    bad = [f'{Path(path).name}: {"проверен не полностью, " if "Limits.Exceeded" in name else ""}{name}' for path, name in found]
    bad += errors[:10]
    # Про каждую такую программу ClamAV пишет две строки: «timed out» без имени и «failed to run» с именем
    late = [line for line in warnings if 'failed to run' in line] or [line for line in warnings if 'timed out' in line]
    bad += [f'проверен не полностью, программа из баз не доработала: {line}' for line in late if not (slow and f"'{SLOW}'" in line and 'time limit' in line)]
    if code: bad.append(f'ClamAV закончил с кодом {code}')
    if total.get('Infected files') != '0': bad.append(f'заражённых файлов: {total.get("Infected files", "неизвестно")}')
    if 'Total errors' in total: bad.append(f'ошибок: {total["Total errors"]}')
    if int(total.get('Known viruses', 0)) < 1_000_000: bad.append(f'загружено подписей: {total.get("Known viruses", 0)}, это не вся база')
    if total.get('Scanned files') != str(files): bad.append(f'проверено файлов: {total.get("Scanned files", 0)}, а было {files}')
    if volume(total.get('Data scanned')) < weight * .99 - (1 << 14): bad.append(f'просмотрено {total.get("Data scanned", "0")}, а весит это {size(weight)}')
    return bad


def eicar():
    """Тестовый вирус EICAR: 68 безвредных байт, которые по уговору находит любой антивирус. Записан кусками, иначе антивирус найдёт этот сценарий."""
    return ''.join(('X5O!P%@AP[4', '\\PZX54(P^)', '7CC)7}$EICAR', '-STANDARD-ANTI', 'VIRUS-TEST', '-FILE!$H+H*')).encode()


def proofs(release, mod, small):
    """Пробы, каждая из которых должна стать красной: [(что сделали, что проверяем, пределы, что ClamAV должен ответить)]."""
    nested, last, folder = WORK / 'eicar-setup.apk', WORK / 'eicar-mod.apk', WORK / 'eicar-files'
    nested.write_bytes(copy(release.read_bytes(), inside={'eicar.com': eicar()}).getvalue())
    shutil.copyfile(mod, last)
    with zipfile.ZipFile(last, 'a') as z: z.writestr('assets/eicar.com', eicar())
    shutil.copytree(small, folder)
    (folder / 'mod.zip/eicar.com').write_bytes(eicar())
    return [('EICAR в архиве внутри копии установщика', nested, {}, 'eicar'),
            ('EICAR последним файлом в копии мода', last, {}, 'eicar'),
            ('EICAR среди распакованных файлов', folder, {}, 'eicar'),
            ('готовый мод при пределе 1 МБ на файл', mod, {'max_filesize': '1M'}, 'maxfilesize'),
            ('готовый мод при пределе 10 файлов', mod, {'max_files': '10'}, 'maxfiles')]


def stop(text):
    """Проверка не вышла. Причину видно на странице запуска и тем, кто не вошёл в GitHub."""
    check.note('error', 'Проверка ClamAV не завершена', text)
    sys.exit('ПРОВЕРКА НЕ ЗАВЕРШЕНА: ' + text)


def main():
    sys.stdout.reconfigure(encoding='utf-8')
    release, mod = check.WORK / 'release.apk', check.WORK / 'mod.apk'
    engine, version, built = bases(datetime.datetime.now(datetime.timezone.utc))
    print(f'ClamAV {engine}, базы {version} от {built:%d.%m.%Y}', flush=True)
    if WORK.exists(): shutil.rmtree(WORK)
    parts = [WORK / 'setup', *(WORK / f'mod{n}' for n in range(3))]
    names = unpack(release, parts[0])
    inside = unpack(mod, WORK / 'mod')
    # Готовый мод большой: делим его файлы на три папки, чтобы проверять их одновременно
    weights = dict.fromkeys(parts[1:], 0)
    for file in sorted(inside, key=lambda p: -p.stat().st_size):
        part = min(weights, key=weights.get)
        weights[part] += file.stat().st_size
        part.mkdir(exist_ok=True)
        names[file.rename(part / file.name)] = inside[file]
    files = [p for p in names if p.stat().st_size]  # пустые файлы ClamAV не считает
    here = {part: [p for p in files if part in p.parents] for part in parts}
    if sum(map(len, here.values())) != len(files): stop('распакованные файлы потерялись по дороге')

    jobs = [('установщик целиком', release, {}), ('готовый мод целиком', mod, {}), ('файлы установщика', parts[0], {})]
    jobs += [(f'файлы готового мода, часть {n}', part, {}) for n, part in enumerate(parts[1:], 1)]
    tests = proofs(release, mod, parts[0])
    with ThreadPoolExecutor(3) as pool:  # каждому ClamAV нужно больше гигабайта памяти
        results = list(pool.map(lambda job: scan(job[1], **job[2]), jobs + [t[:3] for t in tests]))

    bad, seen, signatures, late = [], [], 0, False
    for (what, path, _), result in zip(jobs, results):
        mine = here.get(path, [path])
        weight = sum(p.stat().st_size for p in mine)
        signatures = result[3].get('Known viruses', '0')
        reasons = doubts(result, len(mine), weight, slow=path == mod)
        late = late or path == mod and any(SLOW in line for line in result[4])
        for path, name in result[1]: print(f'  {names.get(Path(path), path)}: {name}')
        for line in result[4][:5]: print(f'  {line}')
        bad += [f'{what}: {reason}' for reason in reasons]
        seen.append((what, len(mine), size(weight), result[3].get('Time', '').split(' (')[0], 'ничего не нашёл' if not reasons else 'НЕ ЧИСТО'))
        print(*seen[-1], sep=' | ', flush=True)
    for what, path in ('установщике', release), ('готовом моде', mod):
        found = holes(path)
        bad += [f'дыра в {what}: {reason}' for reason in found[:10]]
        seen.append((f'Две старые дыры Android в {what}, ищет mod/clamav.py', '', '', '', 'НАШЛИСЬ' if found else 'нет'))
        print(*seen[-1], sep=' | ', flush=True)
    missed = [name for name, data in holed().items() if not holes(io.BytesIO(data))]
    bad += [f'проба не сработала: дыра {name}' for name in missed]
    seen.append(('Проба: архивы с этими дырами', '', '', '', 'НЕ ПОЙМАЛ' if missed else 'поймал все'))
    print(*seen[-1], sep=' | ', flush=True)
    for (what, _, _, word), (code, found, _, total, _) in zip(tests, results[len(jobs):]):
        said = [name for _, name in found]
        fine = code and said and all(word in name.lower() for name in said)
        if not fine: bad.append(f'проба не сработала: {what}. Код {code}, ответ: {", ".join(said) or "чисто"}')
        seen.append((f'Проба: {what}', '', '', total.get('Time', '').split(' (')[0], f'поймал: {said[0]}' if fine else 'НЕ ПОЙМАЛ'))
        print(*seen[-1], sep=' | ', flush=True)

    base = f'ClamAV {engine}, базы {version} от {built:%d.%m.%Y}, подписей {number(int(signatures))}'
    what = f'Проверены оба APK целиком ({size(release.stat().st_size + mod.stat().st_size)}) и {number(len(files))} файлов из них по отдельности'
    if late: what += (f'. На готовом моде за минуту не успела одна программа из баз, {SLOW}: она ищет две дыры Android 2013 года. '
                      'Их там проверил сам сценарий' + (', таких дыр нет' if not bad else ''))
    if 'GITHUB_STEP_SUMMARY' in os.environ:
        with open(os.environ['GITHUB_STEP_SUMMARY'], 'a', encoding='utf-8') as f:
            f.write(f'## Антивирус ClamAV: {"ничего не нашёл" if not bad else "есть вопросы"}\n\n{base}. {what}.\n\n| Что | Файлов | Весит | Время | Ответ |\n|---|---|---|---|---|\n')
            f.writelines(f'| {" | ".join(map(str, row))} |\n' for row in seen)
            f.writelines(f'\n- {line}' for line in bad)
    if bad:
        check.note('error', 'ClamAV', f'{base}. ' + '\n'.join(bad[:30]))
        sys.exit('\nНЕ ЧИСТО\n' + '\n'.join(bad))
    print(f'\nНИЧЕГО НЕ НАШЁЛ\n{base}. {what}.')
    check.note('notice', 'ClamAV ничего не нашёл', f'{base}. {what}. Тестовый вирус EICAR в копиях обоих APK он нашёл, пропуск больших файлов считает ошибкой.')


if __name__ == '__main__': main()
