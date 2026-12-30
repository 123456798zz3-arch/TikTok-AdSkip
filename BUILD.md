# Как собрать TikTok AdSkip

Для установки это не нужно: готовый APK и инструкция лежат на [главной странице](README.md). Этот файл для тех, кто хочет менять мод.

Скрипты рассчитаны на Windows и Git Bash. Нужны JDK 26 и Python 3.12. Остальное разложи по папкам:

| Что | Куда |
| --- | --- |
| Все части TikTok 48.3.3 для arm64: `base.apk`, `split_….apk` | `../оригинал-48.3.3` |
| [Он же одним файлом с APKPure](https://apkpure.com/tiktok-app/com.zhiliaoapp.musically/download/48.3.3), из него собирает мод установщик | `../оригинал-48.3.3-целиком/TikTok-48.3.3.apk` |
| [build-tools 36](https://dl.google.com/android/repository/build-tools_r36_windows.zip) | `tools/sdk/build-tools/36.0.0` |
| [platform 36](https://dl.google.com/android/repository/platform-36_r02.zip) | `tools/sdk/platforms/android-36` |
| [platform-tools](https://dl.google.com/android/repository/platform-tools-latest-windows.zip) | `tools/sdk/platform-tools` |
| `classes.jar` из [onnxruntime-android 1.27.0](https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.27.0/onnxruntime-android-1.27.0.aar) | `mod/lib/onnxruntime-android-1.27.0.jar` |
| Два файла `.so` из `jni/arm64-v8a` оттуда же | `mod/lib` |
| Из [Google Maven](https://dl.google.com/dl/android/maven2/index.html), группа `com.android.tools.smali`, версия 3.0.9: `smali`, `smali-baksmali`, `smali-dexlib2`, `smali-util` | `mod/tools` |
| Из [Maven Central](https://repo1.maven.org/maven2/): `guava` 33.4.0-jre, `failureaccess` 1.0.2, `jsr305` 3.0.2, `jcommander` 1.64, `antlr-runtime` 3.5.2, `stringtemplate` 3.2.1 | `mod/tools` |

Если Java, Python или что-то ещё лежит не там, где ждёт `env.sh`, создай рядом `env.local.sh` и впиши свои пути. Git его не берёт.

Части TikTok можно снять со своего телефона, если на нём стоит именно эта версия:

```bash
. ./env.sh; mkdir -p "$ORIG"; export MSYS_NO_PATHCONV=1
for part in $("$ADB" shell pm path com.zhiliaoapp.musically | tr -d '\r' | sed 's/^package://'); do "$ADB" pull "$part" "$ORIG"; done
```

Ключ подписи делается один раз. Береги его: без него обновить мод поверх старого не выйдет.

```bash
. ./env.sh; mkdir -p "$KEYS"
echo 'ADSKIP_KEY_PASSWORD=свой-пароль' > "$KEYS/.env"
"$J/keytool" -genkeypair -keystore adskip.jks -alias adskip -dname CN=AdSkip -keyalg RSA -keysize 4096 -validity 10000    # спросит тот же пароль
mv adskip.jks "$KEYS"
```

Дальше всё из корня репозитория, в том же окне:

```bash
bash mod/make.sh mod/signed                      # собрать и подписать
"$ADB" install-multiple mod/signed/*.apk         # поставить по кабелю
bash mod/setup/build.sh AdSkip.apk               # или сделать установщик, который соберёт мод на телефоне
```

`bash mod/setup/build.sh mod/signed AdSkip.apk` складывает готовые части в один APK. Внутри него код TikTok, поэтому выкладывать такой файл нельзя.

Другая версия TikTok не подойдёт: имена классов в ней другие, и сборка остановится с ошибкой.

## Проверки

`bash mod/test.sh` проверяет перемотку, ленту, речь, счётчик, страну, сохранение и поиск на нарисованных роликах, а ещё установщик: докачку с плохого сервера, сборку и подпись. Записей настоящих роликов в репозитории нет, они чужие, поэтому поиск на них пропускается.

`python mod/check.py` собирает установщик и мод заново и сравнивает с APK из Releases. При каждом выпуске то же самое делает GitHub. Если поменялся `mod/edits.txt`, обнови и `docs/changes.txt`: свежий список сверка кладёт в `mod/check`.

## Что где лежит

- `mod/neo/app`: поиск рекламы, перемотка, сохранение, счётчик, страна. `mod/src`: чистка ленты.
- `mod/edits.txt`: места в TikTok, куда вписаны вызовы мода. `mod/stub`: имена и поля классов TikTok, к которым он обращается.
- `mod/java` и скрипты в `mod`: сборка и просмотр чужого кода. `mod/setup`: установщик. `mod/setup/pc` готовит его начинку, `mod/setup/java` работает на телефоне.
- `mod/neo/*.py`: подбор весов. Таблиц, на которых они подобраны, здесь нет.
- `mod/phone`: проверки на телефоне по кабелю.
- `mod/check.py`: сверка выложенного APK с исходниками, на GitHub её запускает `.github/workflows/check.yml`.
- `mod/clamav.py`, `mod/stealer.py`, `mod/virustotal.py`: антивирус ClamAV, поиск вызовов, которые нужны стилеру, и отправка выпуска на VirusTotal. Запускают их `clamav.yml`, `stealer.yml` и `virustotal.yml` там же, а `release.yml` повторяет сверку, ClamAV и поиск вызовов в основной ветке, когда выходит новая версия.
