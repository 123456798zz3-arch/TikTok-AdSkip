package app.adskip;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;
import com.ss.android.ugc.aweme.feed.model.Aweme;
import com.ss.android.ugc.aweme.utils.ActivityStack;
import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Сохраняет ролик или фотографии без водяного знака: качает, кладёт в галерею и говорит, что вышло. */
final class Save {
    /** Как часто менять цифру на экране, в мс. */
    private static final long OFTEN = 200;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** Просьбы идут по одной. Без дела поток закрывается. */
    private static final ThreadPoolExecutor LINE = new ThreadPoolExecutor(1, 1, 20, TimeUnit.SECONDS, new LinkedBlockingQueue<>(), run -> new Thread(run, "adskip-save"));
    /** Что сейчас качается или ждёт очереди. Только для главного потока. */
    private static final Map<String, Save> ASKED = new HashMap<>();
    private static boolean swept;

    static {
        LINE.allowCoreThreadTimeOut(true);
    }

    private final Context context;
    private final String id;
    /** Файлы. У каждого варианты, лучший первым, а у варианта адреса, по которым лежит одно и то же. */
    private final List<List<List<String>>> files;
    private final boolean photo;
    private final String name = "TikTok_" + new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(new Date());
    private final Fetch fetch = new Fetch(Load::open, 500);
    private volatile boolean stop;
    /** Сколько файлов уже в галерее. Повтор продолжает со следующего. */
    private int done;
    private Uri first;
    private String mime;
    private long said, bytes;

    private Save(Context context, Aweme a) {
        this.context = context;
        id = a.getAid();
        photo = a.getPhotoModeImageInfo() != null;
        files = Pick.files(a);
    }

    // --- Просьба ---------------------------------------------------------

    /** Человек нажал кнопку. */
    static void start(Aweme item) {
        Aweme a = Pick.inner(item);
        Activity on = ActivityStack.getTopActivity();
        if (on == null || ASKED.containsKey(a.getAid())) return;
        if (Gallery.locked(on)) {
            on.requestPermissions(new String[]{Gallery.ACCESS}, 1);
            Note.done("Разреши доступ к памяти и нажми ещё раз", null, null);
            return;
        }
        Log.say("сохраняю " + Pick.about(a));
        new Save(on.getApplicationContext(), a).go();
    }

    private void go() {
        ASKED.put(id, this);
        stop = false;
        LINE.execute(this::run);
        show(photo ? "Скачиваю фото…" : "Скачиваю…");
    }

    private void cancel() {
        stop = true;
        ASKED.remove(id, this);
        Note.hide();
    }

    private void run() {
        Log.background();
        long since = SystemClock.elapsedRealtime();
        File part = null;
        try {
            part = part();
            while (done < files.size()) {
                Kind kind = take(files.get(done), part);
                if (kind == null) {
                    Log.say("сохранение отменено");
                    return;
                }
                Uri uri = Gallery.put(context, part, name + (files.size() > 1 ? "_" + (done + 1) : "") + "." + kind.end, kind.mime);
                bytes += part.length();
                if (done++ == 0) {
                    first = uri;
                    mime = kind.mime;
                }
            }
            Log.say("сохранено: " + (photo ? "фото " + done : "ролик") + ", " + bytes / 1024 + " КБ за " + (SystemClock.elapsedRealtime() - since) + " мс");
            end(done > 1 ? "Сохранено фото: " + done : "Сохранено в галерею", first == null ? null : "Открыть", this::open);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            Log.error("сохранение", e);
            fail(e);
        } finally {
            if (part != null && !part.delete()) Log.say("временный файл не удалился");
            MAIN.post(() -> ASKED.remove(id, this));
        }
    }

    /** Место, куда файл качается, пока он не целый. Остатки прошлых запусков здесь уже никому не нужны. */
    private File part() throws IOException {
        File folder = new File(context.getCacheDir(), "adskip-save");
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("папка не создана");
        File[] old = swept ? null : folder.listFiles();
        if (old != null) for (File f : old) if (!f.delete()) Log.say("старый временный файл не удалился");
        swept = true;
        return File.createTempFile("part", null, folder);
    }

    /** Ответ: что скачалось. null: отменили. */
    private Kind take(List<List<String>> ways, File part) throws IOException {
        IOException last = null;
        for (List<String> urls : ways) try {
            if (fetch.file(urls, part, this::meter, () -> !stop) < 0) return null;
            Kind kind = Kind.of(part);
            if (kind == Kind.WEBP || kind == Kind.HEIC) kind = Gallery.jpeg(part) ? Kind.JPEG : null;
            if (kind != null && kind.video() != photo) return kind;
            last = new IOException("пришёл файл другого вида");
        } catch (Fetch.Refused e) {
            last = e;
        }
        throw last == null ? new IOException("нет адреса") : last;
    }

    private void meter(long at, long all) {
        long now = SystemClock.uptimeMillis();
        if (now - said < OFTEN) return;
        said = now;
        String text = photo ? "Скачиваю фото " + (done + 1) + " из " + files.size() : all > 0 ? "Скачиваю… " + at * 100 / all + " %" : "Скачиваю… " + at / (1 << 20) + " МБ";
        MAIN.post(() -> show(text));
    }

    // --- На экране -------------------------------------------------------

    private void show(String text) {
        Activity on = ActivityStack.getTopActivity();
        if (stop || on == null || ActivityStack.isAppBackGround()) return;
        try {
            int more = ASKED.size() - 1;
            Note.going(on, more > 0 ? text + ", ждёт ещё " + more : text, this::cancel);
        } catch (RuntimeException e) {
            Log.error("ход сохранения", e);
        }
    }

    /** Итог. Если TikTok свёрнут, скажет сам Android. */
    private void end(String text, String action, Runnable run) {
        MAIN.post(() -> {
            if (stop) return;
            try {
                if (ActivityStack.isAppBackGround()) Toast.makeText(context, text, Toast.LENGTH_LONG).show();
                else Note.done(text, action, run);
            } catch (RuntimeException e) {
                Log.error("итог сохранения", e);
            }
        });
    }

    private void fail(Throwable e) {
        String some = done > 0 ? "Сохранено " + done + " из " + files.size() + ", " : "";
        if (e instanceof Fetch.Refused) end("Ссылка устарела, обнови ленту", null, null);
        else if (Fetch.full(e)) end("На телефоне не хватает места", null, null);
        else end(some + (e instanceof Fetch.Lost ? some.isEmpty() ? "Нет связи, не скачалось" : "дальше нет связи" : some.isEmpty() ? "Не получилось сохранить" : "дальше не вышло"), "Повторить", this::go);
    }

    private void open() {
        Activity on = ActivityStack.getTopActivity();
        if (on == null) return;
        try {
            on.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(first, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.error("галерея", e);
            Note.done("Открой галерею, альбом TikTok", null, null);
        }
    }
}
