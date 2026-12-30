"""Отправляет установщик и код мода на VirusTotal, дожидается ответа антивирусов и пишет счёт в описание релиза.

    python3 mod/virustotal.py scan [тег]     проверить файлы релиза, нужен ключ в VT_API_KEY
    python3 mod/virustotal.py note [тег]     дописать результат из VT_TEXT в описание релиза, ключ не нужен
    python3 mod/virustotal.py show [тег]     показать, каким станет описание, и ничего не менять

Без тега берётся последний релиз. Обычно это запускает .github/workflows/virustotal.yml, когда выходит новая версия.

На VirusTotal уходят два файла: TikTok-AdSkip.apk, который и так лежит в Releases, и classes58.dex из него, это весь код мода. Готовый мод туда
не отправляется: это изменённый TikTok, раздавать его нельзя. Его проверяет mod/clamav.py.

Если антивирус сработал или проверка не вышла, это тоже попадает в описание релиза, а запуск становится красным.
"""
import datetime, http.client, io, json, os, subprocess, sys, tempfile, time, urllib.error, urllib.parse, urllib.request, uuid, zipfile
from pathlib import Path

sys.path.insert(0, 'mod')
import check

API = 'https://www.virustotal.com/api/v3'
PAGE = 'https://www.virustotal.com/gui/file/{}/detection'
REPO = os.environ.get('GITHUB_REPOSITORY', '123456798zz3-arch/TikTok-AdSkip')
APK, DEX = 'TikTok-AdSkip.apk', 'classes58.dex'
PAUSE = 16         # секунд между запросами: бесплатному ключу можно 4 в минуту
WAIT = 30 * 60     # секунд ждём антивирусы
TRIES = 5
ENOUGH = 40        # если ответило меньше антивирусов, это не проверка
START, END = '<!-- virustotal -->', '<!-- /virustotal -->'
AGAIN = '**Повторная проверка.** '


class Failed(Exception):
    """Проверка не вышла. Текст ошибки увидят все, поэтому адресов загрузки и ответов сервера целиком в нём нет."""


class Stay(urllib.request.HTTPRedirectHandler):
    """Не переходит по перенаправлениям: вместе с запросом ушёл бы и ключ."""
    def redirect_request(self, *_): return None


