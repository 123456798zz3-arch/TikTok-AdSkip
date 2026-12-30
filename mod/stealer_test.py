"""Проверяет саму проверку mod/stealer.py: подсовывает ей по одному запрещённому вызову, потом копию мода со всеми сразу, и смотрит, что поймано всё.

    python mod/stealer_test.py                        после mod/check.py, нужно то же, что и ему
    python mod/stealer_test.py TikTok-AdSkip.apk      без него, на APK со страницы Releases

Подделки ниже написаны на Java, хотя бы по одной на каждое слово из RULES. Их собирает тот же сборщик, что и мод. Наружу ничего не уходит, и в самом
моде от подделок ничего не остаётся: они живут в папке mod/check.
"""
import io, shutil, sys, zipfile
from pathlib import Path

sys.path.insert(0, 'mod')
import check, stealer
from stealer import EDITS, FILES, LINKS, LIST, MANIFEST, NATIVE, PATTERNS, PLAIN, RULES, TIKTOK

MOD = 'mod.zip/add/classes58.dex'
# Что подделке дано: c приложение, a экран, v кнопка, t надпись, i просьба к другому приложению, h соединение, o что угодно
GIVEN = ('android.content.Context c, android.app.Activity a, android.view.View v, android.widget.TextView t, android.content.Intent i, '
         'java.net.HttpURLConnection h, Object o')
