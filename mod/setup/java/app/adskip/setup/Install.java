package app.adskip.setup;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.res.AssetFileDescriptor;
import android.content.res.AssetManager;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.os.storage.StorageManager;
import android.system.ErrnoException;
import android.system.Os;
import android.util.Log;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Установка мода. Обычно установщик скачивает TikTok и собирает мод прямо на телефоне (assets/recipe.txt и mod.zip), а вариант для своих несёт
 * готовые части внутри (assets/parts). Состояние общее, поэтому переживает пересоздание экрана. Android может закрыть установщик на любом шаге,
 * поэтому то, без чего не продолжить, лежит в memory().
 * Все шаги идут по очереди в одном фоновом потоке line. Так они не мешают друг другу, а экран не замирает: пока Android проверяет
 * файл на 642 МБ, на вопросы об установке он не отвечает по нескольку секунд.
 */
final class Install {
    static final String TAG = "AdSkipSetup";
    private static final String PARTS = "parts/", TIKTOK = "com.zhiliaoapp.musically";
    /** Отпечаток настоящей подписи TikTok. */
    private static final String OFFICIAL = "9041803e91bcb814b4b4399fb5c85a91640b755e5e8ba76813814bf4cf2ab5ba";

    /** LOOK: только открылись и ещё не знаем, на чём остановились в прошлый раз. */
    enum State { LOOK, READY, LOADING, MAKING, REMOVE, CONFIRM, INSTALLING, DONE, FAILED }

    /** Что стоит сейчас: ничего, обычный TikTok, мод, который можно обновить поверх, или изменённый TikTok с чужой подписью. */
    enum There { NOTHING, OFFICIAL, OURS, OTHER }

    /** Что предложить после неудачи: начать снова, докачать, выбрать другой файл или взять свежий установщик. */
    enum Help { AGAIN, RESUME, FILE, FRESH }

    /** Сколько ждать ответа системы, когда установка уже закрыта или окно с вопросом исчезло. */
    static final long PATIENCE = 20_000;

    static volatile State state = State.LOOK;
    static volatile int percent;
    static volatile String problem = "";
    static volatile Help help = Help.AGAIN;
    /** Читаем файл, который человек скачал сам, а не качаем. */
    static volatile boolean own;
    /** Системный вопрос «Установить приложение?» и тот, что уже показан. Экран показывает новый, когда сам на виду. */
    static volatile Intent question, shown;
    private static final Handler line = line();
    /** Номер текущей установки, когда мы попросили её начать и с какого времени система о ней не знает. */
    private static int session = -1;
    private static long sent, gone;
    /** Когда мы в последний раз спросили систему. 0: ответ получен. */
    private static volatile long asked;
    private static volatile Fetch fetch;
    private static Recipe recipe;

    private Install() {}

    private static Handler line() {
        HandlerThread t = new HandlerThread("install");
        t.start();
        return new Handler(t.getLooper());
    }

    /** Рецепт сборки. null: собирать нечего, готовые части внутри. */
    static synchronized Recipe recipe(Context c) {
        if (recipe == null) try (InputStream in = c.getAssets().open("recipe.txt")) {
            recipe = Recipe.read(in);
        } catch (FileNotFoundException e) {
            return null;
        } catch (IOException e) {
            throw new IllegalStateException("установщик повреждён", e);
        }
        return recipe;
    }

    static String target(Context c) {
        Recipe r = recipe(c);
        return r == null ? TIKTOK : r.target;
    }

    private static SharedPreferences memory(Context c) {
        return c.getSharedPreferences("install", Context.MODE_PRIVATE);
    }

    /** Человек решил скачать TikTok сам. Пока он в браузере, Android часто закрывает установщик. */
    static boolean self(Context c) {
        return memory(c).getBoolean("self", false);
    }

    static void self(Context c, boolean on) {
        memory(c).edit().putBoolean("self", on).apply();
    }