class VirusTotal:
    def __init__(self, key):
        self.key, self.last, self.web = key, -PAUSE, urllib.request.build_opener(Stay)

    def once(self, method, url, body=None, kind=None):
        """Один запрос. Отвечает: код, ответ, сколько секунд сервер просит подождать."""
        time.sleep(max(0, self.last + PAUSE - time.monotonic()))
        ask = urllib.request.Request(url, body, {'x-apikey': self.key, 'Accept': 'application/json', **({'Content-Type': kind} if kind else {})}, method=method)
        try:
            with self.web.open(ask, timeout=300) as r: code, data, wait = r.status, r.read(), None
        except urllib.error.HTTPError as e: code, data, wait = e.code, e.read(), e.headers.get('Retry-After')
        except (OSError, http.client.HTTPException) as e: code, data, wait = 0, b'', None; print(f'  нет связи: {type(e).__name__}')
        finally: self.last = time.monotonic()
        try: answer = json.loads(data)
        except ValueError: answer = {}
        return code, answer if isinstance(answer, dict) else {}, int(wait) if (wait or '').isdigit() else None

    def ask(self, method, url, fine=(), **more):
        """Запрос с повторами, если сервер занят или связь пропала. fine: коды ошибок, с которыми разберётся тот, кто спросил."""
        for n in range(TRIES):
            code, answer, wait = self.once(method, url() if callable(url) else url, **more)
            if code == 200 or code in fine: return code, answer
            if code in (401, 403): raise Failed(f'VirusTotal не принял ключ VT_API_KEY, код {code}')
            if code and code != 429 and code < 500: raise Failed(f'VirusTotal отказал, код {code} {answer.get("error", {}).get("code", "")}'.strip())
            wait = wait if wait is not None else 60 if code == 429 else 20 * 2 ** n
            if wait > 600: raise Failed('на сегодня запросы к VirusTotal кончились')
            print(f'  код {code}, повтор через {wait} с', flush=True)
            if n < TRIES - 1: self.sleep(wait)
        raise Failed(f'VirusTotal не отвечает, последний код {code}')

    def sleep(self, seconds): time.sleep(seconds)

    def door(self):
        """Адрес для загрузки: обычная берёт только до 32 МБ. Годится на один раз, поэтому на каждую попытку новый."""
        url = self.ask('GET', f'{API}/files/upload_url')[1].get('data', '')
        here, home = urllib.parse.urlsplit(url if isinstance(url, str) else ''), urllib.parse.urlsplit(API)
        if here.scheme != home.scheme or not (here.netloc == home.netloc or (here.hostname or '').endswith('.virustotal.com')):
            raise Failed('VirusTotal дал чужой адрес для загрузки')
        return url

    def send(self, name, data):
        """Отправляет файл. Отвечает номером проверки."""
        edge = uuid.uuid4().hex
        body = (f'--{edge}\r\nContent-Disposition: form-data; name="file"; filename="{name}"\r\nContent-Type: application/octet-stream\r\n\r\n'.encode()
                + data + f'\r\n--{edge}--\r\n'.encode())
        code, answer = self.ask('POST', self.door, fine=(409,), body=body, kind=f'multipart/form-data; boundary={edge}')
        if code == 409: answer = self.ask('POST', f'{API}/files/{check.sha(data)}/analyse', body=b'')[1]  # такой файл там уже проверяют
        number = answer.get('data', {}).get('id')
        if not number: raise Failed('VirusTotal не сказал номер проверки')
        return number

    def result(self, number, digest, until):
        """Ждёт, пока антивирусы ответят. Отвечает: сколько чего и когда."""
        while True:
            answer = self.ask('GET', f'{API}/analyses/{urllib.parse.quote(number, safe="")}')[1]
            facts = answer.get('data', {}).get('attributes', {})
            if facts.get('status') == 'completed': break
            if time.monotonic() > until: raise Failed(f'антивирусы не ответили за {WAIT // 60} минут')
            self.sleep(14)
        if answer.get('meta', {}).get('file_info', {}).get('sha256', digest) != digest: raise Failed('VirusTotal ответил про другой файл')
        stats = facts.get('stats', {})
        bad, odd = stats.get('malicious', 0), stats.get('suspicious', 0)
        said = bad + odd + stats.get('undetected', 0) + stats.get('harmless', 0)
        silent = stats.get('timeout', 0) + stats.get('confirmed-timeout', 0) + stats.get('failure', 0)
        if said < ENOUGH and not bad + odd: raise Failed(f'антивирусов ответило всего {said}, этого мало')
        if not isinstance(facts.get('date'), int): raise Failed('VirusTotal не сказал, когда проверял')
        return bad, odd, said, silent, datetime.datetime.fromtimestamp(facts['date'], datetime.timezone.utc)


def gh(*words, **more):
    """Спрашивает GitHub через его же программу gh."""
    p = subprocess.run(['gh', 'api', *words], capture_output=True, text=True, encoding='utf-8', timeout=120, **more)
    if p.returncode: raise Failed('GitHub не ответил: ' + p.stderr.strip()[:300])
    return json.loads(p.stdout)


def release(tag): return gh(f'repos/{REPO}/releases/' + (f'tags/{tag}' if tag else 'latest'))


def download(tag):
    """APK со страницы релиза."""
    with urllib.request.urlopen(f'https://github.com/{REPO}/releases/download/{urllib.parse.quote(tag)}/{APK}', timeout=300) as r: return r.read()


def files(facts):
    """Что проверять. Отвечает: [(как назвать, имя файла, содержимое)]."""
    apk = download(facts['tag_name'])
    real = next((a.get('digest') for a in facts['assets'] if a['name'] == APK), None)
    if real != 'sha256:' + check.sha(apk): raise Failed(f'{APK} скачался не таким, каким лежит в релизе')
    with zipfile.ZipFile(io.BytesIO(apk)) as z, zipfile.ZipFile(io.BytesIO(z.read('assets/mod.zip'))) as mod: dex = mod.read('add/' + DEX)
    return [('Установщик', APK, apk), ('Код мода', DEX, dex)]


def times(n): return f'{n} {"раз" if n % 10 not in (2, 3, 4) or n % 100 in (12, 13, 14) else "раза"}'