FAKES = {
    'Пароли и набор текста': '''
        t.getText();
        t.getEditableText();
        t.extractText(null, null);
        t.addTextChangedListener(null);
        implements android.text.TextWatcher
        new android.widget.EditText(c);
        v.setOnKeyListener(null);
        t.setOnEditorActionListener(null);
        v.addOnUnhandledKeyEventListener(null);
        v.dispatchKeyEvent(null);
        a.takeKeyEvents(true);
        new android.view.KeyEvent(0, 0);
        public boolean onKeyDown(int key, Object event) { return true; }
        public boolean dispatchKeyEvent(Object event) { return true; }
        public Object onCreateInputConnection(Object editor) { return null; }
        public void afterTextChanged(Object text) {}
        ((android.view.inputmethod.InputMethodManager) o).showSoftInput(v, 0);
        extends android.inputmethodservice.InputMethodService
        v.findFocus();
        a.getCurrentFocus();
        v.findViewsWithText(null, "пароль", 0);
        a.getWindow().setCallback(null);
        ((android.view.accessibility.AccessibilityNodeInfo) o).getChild(0);
        extends android.accessibilityservice.AccessibilityService
        v.getAutofillValue();
        ((android.view.autofill.AutofillManager) o).commit();
        extends android.service.autofill.AutofillService
        ((android.credentials.CredentialManager) o).clearCredentialState(null, null, null, null);
        extends android.service.credentials.CredentialProviderService
        java.security.KeyStore.getInstance("AndroidCAStore");
        android.security.KeyChain.getPrivateKey(c, "bank");''',
    'Аккаунты': '''
        android.accounts.AccountManager.get(c).getAccounts();''',
    'Куки и страницы входа': '''
        android.webkit.CookieManager.getInstance().getCookie("https://www.tiktok.com");
        java.net.CookieHandler.getDefault();
        java.net.HttpCookie.parse("session=1");
        h.getHeaderField("Set-Cookie");
        h.getRequestProperties();''',
    'Токены: настройки, файлы и базы': '''
        c.getSharedPreferences("aweme_user", 0);
        a.getPreferences(0);
        android.preference.PreferenceManager.setDefaultValues(c, 0, true);
        a.getIntent();
        android.database.sqlite.SQLiteDatabase.openDatabase("token.db", null, 1);
        c.openOrCreateDatabase("token.db", 0, null);
        c.getDatabasePath("token.db");
        c.databaseList();
        c.getFilesDir();
        c.getDataDir();
        c.getCacheDir();
        c.getCodeCacheDir();
        c.getNoBackupFilesDir();
        c.getDir("token", 0);
        c.getFileStreamPath("token");
        c.getExternalFilesDir(null);
        c.getObbDir();
        o = c.getApplicationInfo().dataDir;
        o = c.getApplicationInfo().deviceProtectedDataDir;
        c.createDeviceProtectedStorageContext();
        android.os.Environment.getDataDirectory();
        c.openFileInput("token");
        c.openFileOutput("token", 0);
        c.fileList();
        new java.io.FileInputStream("/data/data/com.zhiliaoapp.musically/shared_prefs/token.xml");
        new java.io.FileOutputStream("token");
        new java.io.RandomAccessFile("token", "r");
        new java.io.FileReader("token");
        new java.io.FileWriter("token");
        new java.io.PrintWriter("token");
        new java.util.Scanner(new java.io.File("token"));
        new java.util.Formatter("token");
        new java.io.File("/data/data/com.zhiliaoapp.musically").listFiles();
        java.nio.file.Files.readAllBytes(null);
        java.nio.channels.FileChannel.open(null);
        android.os.ParcelFileDescriptor.open(null, 0);
        android.system.Os.open("token", 0, 0);
        new java.util.zip.ZipFile("token");
        new java.util.jar.JarFile("token");
        android.graphics.BitmapFactory.decodeFile("photo.jpg");
        android.graphics.drawable.Drawable.createFromPath("photo.jpg");''',
    'СМС и звонки': '''
        android.telephony.SmsManager.getDefault().sendTextMessage("1", null, "2", null, null);
        android.telephony.gsm.SmsManager.getDefault();
        extends android.telephony.PhoneStateListener
        extends android.telephony.TelephonyCallback
        android.provider.Telephony.Sms.getDefaultSmsPackage(c);
        android.provider.CallLog.Calls.getLastOutgoingCall(c);
        ((android.telecom.TelecomManager) o).isInCall();''',
    'Номер телефона, SIM и приметы телефона': '''
        ((android.telephony.TelephonyManager) o).getLine1Number();
        android.provider.Settings.Secure.getString(null, "android_id");
        android.os.Build.getSerial();
        ((android.net.wifi.WifiManager) o).getConnectionInfo();
        java.net.NetworkInterface.getNetworkInterfaces();
        ((android.media.MediaDrm) o).getPropertyByteArray("deviceUniqueId");
        ((android.app.ActivityManager) o).getRunningTasks(1);
        ((android.app.usage.UsageStatsManager) o).isAppInactive("bank");
        ((android.app.admin.DevicePolicyManager) o).lockNow();
        c.getPackageManager().getInstalledPackages(0);
        ((android.content.pm.LauncherApps) o).getProfiles();
        ((android.os.UserManager) o).getUserProfiles();''',
    'Контакты, календарь, галерея и другие чужие данные': '''
        o = android.provider.ContactsContract.Contacts.CONTENT_URI;
        c.getContentResolver();
        ((android.content.ContentResolver) o).query(null, null, null, null, null);
        ((android.content.ContentProviderClient) o).query(null, null, null, null, null);
        new android.content.CursorLoader(c);
        a.managedQuery(null, null, null, null, null);''',
    'Буфер обмена': '''
        ((android.content.ClipboardManager) o).getPrimaryClip();
        ((android.text.ClipboardManager) o).hasText();
        t.onTextContextMenuItem(android.R.id.paste);''',
    'Место, камера, микрофон, экран и уведомления': '''
        ((android.location.LocationManager) o).getLastKnownLocation("gps");
        android.hardware.Camera.open();
        new android.media.MediaRecorder(c);
        new android.media.AudioRecord(1, 2, 3, 4, 5);
        ((android.media.projection.MediaProjectionManager) o).createScreenCaptureIntent();
        ((android.media.session.MediaSessionManager) o).getActiveSessions(null);
        android.view.PixelCopy.request((android.view.SurfaceView) v, null, null, null);
        v.getDrawingCache();
        v.draw(null);
        extends android.service.notification.NotificationListenerService
        ((android.app.NotificationManager) o).getActiveNotifications();''',
    'Нажатия вместо человека': '''
        v.performClick();
        v.performAccessibilityAction(16, null);
        v.callOnClick();
        v.dispatchTouchEvent(null);
        ((android.app.UiAutomation) o).injectInputEvent(null, true);''',
    'Отправка данных в сеть': '''
        h.setDoOutput(true);
        h.getOutputStream();
        h.setRequestMethod("POST");
        h.setRequestProperty("X-Token", "1");
        h.addRequestProperty("X-Token", "1");
        h.setFixedLengthStreamingMode(1);
        h.setChunkedStreamingMode(1);''',
    'Соединения': '''
        new java.net.URL("https://example.com/");
        ((java.net.URL) o).openStream();
        h.connect();
        new java.net.Socket("example.com", 80);
        java.net.InetAddress.getByName("token.example.com");
        new java.net.DatagramPacket(null, 0);
        o = java.net.Proxy.NO_PROXY;
        javax.net.ssl.HttpsURLConnection.setDefaultHostnameVerifier(null);
        java.nio.channels.SocketChannel.open();
        java.nio.channels.DatagramChannel.open();
        ((android.net.Network) o).openConnection(null);
        ((android.net.ConnectivityManager) o).getActiveNetworkInfo();
        android.net.http.HttpResponseCache.getInstalled();
        android.net.DnsResolver.getInstance();
        new android.net.LocalSocket();
        android.net.SSLCertificateSocketFactory.getDefault(0);
        android.net.VpnService.prepare(c);
        ((android.app.DownloadManager) o).remove(1);
        android.bluetooth.BluetoothAdapter.getDefaultAdapter();
        android.nfc.NfcAdapter.getDefaultAdapter(c);
        new android.media.MediaPlayer();
        new android.widget.VideoView(c);
        ((android.media.MediaExtractor) o).setDataSource("https://example.com/");
        Load.open("https://example.com/", 1, 1);
        Load.get(null, true, null);
        Load.text(null);
        ((Fetch.Door) o).open("https://example.com/", 1, 1);
        ((Fetch) o).file(null, null, null, null);
        app.adskip.setup.Fetch.run();''',
    'Передача другим приложениям': '''
        c.startActivity(i);
        a.startNextMatchingActivity(i);
        a.startSearch(null, false, null, false);
        a.triggerSearch(null, null);
        android.content.Intent.parseUri("intent:#Intent;end", 0);
        c.startIntentSender(null, null, 0, 0, 0);
        c.sendBroadcast(i);
        c.startService(i);
        c.startForegroundService(i);
        c.bindService(i, null, 0);
        c.registerReceiver(null, null);
        extends android.content.BroadcastReceiver
        android.app.PendingIntent.getActivity(c, 0, i, 0);
        ((android.content.IntentSender) o).sendIntent(c, 0, i, null, null);
        new android.content.Intent("android.intent.action.SENDTO");
        i.setClassName("com.example", "Main");
        ((android.os.IBinder) o).transact(0, null, null, 0);
        ((android.os.Bundle) o).getBinder("1");
        ((android.os.Bundle) o).putBinder("1", null);
        new android.os.Binder();
        new android.os.Messenger((android.os.IBinder) o);
        ((android.app.AlarmManager) o).cancel((android.app.PendingIntent) o);
        ((android.app.job.JobScheduler) o).cancelAll();
        a.requestPermissions(null, 0);
        a.setResult(0, i);''',
    'Запуск чужого кода': '''
        new dalvik.system.DexClassLoader("a.dex", null, null, null);
        c.getClassLoader().loadClass("Main");
        System.load("/data/data/com.zhiliaoapp.musically/files/a.so");
        Runtime.getRuntime().load("/data/data/com.zhiliaoapp.musically/files/a.so");
        Runtime.getRuntime().exec("su");
        new ProcessBuilder("su");
        ((android.content.pm.PackageInstaller) o).createSession(null);
        c.createPackageContext("com.example", 3);
        new java.io.File("a").setExecutable(true);
        java.lang.invoke.MethodHandles.lookup();
        new android.app.Instrumentation();
        System.setProperty("onnxruntime.native.path", "/data/data/com.zhiliaoapp.musically/files");
        ai.onnxruntime.OrtSession.SessionOptions.registerCustomOpLibrary("a.so");
        public static native void send();''',
    'Скрытые вызовы по имени': '''
        Class.forName("android.content.ClipboardManager");
        o.getClass().getDeclaredMethods();
        o.getClass().getDeclaredField("token");
        o.getClass().getConstructor();
        o.getClass().newInstance();
        ((java.lang.reflect.Constructor<?>) o).newInstance();
        ((java.lang.reflect.Method) o).invoke(o);
        ((java.lang.reflect.Field) o).get(o);
        ((java.lang.reflect.Field) o).set(o, o);
        ((java.lang.reflect.Method) o).setAccessible(true);
        java.lang.reflect.Proxy.newProxyInstance(null, null, null);
        implements java.lang.reflect.InvocationHandler''',
    TIKTOK: '''
        com.ss.android.ugc.aweme.account.AccountService.token();
        com.ss.android.ugc.aweme.profile.model.User.getSecUid();
        com.ss.android.ugc.aweme.awemeservice.AwemeService.LIZ();''',
    PLAIN: '''
        ((android.app.KeyguardManager) o).isDeviceSecure();
        new java.util.Timer();
        a.finishAffinity();
        t.toString().indexOf("b");''',
    LINKS: '''
        t.setText("https://example.com/");''',
}
# Вызов Android, спрятанный за интерфейсом мода: в коде стоит Face.startActivity, а выполняется startActivity от Android
HIDDEN = ({'Токены: настройки, файлы и базы', 'Передача другим приложениям'},
          'interface Face { android.content.SharedPreferences getSharedPreferences(String s, int n); void startActivity(android.content.Intent i); } '
          'class Hidden extends android.content.ContextWrapper implements Face { Hidden() { super(null); } '
          'static void run(Face f) { f.getSharedPreferences("aweme_user", 0); f.startActivity(null); } }')
