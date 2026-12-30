"""Проверяет mod/virustotal.py без VirusTotal и без ключа: вместо сайта отвечает маленький сервер на этом же компьютере.

    python mod/virustotal_test.py

Так видно, что сценарий делает, когда сервер занят, ключ не подходит, антивирус сработал или ответа нет совсем. Наружу ничего не уходит.
"""
import contextlib, http.server, io, json, os, sys, threading, time, zipfile

sys.path.insert(0, 'mod')
import check, virustotal as vt

KEY = 'test-key-not-real'
DATE = 1_798_650_000
GOOD = {'malicious': 0, 'suspicious': 0, 'undetected': 62, 'harmless': 0, 'timeout': 1, 'confirmed-timeout': 0, 'failure': 1, 'type-unsupported': 9}


def pack(files):
    out = io.BytesIO()
    with zipfile.ZipFile(out, 'w') as z:
        for name, data in files.items(): z.writestr(name, data)
    return out.getvalue()


DEX = b'dex\n' * 100
FILES = {vt.APK: pack({'assets/mod.zip': pack({'add/classes58.dex': DEX})}), vt.DEX: DEX}
RELEASE = {'id': 1, 'tag_name': 'v0', 'body': 'Описание', 'assets': [{'name': vt.APK, 'digest': 'sha256:' + check.sha(FILES[vt.APK])}]}


