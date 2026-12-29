"""save.py [постов] [сек]: листает ленту и на каждом посте сохраняет его нашей кнопкой из «Поделиться». Печатает журнал мода.

Нажимает, только если на снимке экрана на своём месте именно наша кнопка: вслепую легко попасть в создание истории. Запуск: . ./env.sh; export ADB."""
import io
import os
import re
import subprocess
import sys
import time

from PIL import Image, ImageChops, ImageStat

env = dict(os.environ, MSYS_NO_PATHCONV='1')
adb = os.environ.get('ADB') or sys.exit('нет ADB: сначала . ./env.sh и export ADB')
posts, wait = int(sys.argv[1]) if len(sys.argv) > 1 else 1, float(sys.argv[2]) if len(sys.argv) > 2 else 2
SAMPLE = os.path.join(os.path.dirname(__file__), 'button.png')
SPOT = (24, 1940, 206, 2190)


def run(*a):
    return subprocess.run([adb, *a], capture_output=True, env=env).stdout


def front():
    if b'musically/' not in run('shell', 'dumpsys window 2>/dev/null | grep -m1 mCurrentFocus'):
        sys.exit('впереди не TikTok')


def ours():
    shot = Image.open(io.BytesIO(run('exec-out', 'screencap', '-p'))).convert('L').crop(SPOT)
    return ImageStat.Stat(ImageChops.difference(shot, Image.open(SAMPLE).convert('L'))).mean[0] < 3


def log():
    text = run('logcat', '-d', '-s', 'AdSkip:V', 'AndroidRuntime:E').decode('utf-8', 'replace')
    return [re.sub(r'^\S+ (\S+)\s+\d+\s+\d+ . \S+\s*: ', r'\1 ', s)[:210] for s in text.splitlines() if re.search('сохран|отмен|ошибка|FATAL|временный', s)]


for i in range(posts):
    front()
    if posts > 1:
        run('shell', 'input swipe 540 1700 540 500 200; sleep 1.2')
    run('logcat', '-c')
    run('shell', 'input tap 996 1786')
    for _ in range(8):
        time.sleep(.35)
        if ours():
            break
    else:
        print(i + 1, 'нашей кнопки на месте нет')
        front()
        # Лист открылся не весь или на посте другая разметка: закрываем, что открылось.
        run('shell', 'input keyevent 4; sleep .5')
        continue
    run('shell', f'input tap 114 2010; sleep {wait}')
    print(i + 1, ' | '.join(log()), flush=True)