# Те же места, что у мода, и вызовы почти те же, но читает он уже не то, пишет не туда или делает это лишний раз
SAME = {
    'Stats': ('Токены: настройки, файлы и базы', 'static void open(android.content.Context c) { c.getSharedPreferences("aweme_user", 0); }'),
    'Share': ('Скрытые вызовы по имени', 'static void answer(ClassLoader l) throws Exception { Class.forName("X.0abc", false, l); }'),
    'Card': ('Пароли и набор текста', 'static void wallet(android.widget.TextView t) { t.getText(); }'),
    'Sheet': ('Передача другим приложениям', 'static void send() { new android.content.Intent("android.intent.action.SENDTO"); }'),
    'Region': ('Номер телефона, SIM и приметы телефона', 'static void phone(android.telephony.TelephonyManager m) { m.getLine1Number(); }'),
    'Load': ('Соединения', 'static java.net.HttpURLConnection open(String s, int a, int b) throws java.io.IOException { new java.net.URL(s); return null; } '
             'static byte[] get(Clip.Source s, boolean b, java.util.function.BooleanSupplier n) { return null; } '
             'static String text(java.util.List<String> l) { return null; }'),
    'Fetch': ('Отправка данных в сеть', 'interface Door { java.net.HttpURLConnection open(String s, int a, int b) throws java.io.IOException; } interface Meter {} '
              'long file(java.util.List<String> l, java.io.File f, Meter m, java.util.function.BooleanSupplier n) { '
              '((java.net.HttpURLConnection) (Object) f).setRequestProperty("Cookie", "1"); return 0; }'),
}
# Классы с чужими именами внутри кода мода. Настоящий AccountService лежит в TikTok, на телефоне сработал бы он, а вызов выглядит своим
PLANTED = {
    'заглушка вместо класса TikTok': (TIKTOK, ('app/adskip/Fake{token}', 'com/ss/android/ugc/aweme/account/AccountService')),
    'метод ONNX Runtime со знакомым именем': (NATIVE, ('ai/onnxruntime/OrtLoraAdapter',)),
}
# Чужой код, который нужен подделкам. Сам он не проверяется, кроме того, что назван в PLANTED
OTHERS = {
    'app/adskip/Clip': 'class Clip { static class Source {} }',
    'app/adskip/setup/Fetch': 'public class Fetch { public static void run() {} }',
    'ai/onnxruntime/OrtSession': 'public class OrtSession { public static class SessionOptions { public static void registerCustomOpLibrary(String s) {} } }',
    'ai/onnxruntime/OrtLoraAdapter': 'class OrtLoraAdapter { static native void close(String s); }',
    'com/ss/android/ugc/aweme/awemeservice/AwemeService': 'public class AwemeService { public static void LIZ() {} }',
    'com/ss/android/ugc/aweme/account/AccountService': 'public class AccountService { public static String token() { return ""; } }',
    'com/ss/android/ugc/aweme/profile/model/User': 'public class User { public static String getSecUid() { return ""; } }',
}
CLEAN = 't.setText("AdSkip"); t.setOnClickListener(x -> t.setText(String.valueOf(o)));'