def scan(facts, key):
    """Проверяет файлы релиза. Отвечает: чем кончилось (clean, found или failed) и текст для описания."""
    state, rows, when = 'clean', [], None
    try:
        if not key: raise Failed('в настройках репозитория нет ключа VT_API_KEY')
        service, items = VirusTotal(key), files(facts)
        numbers = [service.send(name, data) for _, name, data in items]
    except Failed as e: return 'failed', f'Проверка не завершена: {e}.'
    until = time.monotonic() + WAIT
    for (title, name, data), number in zip(items, numbers):
        link = PAGE.format(check.sha(data))
        try: bad, odd, said, silent, date = service.result(number, check.sha(data), until)
        except Failed as e:
            state = 'failed' if state == 'clean' else state
            rows.append(f'| {title}, `{name}` | проверка не завершена: {e} | | [отчёт]({link}) |')
            continue
        when = max(when or date, date)
        if bad + odd: state = 'found'
        score = f'**сработали: вредный {times(bad)}, подозрительный {times(odd)}**' if bad + odd else 'ничего не нашли'
        rows.append(f'| {title}, `{name}` | {score} | {said}{f", ещё {silent} не успели" if silent else ""} | [отчёт]({link}) |')
        print(f'{name}: {score}, ответили {said}, {date:%d.%m.%Y %H:%M} UTC', flush=True)
    text = [f'Проверено {when:%d.%m.%Y} в {when:%H:%M} UTC.' if when else 'Проверка не завершена.', '', '| Файл | Антивирусы | Сколько ответило | |', '|---|---|---|---|', *rows, '',
            'Это счёт на момент проверки, свежий виден по ссылке.' + (' Там же видно, кто именно сработал.' if state == 'found' else '')
            + ' Готового мода здесь нет: внутри него TikTok, раздавать его нельзя.']
    return state, '\n'.join(text)


def put(body, text, state='clean', mark=''):
    """Описание релиза с новым результатом. Меняет только своё место между пометками, остальной текст не трогает.

    Если новая проверка не вышла, прежний результат остаётся на месте, а о неудаче появляется строка под ним. Но только если он про тот же
    APK, mark это его SHA-256: описание могли скопировать из прошлого выпуска вместе с чужим результатом.
    """
    block = lambda text: f'{START}\n### VirusTotal\n\n{text.strip()}\n{END}'
    marks = body.count(START), body.count(END)
    if marks == (0, 0): return f'{body.rstrip()}\n\n{block(text)}\n'.lstrip()
    if marks != (1, 1) or body.index(START) > body.index(END): raise Failed('в описании релиза испорчены пометки virustotal, поправь их вручную')
    old = body[body.index(START) + len(START):body.index(END)].replace('\r\n', '\n').strip().removeprefix('### VirusTotal').split(AGAIN)[0].strip()
    if state == 'failed' and mark and f']({PAGE.format(mark)})' in old: text = f'{old}\n\n{AGAIN}{text.strip()}'
    return body[:body.index(START)] + block(text) + body[body.index(END) + len(END):]


def main():
    sys.stdout.reconfigure(encoding='utf-8')
    what, tag = sys.argv[1], sys.argv[2] if len(sys.argv) > 2 else ''
    try:
        facts = release(tag)
        if what == 'scan':
            state, text = scan(facts, os.environ.get('VT_API_KEY', '').strip())
            print(f'\n{state}\n{text}')
            check.note('notice' if state == 'clean' else 'error', f'VirusTotal о релизе {facts["tag_name"]}', text)
            if 'GITHUB_STEP_SUMMARY' in os.environ:
                with open(os.environ['GITHUB_STEP_SUMMARY'], 'a', encoding='utf-8') as f: f.write(f'## VirusTotal о релизе {facts["tag_name"]}\n\n{text}\n')
            if 'GITHUB_OUTPUT' in os.environ:
                edge = uuid.uuid4().hex
                with open(os.environ['GITHUB_OUTPUT'], 'a', encoding='utf-8') as f: f.write(f'tag={facts["tag_name"]}\nstate={state}\ntext<<{edge}\n{text}\n{edge}\n')
            return
        mark = next((a.get('digest') or '' for a in facts['assets'] if a['name'] == APK), '').removeprefix('sha256:')
        text = os.environ.get('VT_TEXT', '').strip() or 'Проверка не завершена: запуск оборвался.'
        body = put(facts['body'] or '', text, os.environ.get('VT_STATE') or 'failed', mark)
        if what == 'show': return print(body)
        with tempfile.TemporaryDirectory() as d:
            file = Path(d) / 'body.md'
            file.write_bytes(body.encode())
            # Метку называем прямо: без неё GitHub отцепит её от релиза, и ссылки на скачивание сломаются
            gh('-X', 'PATCH', f'repos/{REPO}/releases/{facts["id"]}', '-f', f'tag_name={facts["tag_name"]}', '-F', f'body=@{file}')
        print('Описание релиза обновлено')
    except Failed as e:
        check.note('error', 'VirusTotal', str(e))
        sys.exit(f'НЕ ВЫШЛО: {e}')


if __name__ == '__main__': main()
