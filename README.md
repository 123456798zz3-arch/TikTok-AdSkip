# TikTok AdSkip

Мод TikTok для Android. Сам перематывает рекламу, которую авторы вставляют прямо в ролики.

Любительский проект, к TikTok и ByteDance отношения не имеет.

Версия для iPhone лежит отдельно: [TikTok-AdSkip-iPhone](https://github.com/123456798zz3-arch/TikTok-AdSkip-iPhone).

## Что умеет

- находит рекламную вставку внутри ролика и перематывает её. Сверху появляется «Реклама пропущена» с кнопкой «Вернуть»;
- убирает из ленты рекламные ролики и прямые эфиры;
- сохраняет ролики и фото без водяного знака: «Поделиться» → «Без водяного знака»;
- считает, сколько рекламы пропущено и сколько времени сэкономлено. Карточка стоит в меню профиля под кошельком;
- показывает новые ролики с российской SIM-картой. С ней TikTok отдаёт только старые, поэтому мод называет ему другую страну. Поменять её можно в той же карточке;
- пускает в аккаунт через Google, хотя подпись у мода своя.

Ролики разбираются на самом телефоне, мод ничего никуда не отправляет. Если он ошибся, поставь ролик на паузу и нажми на подсказку сверху: соберётся файл с роликом и журналом, а кому его отправить, решаешь ты.

## Как поставить

Готового APK здесь нет, потому что внутри него код самого TikTok. Мод собирается на компьютере из TikTok 48.3.3, порядок описан ниже.

Обычный TikTok перед установкой придётся удалить: подпись у мода другая. Черновики на телефоне при этом пропадут. Обновления из Google Play на мод не встанут.

## Как он находит рекламу

Мод скачивает лёгкую копию ролика и просматривает её быстрее, чем идёт показ. Заранее знать рекламодателя ему не нужно, он смотрит на три вещи:

- **картинка.** Сюжет замер, поверх встала чужая плашка, потом сюжет пошёл с того же кадра;
- **надписи.** Текст на плашке читают две небольшие сети PP-OCRv5;
- **речь.** Она берётся из субтитров TikTok.

Каждая примета добавляет или отнимает баллы. Одних баллов мало: нужны ещё рекламные слова, рекламная речь или сюжет, который остановили и продолжили. Веса подобраны на 441 ролике из ленты и на своих записях, так что на новых роликах ошибок будет больше, чем в проверках.

## Как собрать

Скрипты рассчитаны на Windows и Git Bash. Нужны JDK 26 и Python 3.12. Остальное разложи по папкам:

| Что | Куда |
| --- | --- |
| Все части TikTok 48.3.3 для arm64: `base.apk`, `split_….apk` | `../оригинал-48.3.3` |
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
bash mod/setup/build.sh mod/signed AdSkip.apk    # или сложить всё в один установщик
```

Другая версия TikTok не подойдёт: имена классов в ней другие, и сборка остановится с ошибкой.

## Проверки

`bash mod/test.sh` проверяет перемотку, ленту, речь, счётчик, страну, сохранение и поиск на нарисованных роликах. Записей настоящих роликов в репозитории нет, они чужие, поэтому поиск на них пропускается.

## Что где лежит

- `mod/neo/app`: поиск рекламы, перемотка, сохранение, счётчик, страна. `mod/src`: чистка ленты.
- `mod/edits.txt`: места в TikTok, куда вписаны вызовы мода. `mod/stub`: имена и поля классов TikTok, к которым он обращается.
- `mod/java` и скрипты в `mod`: сборка и просмотр чужого кода. `mod/setup`: установщик одним файлом.
- `mod/neo/*.py`: подбор весов. Таблиц, на которых они подобраны, здесь нет.
- `mod/phone`: проверки на телефоне по кабелю.

## Что не проверено

Из самой России мод не запускали. С российской картой проверен из другой страны.

## Чужое внутри

Сети для чтения надписей: PP-OCRv5 от [PaddlePaddle](https://huggingface.co/PaddlePaddle), лицензия Apache 2.0. Подробности в [THIRD-PARTY.txt](THIRD-PARTY.txt).