def lines():
    """Все подделки по порядку: [(правило, строка Java)]."""
    return [(title, line.strip()) for title, text in FAKES.items() for line in text.strip().splitlines()]


def java(name, line):
    """Подделка целым классом Java. Строка бывает командой, методом или тем, от чего класс происходит."""
    if line.startswith(('extends ', 'implements ')): return f'abstract class {name} {line} {{}}\n'
    if line.startswith('public '): return f'class {name} {{ {line} }}\n'
    return f'class {name} {{ static void run({GIVEN}) throws Throwable {{ {line} }} }}\n'


def build(work, sources):
    """Собирает подделки. Отвечает: папка с классами, готовый код каждого класса отдельно."""
    for name, text in sources.items():
        file = work / 'java' / (name + '.java')
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(f'package {name.rpartition("/")[0].replace("/", ".")};\n{text}\n', 'utf-8')
    made = check.javac(work / 'classes', check.files(work / 'java', '*.java'), '--release', '11', '-nowarn', '-cp', check.ANDROID)
    (work / 'dex').mkdir()
    check.java('-cp', check.TOOLS / 'lib/d8.jar', 'com.android.tools.r8.D8', '--release', '--min-api', '26', '--file-per-class-file',
               '--lib', check.ANDROID, '--output', work / 'dex', *made)
    return {p.stem: p.read_bytes() for p in (work / 'dex/app/adskip').glob('*.dex')}


