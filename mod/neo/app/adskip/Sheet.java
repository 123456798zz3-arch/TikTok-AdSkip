package app.adskip;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.function.IntConsumer;

/**
 * Лист снизу экрана: жалоба на пропуск и выбор из списка. В жалобе человек выбирает, что не так, мод складывает ролик и журнал в один файл и открывает Telegram, а кому
 * его отправить и отправлять ли, решает человек. Без его нажатия файл не собирается и никуда не уходит.
 */
final class Sheet {
    private static final String[] TELEGRAM = {"org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram"};
    /** Папка и имя, под которыми TikTok сам отдаёт файлы другим приложениям. */
    private static final String FOLDER = "share_content_cache", SHARED = "share_sdk_path_0", NAME = "AdSkip-";
    private static final long PATIENCE = 4000;

    private final Activity screen;
    private final Watch watch;
    private final Clip clip;
    private final double at;
    private final boolean costly;
    private final Dialog box;
    private final LinearLayout body;
    private volatile boolean closed;

    private Sheet(Activity screen, Watch watch, Clip clip, double at, boolean costly) {
        this.screen = screen;
        this.watch = watch;
        this.clip = clip;
        this.at = at;
        this.costly = costly;
        box = new Dialog(screen);
        box.requestWindowFeature(Window.FEATURE_NO_TITLE);
        body = new LinearLayout(screen);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, px(20), 0, px(12));
        GradientDrawable back = new GradientDrawable();
        back.setColor(0xFF1C1C1F);
        float r = px(20);
        back.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        body.setBackground(back);
        box.setContentView(body);
        Window w = box.getWindow();
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        w.setGravity(Gravity.BOTTOM);
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        w.setWindowAnimations(android.R.style.Animation_InputMethod);
        w.setDimAmount(.45f);
        box.setOnDismissListener(d -> closed = true);
    }

    /** Спрашивает, что не так. at: где стоит ролик, в секундах. */
    static void ask(Activity screen, Watch watch, Clip clip, double at, boolean costly) {
        Sheet s = new Sheet(screen, watch, clip, at, costly);
        s.head("Что не так с пропуском?", "Ролик и журнал мода соберутся в один файл. Отправь его в Telegram тому, кто дал тебе этот мод.");
        s.row("Реклама не пропустилась", () -> s.make(Report.MISSED));
        s.row("Реклама пропустилась не вся", () -> s.make(Report.PART));
        s.row("Пропустилось лишнее", () -> s.make(Report.EXTRA));
        s.last("Отмена");
        s.box.show();
    }

    /** Что не так, уже известно. */
    static void tell(Activity screen, Watch watch, Clip clip, double at, boolean costly, String what) {
        Sheet s = new Sheet(screen, watch, clip, at, costly);
        s.make(what);
        s.box.show();
    }

    /** Выбор из списка. Сейчас стоит строка now. */
    static void choose(Activity screen, String title, String note, List<String> rows, int now, IntConsumer run) {
        Sheet s = new Sheet(screen, null, null, 0, false);
        s.head(title, note);
        LinearLayout list = new LinearLayout(screen);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < rows.size(); i++) {
            int row = i;
            s.line(list);
            s.button(list, i == now ? rows.get(i) + "  ✓" : rows.get(i), i == now ? 0xFF7FD6FF : Color.WHITE, Gravity.START, () -> {
                s.box.dismiss();
                run.accept(row);
            });
        }
        // На низком экране прокручивается только список, а заголовок и «Отмена» остаются на месте.
        ScrollView room = new ScrollView(screen);
        room.addView(list);
        s.body.addView(room, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        s.last("Отмена");
        s.box.show();
    }

    // --- Вид -------------------------------------------------------------

    private void head(String title, String note) {
        TextView top = text(title, Color.WHITE, 19);
        top.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        top.setPadding(px(20), 0, px(20), px(6));
        TextView more = text(note, 0xFF9A9AA2, 14);
        more.setPadding(px(20), 0, px(20), px(12));
        body.addView(top);
        body.addView(more);
    }

    private void row(String text, Runnable run) {
        line(body);
        button(body, text, Color.WHITE, Gravity.START, run);
    }

    private void line(LinearLayout to) {
        View line = new View(screen);
        line.setBackgroundColor(0x1FFFFFFF);
        LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, px(.5f)));
        at.leftMargin = px(20);
        to.addView(line, at);
    }

    private void last(String text) {
        View gap = new View(screen);
        body.addView(gap, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(6)));
        button(body, text, 0xFF7FD6FF, Gravity.CENTER_HORIZONTAL, box::dismiss);
    }

    private void button(LinearLayout to, String text, int color, int side, Runnable run) {
        TextView v = text(text, color, 17);
        v.setGravity(side | Gravity.CENTER_VERTICAL);
        // С крупным шрифтом надпись занимает две строки.
        v.setPadding(px(20), px(10), px(20), px(10));
        v.setMinHeight(px(54));
        StateListDrawable touch = new StateListDrawable();
        touch.addState(new int[]{android.R.attr.state_pressed}, new ColorDrawable(0x24FFFFFF));
        touch.addState(new int[0], new ColorDrawable(Color.TRANSPARENT));
        touch.setExitFadeDuration(180);
        v.setBackground(touch);
        v.setClickable(true);
        v.setOnClickListener(x -> {
            try {
                run.run();
            } catch (RuntimeException | OutOfMemoryError e) {
                Log.error("лист", e);
                box.dismiss();
            }
        });
        to.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void busy(String text) {
        body.removeAllViews();
        LinearLayout line = new LinearLayout(screen);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(px(20), px(6), px(20), px(14));
        ProgressBar wheel = new ProgressBar(screen);
        wheel.setIndeterminateTintList(ColorStateList.valueOf(0xFF7FD6FF));
        line.addView(wheel, new LinearLayout.LayoutParams(px(26), px(26)));
        TextView v = text(text, Color.WHITE, 17);
        v.setPadding(px(14), 0, 0, 0);
        line.addView(v);
        body.addView(line);
        last("Отмена");
    }

    /** Пока файл собирался, человек вышел из TikTok. Открыть Telegram из фона система не даёт, поэтому ждём его здесь. */
    private void ready(File file, String what) {
        body.removeAllViews();
        head("Отчёт готов", "Осталось отправить его в Telegram.");
        row("Отправить", () -> deliver(file, what));
        last("Отмена");
    }

    private void sorry(String text) {
        body.removeAllViews();
        head("Не получилось", text);
        last("Закрыть");
    }

    private TextView text(String text, int color, int size) {
        TextView v = new TextView(screen);
        v.setText(text);
        v.setTextColor(color);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        return v;
    }

    private int px(float dp) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, screen.getResources().getDisplayMetrics()));
    }

    // --- Файл ------------------------------------------------------------

    private void make(String what) {
        busy("Собираю ролик и журнал…");
        new Thread(() -> {
            File file = null;
            try {
                file = write(what);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                Log.error("отчёт", e);
            }
            File ready = file;
            screen.runOnUiThread(() -> done(ready, what));
        }, "adskip-report").start();
    }

    private void done(File file, String what) {
        if (closed || screen.isFinishing() || screen.isDestroyed()) return;
        if (file == null) sorry("Файл не собрался. Проверь, есть ли на телефоне свободное место, и попробуй ещё раз.");
        // Быстрый отчёт бывает готов раньше, чем появится сам лист.
        else if (screen.hasWindowFocus() || box.getWindow().getDecorView().hasWindowFocus()) deliver(file, what);
        else ready(file, what);
    }

    private void deliver(File file, String what) {
        try {
            if (send(file, Report.caption(clip, what, at))) box.dismiss();
            else sorry("Ни одно приложение не приняло файл.");
        } catch (RuntimeException e) {
            Log.error("отправка отчёта", e);
            sorry("Приложение не открылось.");
        }
    }

    private File write(String what) throws IOException, InterruptedException {
        if (watch != null) watch.explain(clip, PATIENCE);
        String why = "в отчёте";
        byte[] video = clip.data;
        if (video == null) try {
            video = download();
        } catch (IOException e) {
            Log.error("видео для отчёта", e);
            why = "не скачалось, есть только ссылка";
        }
        if (video == null && why.equals("в отчёте")) why = "подходящего файла нет, есть только ссылка";
        // Отменили, пока ждали сеть. Дальше удаляются старые отчёты, а среди них может быть уже отданный Telegram.
        if (closed) throw new InterruptedException();
        File folder = new File(screen.getCacheDir(), FOLDER);
        if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("папка не создана");
        File[] old = folder.listFiles((d, n) -> n.startsWith(NAME) && n.endsWith(".zip"));
        if (old != null) for (File f : old) if (!f.delete()) Log.say("старый отчёт не удалился");
        File file = new File(folder, NAME + new SimpleDateFormat("yyyy-MM-dd-HHmmss", Locale.ROOT).format(new Date()) + ".zip");
        try (OutputStream out = new BufferedOutputStream(new FileOutputStream(file), 1 << 16)) {
            Report.pack(out, video, Report.text(clip, what, at, facts(), why, Log.last()));
        }
        Log.say("отчёт собран, " + file.length() / 1024 + " КБ");
        return file;
    }

    /** Та же версия файла, которую разбирал мод, а если она уже недоступна, любая другая. null: файлов нет. */
    private byte[] download() throws IOException {
        IOException last = null;
        for (int i = 0; i < clip.sources.size(); i++) try {
            return Load.get(clip.sources.get((clip.source + i) % clip.sources.size()), true, () -> !closed);
        } catch (IOException e) {
            last = e;
        }
        if (last != null) throw last;
        return null;
    }

    private String facts() {
        String tiktok = "?";
        try {
            tiktok = screen.getPackageManager().getPackageInfo(screen.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            Log.error("версия", e);
        }
        ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
        screen.getSystemService(ActivityManager.class).getMemoryInfo(memory);
        PowerManager power = screen.getSystemService(PowerManager.class);
        Runtime r = Runtime.getRuntime();
        return "TikTok " + tiktok + ", " + Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE + "\nПамять телефона: свободно " + (memory.availMem >> 20) + " из " + (memory.totalMem >> 20)
            + " МБ, приложения: занято " + ((r.totalMemory() - r.freeMemory()) >> 20) + " из " + (r.maxMemory() >> 20) + " МБ\nНагрев " + (Build.VERSION.SDK_INT < 29 ? "?" : power.getCurrentThermalStatus())
            + " из 6, экономия заряда " + (power.isPowerSaveMode() ? "включена" : "выключена") + ", интернет " + (costly ? "платный" : "без ограничений")
            + "\nСтрана: " + Region.about();
    }

    // --- Отправка --------------------------------------------------------

    /** Открывает Telegram с готовым файлом, а если его нет, выбор приложения. */
    private boolean send(File file, String text) {
        Uri uri = new Uri.Builder().scheme("content").authority(screen.getPackageName() + ".fileprovider").appendPath(SHARED).appendPath(file.getName()).build();
        Intent i = new Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_TEXT, text).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        i.setClipData(ClipData.newRawUri(file.getName(), uri));
        for (String app : TELEGRAM) if (open(new Intent(i).setPackage(app))) return true;
        return open(Intent.createChooser(i, "Отправить отчёт"));
    }

    private boolean open(Intent i) {
        try {
            screen.startActivity(i);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.say("приложение для отправки не открылось: " + i.getPackage() + ", " + e.getClass().getSimpleName());
            return false;
        }
    }
}