    /** Имена и размеры готовых частей, а под именем libs размер библиотек, которые Android из них распакует. */
    private static Map<String, Long> parts(Context c) throws IOException {
        Map<String, Long> out = new LinkedHashMap<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getAssets().open("parts.txt"), StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) {
                String[] p = l.split(" ");
                if (p.length == 2) out.put(p[0], Long.parseLong(p[1]));
            }
        }
        if (out.isEmpty()) throw new IOException("список частей пуст");
        return out;
    }

    private static File file(Context c) {
        return new File(c.getNoBackupFilesDir(), "tiktok.apk");
    }

    /** Сколько уже скачано. Размер файла тут не годится: внутри него пустота на месте ненужного. */
    static long used(Context c) {
        File f = file(c);
        try {
            return f.exists() ? Os.stat(f.getPath()).st_blocks * 512 : 0;
        } catch (ErrnoException e) {
            Log.w(TAG, "размер файла", e);
            return 0;
        }
    }

    static void erase(Context c) {
        File f = file(c);
        if (f.exists() && !f.delete()) Log.w(TAG, "скачанный файл не удалился");
    }

    private static StorageManager storage(Context c) {
        return c.getSystemService(StorageManager.class);
    }

    /** Просит Android освободить место за счёт кэша других приложений. false: столько не набрать. */
    private static boolean room(Context c, long bytes) {
        try {
            if (bytes > 0) storage(c).allocateBytes(StorageManager.UUID_DEFAULT, bytes);
            return true;
        } catch (IOException e) {
            Log.w(TAG, "места нет: " + e.getMessage());
            return false;
        }
    }

    /** Сколько места вернёт TikTok, который предстоит удалить. */
    private static long old(Context c) {
        There there = there(c);
        if (there == There.NOTHING || there == There.OURS) return 0;
        try {
            ApplicationInfo a = c.getPackageManager().getApplicationInfo(target(c), 0);
            long sum = new File(a.sourceDir).length();
            if (a.splitSourceDirs != null) for (String s : a.splitSourceDirs) sum += new File(s).length();
            File[] libs = new File(a.nativeLibraryDir).listFiles();
            if (libs != null) for (File f : libs) sum += f.length();
            return sum;
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    /** Сколько ещё места займёт установка готового мода: Android распаковывает библиотеки, а потом требует запас на вторую такую же установку. */
    private static long rest(long size, long libs) {
        return size + 2 * libs;
    }

    /**
     * Сколько места не хватает. Сначала нужны скачанный TikTok и готовый мод, потом место для установки. К этому времени скачанное можно
     * стереть, а прежнего TikTok уже нет.
     */
    private static long lack(Context c, long load, long size, long libs) throws IOException {
        long used = used(c), before = Math.max(0, load - used) + size, after = size + rest(size, libs) - used - old(c);
        return Math.max(before, after) - storage(c).getAllocatableBytes(StorageManager.UUID_DEFAULT);
    }

    private static void full(Context c, long lack) {
        fail(c, String.format(new Locale("ru"), "Не хватает места. Освободи ещё %.1f ГБ и попробуй снова.", Math.ceil(lack / 1e8) / 10), Help.AGAIN);
    }

    private static Signature[] signers(Context c, String name) {
        try {
            PackageInfo p = c.getPackageManager().getPackageInfo(name, PackageManager.GET_SIGNING_CERTIFICATES);
            return p.signingInfo == null ? new Signature[0] : p.signingInfo.getApkContentsSigners();
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    private static String print(byte[] card) {
        try {
            return Recipe.hex(MessageDigest.getInstance("SHA-256").digest(card));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    static There there(Context c) {
        Signature[] now = signers(c, target(c));
        if (now == null) return There.NOTHING;
        if (now.length != 1) return There.OTHER;
        String card = print(now[0].toByteArray()), ours;
        // Мод, собранный здесь, подписан ключом этого телефона. Готовые части подписаны тем же ключом, что и сам установщик.
        if (recipe(c) != null) ours = memory(c).getString("card", null);
        else ours = print(signers(c, c.getPackageName())[0].toByteArray());
        return card.equals(ours) ? There.OURS : card.equals(OFFICIAL) ? There.OFFICIAL : There.OTHER;
    }

    /**
     * TikTok вшит в прошивку. Удалить его целиком обычно нельзя, а поверх Android пустит только ту же подпись. Так и с тем, который убрали
     * с телефона через компьютер: в прошивке он остаётся, хотя среди приложений его нет.
     */
    static boolean builtin(Context c) {
        try {
            return (c.getPackageManager().getApplicationInfo(target(c), PackageManager.MATCH_UNINSTALLED_PACKAGES).flags & ApplicationInfo.FLAG_SYSTEM) != 0;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** Номер сборки мода, который уже стоит. 0: это не мод или сборка старая, без номера. */
    static int build(Context c) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.createPackageContext(target(c), 0).getAssets().open("adskip/build.txt"), StandardCharsets.UTF_8))) {
            return Integer.parseInt(r.readLine());
        } catch (PackageManager.NameNotFoundException | IOException | NumberFormatException e) {
            return 0;
        }
    }

    private static PackageInstaller installer(Context c) {
        return c.getPackageManager().getPackageInstaller();
    }

    static boolean busy() {
        return state == State.LOADING || state == State.MAKING;
    }

    /**
     * Человек уже согласился, и телефон ставит приложение. Свои 80 % хода мы отдаём сразу после копирования, остальное
     * система прибавляет только после согласия. В это время установку нельзя ни отменять, ни спрашивать о ней снова:
     * закрытый второй вопрос система считает отказом и обрывает работу на середине.
     */
    private static boolean running(PackageInstaller.SessionInfo s) {
        return s.getProgress() > .85f;
    }

    /** Экран на виду и спрашивает, не сдвинулось ли дело. */
    static void look(Context context) {
        if (asked != 0 || state != State.LOOK && state != State.REMOVE && state != State.CONFIRM && state != State.INSTALLING) return;
        Context c = context.getApplicationContext();
        asked = SystemClock.elapsedRealtime();
        line.post(() -> {
            step(c);
            asked = 0;
        });
    }

    /** Система долго не отвечает: она занята нашей установкой. */
    static boolean silent() {
        long since = asked;
        return since != 0 && SystemClock.elapsedRealtime() - since > 1000;
    }

    private static void step(Context c) {
        switch (state) {
            case LOOK:
                resume(c);
                break;
            case REMOVE:
                next(c);
                break;
            case CONFIRM:
            case INSTALLING:
                PackageInstaller.SessionInfo s = installer(c).getSessionInfo(session);
                if (s != null) {
                    gone = 0;
                    if (running(s)) state = State.INSTALLING;
                } else if (gone == 0) gone = SystemClock.elapsedRealtime();
                else if (SystemClock.elapsedRealtime() - gone > PATIENCE) {
                    if (placed(c)) done(c);
                    else fail(c, "Телефон закрыл установку. Попробуй снова.", Help.AGAIN);
                }
                break;
            default:
        }
    }

    /** Когда приложение поставили или обновили. 0: его нет. */
    private static long time(Context c, String name) {
        try {
            return c.getPackageManager().getPackageInfo(name, 0).lastUpdateTime;
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    /** Когда поставлен сам установщик. Готовое от прежней его версии уже не нужно. */
    private static long age(Context c) {
        return time(c, c.getPackageName());
    }

    /** Мод встал, а ответ об этом до нас не дошёл. */
    private static boolean placed(Context c) {
        Recipe r = recipe(c);
        return there(c) == There.OURS && time(c, target(c)) >= sent && (r == null || build(c) >= r.build);
    }

    /** Мод стоит. Скачанный TikTok больше не нужен, а места занимает много. */
    private static void done(Context c) {
        erase(c);
        turn(c, State.DONE);
    }

    /**
     * Android закрыл установщик, пока человек был в другом месте, например сохранял черновики. Продолжаем с того же шага,
     * а недоделанное убираем: оно занимает место.
     */
    private static void resume(Context c) {
        int ready = memory(c).getLong("age", 0) == age(c) ? memory(c).getInt("ready", -1) : -1;
        boolean going = false;
        for (PackageInstaller.SessionInfo s : installer(c).getMySessions()) {
            int id = s.getSessionId();
            if (id != ready && !running(s)) drop(c, id);
            else if (!going) {
                session = id;
                going = running(s);
            }
        }
        if (session >= 0) {
            if (going) state = State.INSTALLING;
            else next(c);
            return;
        }
        // Скачанное не нужно, если мод уже стоит, а ответ об этом до нас не дошёл, или если свежему установщику нужен другой TikTok.
        Recipe r = recipe(c);
        if (r != null && (there(c) == There.OURS && build(c) >= r.build || file(c).length() != r.whole)) erase(c);
        state = State.READY;
    }

    /** picked: файл TikTok, который человек скачал сам. null: качаем. */
    static void start(Context context, Uri picked) {
        if (busy() || state == State.REMOVE || state == State.CONFIRM || state == State.INSTALLING) return;
        Context c = context.getApplicationContext();
        percent = 0;
        question = null;
        own = picked != null;
        state = recipe(c) == null ? State.MAKING : State.LOADING;
        Work.start(c);
        line.post(() -> work(c, picked));
    }

    /** Человек прочитал об ошибке и выбрал другой путь: возвращаемся на первый экран. */
    static void ready() {
        if (state == State.FAILED) state = State.READY;
    }

    static void stop() {
        Fetch f = fetch;
        if (f != null) f.stop = true;
    }

    /** Загрузка, если она идёт. По ней экран видит, что со связью. */
    static Fetch fetch() {
        return fetch;
    }

    /** Человек решил оставить прежний TikTok. Возвращаем место. */
    static void cancel(Context context) {
        Context c = context.getApplicationContext();
        line.post(() -> {
            if (state != State.REMOVE) return;
            forget(c);
            erase(c);
            state = State.READY;
        });
    }

    /** Закрывает все прежние установки, кроме идущей. Номер забываем заранее: на закрытую система тоже присылает отказ. */
    private static void forget(Context c) {
        session = -1;
        memory(c).edit().remove("ready").commit();
        for (PackageInstaller.SessionInfo s : installer(c).getMySessions()) if (!running(s)) drop(c, s.getSessionId());
    }

    private static void work(Context c, Uri picked) {
        int id = -1;
        try {
            // Прерванные прошлые попытки занимают место.
            forget(c);
            Recipe r = recipe(c);
            Map<String, Long> parts = r == null ? parts(c) : null;
            long load = 0, all = 0, libs;
            if (r != null) {
                load = r.need();
                all = r.size;
                libs = r.libs;
            } else {
                libs = parts.remove("libs");
                for (long n : parts.values()) all += n;
            }
            long lack = lack(c, load, all, libs);
            if (lack > 0) {
                full(c, lack);
                return;
            }
            room(c, Math.max(0, load - used(c)) + all);
            // Ключ берём до загрузки: если телефон его не даст, качать незачем.
            Key key = r == null ? null : Key.make(there(c) == There.OURS);
            if (r != null) {
                memory(c).edit().putString("card", print(key.card.getEncoded())).commit();
                load(c, r, picked);
            }
            percent = 0;
            state = State.MAKING;
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(target(c));
            params.setSize(all);
            id = installer(c).createSession(params);
            try (PackageInstaller.Session s = installer(c).openSession(id)) {
                if (r != null) make(c, r, key, s);
                else copy(c, parts, all, s);
                s.setStagingProgress(1);
            }
            // Скачанное ещё пригодится, если человек откажется и передумает. Но место для установки важнее.
            long rest = rest(all, libs) - old(c);
            if (!room(c, rest)) {
                erase(c);
                // Место кончилось, пока мы качали. Говорим сейчас, а не после того, как человек удалит свой TikTok.
                if (!room(c, rest)) {
                    drop(c, id);
                    full(c, Math.max(1, lack(c, load, all, libs)));
                    return;
                }
            }
            session = id;
            memory(c).edit().putInt("ready", id).putLong("age", age(c)).commit();
            next(c);
        } catch (Fetch.Stopped e) {
            state = State.READY;
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            Log.e(TAG, "установка", e);
            if (id >= 0) drop(c, id);
            fail(c, e);
        } finally {
            fetch = null;
        }
    }

    private static void load(Context c, Recipe r, Uri picked) throws IOException {
        long all = r.need();
        ConnectivityManager net = c.getSystemService(ConnectivityManager.class);
        try (RandomAccessFile f = new RandomAccessFile(file(c), "rw")) {
            f.setLength(r.whole);
            Fetch now = fetch = new Fetch(r, f.getChannel(), n -> percent = (int) (n * 100 / all), () -> net.getActiveNetwork() != null);
            if (picked == null) now.run();
            else try (InputStream in = c.getContentResolver().openInputStream(picked)) {
                if (in == null) throw new FileNotFoundException("файл не открылся");
                now.take(in);
            }
            f.getFD().sync();
        }
        self(c, false);
    }

    private static void make(Context c, Recipe r, Key key, PackageInstaller.Session s) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(file(c), "r"); AssetFileDescriptor a = c.getAssets().openFd("mod.zip");
             FileInputStream mod = new FileInputStream(a.getFileDescriptor()); OutputStream to = s.openWrite("base.apk", 0, r.size)) {
            // Мелких записей десятки тысяч, а каждая идёт в систему отдельно: копим.
            OutputStream out = new BufferedOutputStream(to, 1 << 18);
            Make.run(new Zip(f.getChannel(), 0, r.whole), new Zip(mod.getChannel(), a.getStartOffset(), a.getLength()), key.secret, key.card, r.digest, out,
                n -> percent = (int) (n * 100 / r.size));
            out.flush();
            s.fsync(to);
        }
    }

    private static void copy(Context c, Map<String, Long> parts, long all, PackageInstaller.Session s) throws IOException {
        byte[] block = new byte[1 << 18];
        long done = 0;
        for (Map.Entry<String, Long> part : parts.entrySet()) {
            long wrote = 0;
            try (InputStream in = c.getAssets().open(PARTS + part.getKey(), AssetManager.ACCESS_STREAMING);
                 OutputStream out = s.openWrite(part.getKey(), 0, part.getValue())) {
                for (int n; (n = in.read(block)) > 0; ) {
                    out.write(block, 0, n);
                    wrote += n;
                    percent = (int) ((done + wrote) * 100 / all);
                }
                s.fsync(out);
            }
            if (wrote != part.getValue()) throw new IOException("часть " + part.getKey() + " повреждена");
            done += wrote;
        }
    }

    /** Мод собран. Если на его месте стоит другой TikTok, сначала человек должен его удалить. */
    private static void next(Context c) {
        There there = there(c);
        if (there == There.NOTHING || there == There.OURS) commit(c);
        else if (state != State.REMOVE) turn(c, State.REMOVE);
    }

    /** Всё записано, и чужого TikTok на пути нет: просим телефон поставить. */
    private static void commit(Context c) {
        state = State.INSTALLING;
        gone = 0;
        sent = System.currentTimeMillis();
        Intent answer = new Intent(c, Answer.class).setPackage(c.getPackageName()).addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
        try (PackageInstaller.Session s = installer(c).openSession(session)) {
            s.commit(PendingIntent.getBroadcast(c, session, answer, flags).getIntentSender());
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "запрос установки", e);
            fail(c, "Телефон закрыл подготовленную установку. Попробуй снова.", Help.AGAIN);
        }
    }

    private static void drop(Context c, int id) {
        try {
            installer(c).abandonSession(id);
        } catch (RuntimeException e) {
            Log.w(TAG, "старая установка уже закрыта", e);
        }
    }

    /** Ответ системы. finish: что сделать, когда он разобран. */
    static void answer(Context context, Intent intent, Runnable finish) {
        Context c = context.getApplicationContext();
        line.post(() -> {
            int id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1), status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            Log.i(TAG, "ответ " + status + " " + message);
            // Ответ мог поднять установщик заново, тогда номер только в памяти. Ответы на закрытые установки не слушаем.
            if (id >= 0 && id == (session >= 0 ? session : memory(c).getInt("ready", -1))) {
                session = id;
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    question = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                    turn(c, State.CONFIRM);
                } else if (status == PackageInstaller.STATUS_SUCCESS) {
                    done(c);
                } else fail(c, words(status, message, intent.hasExtra("android.content.pm.extra.DEVELOPER_VERIFICATION_FAILURE_REASON")), Help.AGAIN);
            }
            finish.run();
        });
    }

    /** Дальше нужен человек. Если окно закрыто, его позовёт уведомление. */
    private static void turn(Context c, State now) {
        state = now;
        Work.call(c);
    }

    private static void fail(Context c, String text, Help how) {
        problem = text;
        help = how;
        turn(c, State.FAILED);
    }

    private static void fail(Context c, Exception e) {
        // Системные ошибки приходят со следом вызовов, человеку он ни к чему.
        String m = String.valueOf(e.getMessage()).split("\n", 2)[0];
        Recipe r = recipe(c);
        if (e instanceof GeneralSecurityException || e.getCause() instanceof GeneralSecurityException) fail(c, there(c) == There.OURS ? "Телефон не отдаёт ключ, которым подписан мод. Перезагрузи телефон и попробуй снова. Если не поможет, придётся удалить TikTok и поставить мод заново: черновики пропадут, и войти надо будет снова."
            : "Телефон не дал создать ключ для подписи мода. Перезагрузи телефон и попробуй снова.", Help.AGAIN);
        else if (e instanceof Fetch.Disk || state == State.MAKING && m.matches("(?i).*(ENOSPC|space|no room|allocat).*")) fail(c, "Не хватает места. Освободи ещё 1–2 ГБ и попробуй снова.", Help.AGAIN);
        else if (state != State.LOADING) fail(c, r != null ? "Не получилось собрать мод: " + m : "Не получилось подготовить файлы. Возможно, APK скачался не до конца: скачай его заново.", Help.AGAIN);
        else if (own) fail(c, e instanceof Fetch.Wrong ? "Это не тот файл. Нужен TikTok " + r.version + " с сайта APKPure, " + (r.whole >> 20) + " МБ." : "Файл не прочитался. Выбери его ещё раз.", Help.FILE);
        else if (e instanceof Fetch.Wrong || e instanceof Fetch.Refused && ((Fetch.Refused) e).gone())
            fail(c, "На APKPure больше нет TikTok " + r.version + ", из которого собирается мод. Проверь, не вышел ли свежий установщик. Его ставят поверх этого, этот удалять не надо.", Help.FRESH);
        else fail(c, "TikTok не скачался. Проверь интернет и нажми «Продолжить»: то, что уже скачано, сохранилось. Если сайт APKPure у тебя не открывается, включи VPN.", Help.RESUME);
    }

    /** Отказ системы понятными словами. author: Android проверял не само приложение, а его разработчика. */
    private static String words(int status, String message, boolean author) {
        String m = message == null ? "" : message.split("\n", 2)[0];
        switch (status) {
            case PackageInstaller.STATUS_FAILURE_ABORTED:
                return author ? "Android не подтвердил разработчика этого приложения и не дал его поставить. Проверь интернет и попробуй снова."
                    : m.contains("VERIFICATION") ? "Установку остановила Play Защита: это приложение она не знает. Если доверяешь моду, попробуй снова, открой в её окне «Подробнее» и разреши установку. Обычный TikTok можно вернуть из Google Play."
                    : "Установка отменена.";
            case PackageInstaller.STATUS_FAILURE_BLOCKED:
                return "Установку заблокировала защита телефона, например «Автоматический блокиратор» у Samsung.";
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
                return m.contains("DUPLICATE_PACKAGE") ? "Телефон ещё занят прошлой установкой. Подожди минуту и попробуй снова. Не поможет — перезагрузи телефон." : "Мешает другой TikTok. Удали его и попробуй снова. Если есть второй профиль или «Защищённая папка», удали и там.";
            case PackageInstaller.STATUS_FAILURE_STORAGE:
                return "Не хватает места. Освободи ещё 1–2 ГБ и попробуй снова.";
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                return "Этот телефон не подходит.";
            default:
                return m.contains("DOWNGRADE") ? "Уже стоит версия новее этой." : "Телефон отказался ставить приложение. " + m;
        }
    }
}