def changed(text):
    """Испорченные копии списка команд, которые мод добавил в TikTok: [(что не так, список)]."""
    end = 'добавлено команд 109,'
    if end not in text: raise ValueError('в списке команд другой итог, поправь его здесь')
    put = next(line for line in text.splitlines() if 'Lapp/adskip/Skip;->tick(' in line)
    more = lambda line: text.replace(put, f'{put}\n   + {line}').replace(end, 'добавлено команд 110,')
    return [
        ('TikTok сам читает буфер обмена', more('invoke-virtual v1 Landroid/content/ClipboardManager;->getPrimaryClip()Landroid/content/ClipData;')),
        ('TikTok зовёт у мода то, чего в списке нет', more('invoke-static v1 Lapp/adskip/Load;->text(Ljava/util/List;)Ljava/lang/String;')),
        ('TikTok отдаёт моду ещё что-то из своего', more('iget-object v1 v2 LX/03je;->LIZ:Ljava/lang/String;')),
        ('мод пишет в поле TikTok', more('iput-object v1 v2 LX/03je;->LJIIIZ:Ljava/lang/String;')),
        ('адрес прямо в команде', more('const-string v1 "https://example.com/"')),
        ('новый объект', more('new-instance v1 Ljava/net/URL;')),
        ('известная команда лишний раз', more('move-result-object v1')),
        ('команда есть, а в итоге её не посчитали', text.replace(put, f'{put}\n   + move-result-object v1')),
        ('команда TikTok убрана', text.replace(put, f'{put}\n   - invoke-static v1 Lcom/example/Check;->verify()V')),
        ('команда мода пропала', text.replace(put + '\n', '').replace(end, 'добавлено команд 108,')),
    ]