class Site(http.server.BaseHTTPRequestHandler):
    """Поддельный VirusTotal. how говорит, что с ним не так."""
    how, log, sent, doors, asked = {}, [], {}, set(), {}

    def log_message(self, *_): pass

    def say(self, code, body, **headers):
        data = body if isinstance(body, bytes) else json.dumps(body).encode()
        self.send_response(code)
        for k, v in headers.items(): self.send_header(k.replace('_', '-'), v)
        self.send_header('Content-Length', str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def handle_any(self):
        me, how = Site, Site.how
        body = self.rfile.read(int(self.headers.get('Content-Length') or 0))
        me.log.append((self.command, self.path))
        if self.path == '/stolen': me.how['stolen'] = True; return self.say(200, {})
        if self.headers.get('x-apikey') != KEY or how.get('key'): return self.say(401, {'error': {'code': 'WrongCredentialsError'}})
        if how.get('busy', 0) > 0:
            how['busy'] -= 1
            return self.say(*how['answer'][:2], **how['answer'][2])
        if self.path == '/files/upload_url':
            if how.get('foreign'): return self.say(200, {'data': 'http://example.com/upload'})
            url = f'/door/{len(me.doors)}'
            me.doors.add(url)
            return self.say(200, {'data': vt.API + url})
        if self.path.startswith('/door/'):
            if self.path not in me.doors: return self.say(400, {'error': {'code': 'BadRequestError'}})
            me.doors.discard(self.path); me.doors.add(self.path + ' занят')
            if how.get('redirect'): return self.say(302, b'', Location=vt.API + '/stolen')
            if how.pop('broken', 0): return self.say(503, b'<html>busy</html>')
            head, _, rest = body.partition(b'\r\n\r\n')
            name = head.split(b'filename="')[1].split(b'"')[0].decode()
            data = rest[:rest.rindex(b'\r\n--')]
            me.sent[name] = data
            if how.get('known'): return self.say(409, {'error': {'code': 'AlreadySubmittedError'}})
            return self.say(200, {'data': {'type': 'analysis', 'id': f'{name}=='}})
        if self.path.endswith('/analyse'):
            name = next(n for n, d in me.sent.items() if check.sha(d) in self.path)
            return self.say(200, {'data': {'type': 'analysis', 'id': f'{name}=='}})
        name = self.path.split('/')[-1].replace('%3D', '')
        n = me.asked[name] = me.asked.get(name, 0) + 1
        if how.get('never') or n < 3: return self.say(200, {'data': {'attributes': {'status': 'queued' if n < 2 else 'in-progress', 'stats': {}}}})
        digest = 'f' * 64 if how.get('other') else check.sha(me.sent[name])
        stats = {**GOOD, **how.get('stats', {})} if name == how.get('file', vt.DEX) else GOOD
        self.say(200, {'data': {'attributes': {'status': 'completed', 'date': DATE, 'stats': stats}}, 'meta': {'file_info': {'sha256': digest}}})

    do_GET = do_POST = handle_any


# Название: (что не так, ключ, чем должно кончиться, что должно быть в тексте)
CASES = {
    'всё чисто': ({}, KEY, 'clean', 'ничего не нашли | 62, ещё 2 не успели'),
    'сервер просит подождать': ({'busy': 2, 'answer': (429, {'error': {'code': 'QuotaExceededError'}}, {'Retry_After': '7'})}, KEY, 'clean', 'ничего не нашли'),
    'сервер упал и поднялся': ({'busy': 3, 'answer': (502, b'<html>', {})}, KEY, 'clean', 'ничего не нашли'),
    'загрузка сорвалась, нужен новый адрес': ({'broken': 1}, KEY, 'clean', 'ничего не нашли'),
    'такой файл там уже проверяют': ({'known': 1}, KEY, 'clean', 'ничего не нашли'),
    'антивирус сработал': ({'stats': {'malicious': 2, 'suspicious': 1, 'undetected': 59}}, KEY, 'found', 'вредный 2 раза, подозрительный 1 раз** | 62'),
    'сработал на установщик': ({'file': vt.APK, 'stats': {'malicious': 1}}, KEY, 'found', 'вредный 1 раз'),
    'почти никто не ответил': ({'stats': {'undetected': 3, 'timeout': 60}}, KEY, 'failed', 'антивирусов ответило всего 3'),
    'антивирусы молчат': ({'never': 1}, KEY, 'failed', 'антивирусы не ответили'),
    'ответ про другой файл': ({'other': 1}, KEY, 'failed', 'про другой файл'),
    'ключ не подходит': ({'key': 1}, KEY, 'failed', 'не принял ключ'),
    'ключа нет': ({}, '', 'failed', 'нет ключа VT_API_KEY'),
    'запросы на сегодня кончились': ({'busy': 9, 'answer': (429, {}, {'Retry_After': '40000'})}, KEY, 'failed', 'на сегодня запросы'),
    'сервер лежит': ({'busy': 99, 'answer': (503, b'', {})}, KEY, 'failed', 'не отвечает'),
    'чужой адрес для загрузки': ({'foreign': 1}, KEY, 'failed', 'чужой адрес'),
    'перенаправление на сторону': ({'redirect': 1}, KEY, 'failed', 'отказал, код 302'),
}


def main():
    sys.stdout.reconfigure(encoding='utf-8')
    server = http.server.ThreadingHTTPServer(('127.0.0.1', 0), Site)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    vt.API, vt.PAUSE, vt.download = f'http://127.0.0.1:{server.server_port}', 0, lambda tag: FILES[vt.APK]
    waits, bad = [], []

    def expect(what, fine, more=''):
        print('да ' if fine else 'НЕТ', what, '' if fine else more)
        if not fine: bad.append(what)

    vt.VirusTotal.sleep = lambda self, seconds: waits.append(seconds)
    for what, (how, key, state, text) in CASES.items():
        Site.how, Site.log, Site.sent, Site.doors, Site.asked = dict(how), [], {}, set(), {}
        vt.WAIT = .3 if how.get('never') else 60
        waits.clear()
        said = io.StringIO()
        with contextlib.redirect_stdout(said): got = vt.scan(RELEASE, key)
        fine = got[0] == state and text in got[1] and KEY not in said.getvalue() + got[1] and '/door/' not in said.getvalue() + got[1]
        fine = fine and not Site.how.get('stolen') and set(Site.sent) <= set(FILES) and all(Site.sent[n] == FILES[n] for n in Site.sent)
        if state != 'failed': fine = fine and len(Site.sent) == 2 and all(vt.PAGE.format(check.sha(d)) in got[1] for d in FILES.values())
        if 'Retry_After' in str(how) and state == 'clean': fine = fine and waits.count(7) == 2
        expect(what, fine, f'{got} {said.getvalue()[-300:]}')

    vt.PAUSE, Site.how, Site.asked = .2, {}, {}
    service, began = vt.VirusTotal(KEY), time.monotonic()
    for _ in range(4): service.ask('GET', vt.API + '/files/upload_url')
    expect('между запросами есть пауза', time.monotonic() - began >= .6)

    wrong = {**RELEASE, 'assets': [{'name': vt.APK, 'digest': 'sha256:' + '0' * 64}]}
    expect('файл не тот, что в релизе', 'не таким, каким лежит' in vt.scan(wrong, KEY)[1])

    first = vt.put('Что нового\r\n\r\n* раз', 'один')
    expect('результат дописан в конец', first.startswith('Что нового\r\n\r\n* раз\n\n' + vt.START) and 'один' in first)
    second = vt.put(first + 'хвост', 'два \\1')
    expect('повтор меняет только своё место', second == first.replace('один', 'два \\1') + 'хвост' and vt.put(second, 'два \\1') == second)
    good = f'| Установщик | ничего не нашли | 66 | [отчёт]({vt.PAGE.format("0" * 64)}) |'
    kept = vt.put(first, good)
    once = vt.put(kept, 'Проверка не завершена: нет связи.', 'failed', '0' * 64)
    expect('неудача не стирает прежний результат', good in once and 'нет связи' in once and once.count(vt.START) == 1)
    twice = vt.put(once.replace('\n', '\r\n'), 'Проверка не завершена: сервер занят.', 'failed', '0' * 64)
    expect('вторая неудача заменяет первую', good in twice and 'сервер занят' in twice and 'нет связи' not in twice)
    expect('удачная проверка заменяет всё', vt.put(once, good) == kept)
    for what, mark in {'неудача стирает результат другого APK': '1' * 64, 'неудача стирает результат, если APK неизвестен': ''}.items():
        expect(what, 'нет связи' in (got := vt.put(kept, 'Проверка не завершена: нет связи.', 'failed', mark)) and good not in got)
    expect('неудача без прежнего результата', 'нет связи' in vt.put(first, 'Проверка не завершена: нет связи.', 'failed') and 'один' not in vt.put(first, 'нет связи', 'failed'))
    for what, body in {'две пометки': first + first, 'нет конца': first.replace(vt.END, ''), 'пометки наоборот': vt.END + vt.START}.items():
        try: vt.put(body, 'три'); expect(what, False)
        except vt.Failed: expect(f'испорчено: {what}', True)

    sent, vt.release = {}, lambda tag: {**RELEASE, 'body': kept}
    vt.gh = lambda *words, **more: sent.update(words=words, body=open(words[-1].removeprefix('body=@'), encoding='utf-8', newline='').read())
    os.environ.update(VT_TEXT='сработал один', VT_STATE='found')
    sys.argv = ['virustotal.py', 'note', 'v0']
    vt.main()
    expect('запись в релиз называет его метку', sent['words'][:3] == ('-X', 'PATCH', f'repos/{vt.REPO}/releases/1') and 'tag_name=v0' in sent['words'])
    expect('срабатывание заменяет прежнее «ничего не нашли»', 'сработал один' in sent['body'] and good not in sent['body'])

    if bad: sys.exit('\nНЕ ПРОШЛО: ' + ', '.join(bad))
    print('\nВСЁ РАБОТАЕТ')


if __name__ == '__main__': main()