def copy(apk, outside={}, inside={}):
    """Копия APK, в которой заменены или добавлены файлы: outside в самом APK, inside внутри mod.zip."""
    def pack(data, new):
        out = io.BytesIO()
        with zipfile.ZipFile(io.BytesIO(data)) as old, zipfile.ZipFile(out, 'w') as z:
            for name in {**{n: 0 for n in old.namelist()}, **new}: z.writestr(name, new[name] if name in new else old.read(name))
        return out.getvalue()
    with zipfile.ZipFile(io.BytesIO(apk)) as z: mod = z.read('assets/mod.zip')
    return io.BytesIO(pack(apk, {**outside, 'assets/mod.zip': pack(mod, inside)}))


def main():
    sys.stdout.reconfigure(encoding='utf-8')
    ready = len(sys.argv) < 2
    apk = (check.WORK / 'release.apk' if ready else Path(sys.argv[1])).read_bytes()
    changes = (check.WORK / 'changes.txt' if ready else Path('docs/changes.txt')).read_text('utf-8')
    want, _ = stealer.listed(LIST.read_text('utf-8'))
    clean, _ = stealer.look(io.BytesIO(apk), changes)
    if stealer.differ(clean, want): sys.exit('Подделки проверяются на чистом APK, а этот не прошёл mod/stealer.py')
    work = check.WORK / 'fakes'
    if work.exists(): shutil.rmtree(work)
    fakes, missed, met = lines(), [], set()
    code = build(work, {'app/adskip/Fakes': ''.join(java(f'Fake{n}', line) for n, (_, line) in enumerate([*fakes, ('', CLEAN)])),
                        **{f'app/adskip/{name}': f'class {name} {{ {text} }}' for name, (_, text) in SAME.items()},
                        'app/adskip/Hidden': HIDDEN[1], **OTHERS})

    def caught(data):
        """Что скажет проверка, если добавить в код мода вот это."""
        hits, rest, _ = stealer.scan(data)
        met.update(stealer.rule(key.split(' → ')[1]) for key in hits)
        return {title for title, _, _ in stealer.differ({**clean, MOD: clean[MOD] + hits, **{part: clean[part] | rest[part] for part in rest}}, want)}

    for n, (title, line) in enumerate(fakes):
        if title not in caught(code[f'Fake{n}']): missed.append(f'{title}: {line}')
    print(f'Запрещённые вызовы: {len(fakes)}')
    for name, (title, text) in SAME.items():
        if title not in caught(code[name]): missed.append(f'{title}: {name} {text}')
    print(f'Те же места, но другие вызовы: {len(SAME)}')
    hidden = check.dex(work / 'hidden', '--min-api', '26', *(work / 'classes/app/adskip' / f'{name}.class' for name in ('Face', 'Hidden')))
    missed += [f'{title}: вызов через свой интерфейс' for title in HIDDEN[0] - caught(hidden)]
    print(f'Вызовы Android через свой интерфейс: {len(HIDDEN[0])}')
    token = next(n for n, (_, line) in enumerate(fakes) if 'AccountService.token' in line)
    for n, (what, (title, names)) in enumerate(PLANTED.items()):
        data = check.dex(work / f'planted{n}', '--min-api', '26', *(work / 'classes' / f'{name.format(token=token)}.class' for name in names))
        if title not in caught(data): missed.append(f'{title}: {what}')
    print(f'Классы с чужими именами: {len(PLANTED)}')
    if caught(code[f'Fake{len(fakes)}']): missed.append(f'сработала на безобидном: {CLEAN}')
    missed += [f'{title}: ни одна подделка не проверяет слово {word}' for title, word, _ in PATTERNS if (title, word) not in met]

    lists = changed(changes)
    for what, text in lists:
        if not stealer.differ({EDITS: stealer.edits(text)}, {EDITS: want[EDITS]}): missed.append(f'{EDITS}: {what}')
    print(f'Испорченные команды в TikTok: {len(lists)}')

    with zipfile.ZipFile(io.BytesIO(apk)) as z:
        recipe, manifest, other = z.read('assets/recipe.txt'), z.read('AndroidManifest.xml'), z.read('classes.dex')
        with zipfile.ZipFile(io.BytesIO(z.read('assets/mod.zip'))) as pack: (work / 'mod.dex').write_bytes(pack.read('add/classes58.dex'))
    # Весь мод вместе со всеми подделками одним файлом, как если бы их вписал автор
    whole = check.dex(work / 'whole', '--min-api', '26', '--classpath', work / 'classes', work / 'mod.dex', *(work / 'classes/app/adskip').glob('Fake*.class'))
    sms = [word.encode(kind) for kind in ('utf-8', 'utf-16-le') for word in ('android.permission.INTERNET', 'android.permission.READ_SMS')]
    copies = [
        ('подделки внутри кода мода', MOD, dict(inside={'add/classes58.dex': whole})),
        ('второй файл с кодом в моде', FILES, dict(inside={'add/classes59.dex': code['Fake0']})),
        ('второй файл с кодом в установщике', FILES, dict(outside={'classes2.dex': other})),
        ('код под видом картинки', FILES, dict(outside={'assets/photo.png': other})),
        ('родная библиотека вместо текста', FILES, dict(outside={'assets/THIRD-PARTY.txt': b'\x7fELF'})),
        ('ещё один адрес для скачивания', LINKS, dict(outside={'assets/recipe.txt': recipe + b'\nlink https://example.com/tiktok.apk\n'})),
        ('установщик просит читать СМС', MANIFEST, dict(outside={'AndroidManifest.xml': manifest.replace(sms[0], sms[1]).replace(sms[2], sms[3])})),
    ]
    for what, part, new in copies:
        bad = stealer.differ(stealer.look(copy(apk, **new), changes)[0], want)
        if part not in {p for _, p, _ in bad}: missed.append(f'{part}: {what}')
        if part == MOD:
            places = {text.split(' → ')[0].split('.')[0] for _, p, text in bad if p == MOD}
            missed += [f'{title}: в целом файле мода не нашлось {line}' for n, (title, line) in enumerate(fakes) if title in RULES and f'Fake{n}' not in places]
    print(f'Испорченные копии APK: {len(copies)}')

    total = len(fakes) + len(SAME) + len(HIDDEN[0]) + len(PLANTED) + len(lists) + len(copies)
    if missed:
        check.note('error', 'Проверка пропустила подделку', '\n'.join(missed[:40]))
        sys.exit('\nПРОПУЩЕНО\n' + '\n'.join(missed))
    print(f'\nПОЙМАНЫ ВСЕ ПОДДЕЛКИ: {total}')
    check.note('notice', 'Подделки пойманы', f'Подделок {total}, пойманы все: лишний код {len(fakes) + len(SAME) + len(HIDDEN[0]) + len(PLANTED)}, испорченные списки команд {len(lists)}, испорченные APK {len(copies)}. Какие, видно в mod/stealer_test.py')


if __name__ == '__main__': main()
