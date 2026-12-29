package app.adskip.setup;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.os.Build;
import android.util.Log;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Установка всех частей TikTok за один раз. Состояние общее, поэтому переживает пересоздание экрана. */
final class Install {
    static final String TAG = "AdSkipSetup", TARGET = "com.zhiliaoapp.musically", PARTS = "parts/";

    enum State { READY, COPYING, CONFIRM, INSTALLING, DONE, FAILED }

    static volatile State state = State.READY;
    static volatile int percent;
    static volatile String problem = "";
    /** Системный вопрос «Установить приложение?». Экран показывает его, когда сам на виду. */
    static volatile Intent question;
    /** Номер текущей установки. Ответы от прежних не слушаем. */
    static volatile int session = -1;

    private Install() {}

    /** Имена и размеры частей. */
    static Map<String, Long> parts(Context c) throws IOException {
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

    static long size(Context c) {
        long sum = 0;
        try {
            for (long n : parts(c).values()) sum += n;
        } catch (IOException | NumberFormatException e) {
            Log.e(TAG, "список частей", e);
        }
        return sum;
    }

    private static Signature[] signers(Context c, String name) {
        try {
            PackageInfo p = c.getPackageManager().getPackageInfo(name, PackageManager.GET_SIGNING_CERTIFICATES);
            return p.signingInfo == null ? new Signature[0] : p.signingInfo.getApkContentsSigners();
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    static boolean installed(Context c) {
        return signers(c, TARGET) != null;
    }

    /** Стоит TikTok с другой подписью, то есть обычный. Поверх него Android мод не поставит. */
    static boolean foreign(Context c) {
        Signature[] there = signers(c, TARGET), own = signers(c, c.getPackageName());
        return there != null && (own == null || own.length == 0 || there.length == 0 || !there[0].equals(own[0]));
    }

    /**
     * Человек уже согласился, и телефон ставит приложение. Свои 80 % хода мы отдаём сразу после копирования, остальное
     * система прибавляет только после согласия. В это время установку нельзя ни отменять, ни спрашивать о ней снова:
     * закрытый второй вопрос система считает отказом и обрывает работу на середине.
     */
    static boolean running(PackageInstaller.SessionInfo s) {
        return s != null && s.getProgress() > .85f;
    }

    static boolean running(Context c) {
        return session >= 0 && running(c.getPackageManager().getPackageInstaller().getSessionInfo(session));
    }

    /** Система закрыла установку, а ответ до нас не дошёл. */
    static boolean lost(Context c) {
        return session >= 0 && c.getPackageManager().getPackageInstaller().getSessionInfo(session) == null;
    }

    /** Экран закрыли посреди установки и открыли снова: продолжаем ждать ту же. */
    static synchronized void resume(Context c) {
        if (state != State.READY) return;
        for (PackageInstaller.SessionInfo s : c.getPackageManager().getPackageInstaller().getMySessions()) if (running(s)) {
            session = s.getSessionId();
            state = State.INSTALLING;
            return;
        }
    }

    static synchronized void start(Context context) {
        if (state == State.COPYING || state == State.CONFIRM || state == State.INSTALLING) return;
        Context c = context.getApplicationContext();
        percent = 0;
        problem = "";
        question = null;
        state = State.COPYING;
        new Thread(() -> copy(c), "install").start();
    }

    private static void copy(Context c) {
        PackageInstaller installer = c.getPackageManager().getPackageInstaller();
        int id = -1;
        try {
            // Прерванные прошлые попытки занимают место.
            for (PackageInstaller.SessionInfo old : installer.getMySessions()) if (!running(old)) drop(installer, old.getSessionId());
            Map<String, Long> parts = parts(c);
            long all = 0, done = 0;
            for (long n : parts.values()) all += n;
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(TARGET);
            params.setSize(all);
            session = id = installer.createSession(params);
            try (PackageInstaller.Session s = installer.openSession(id)) {
                byte[] block = new byte[1 << 18];
                for (Map.Entry<String, Long> part : parts.entrySet()) {
                    long wrote = 0;
                    try (InputStream in = c.getAssets().open(PARTS + part.getKey(), android.content.res.AssetManager.ACCESS_STREAMING);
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
                s.setStagingProgress(1);
                state = State.INSTALLING;
                Intent answer = new Intent(c, Answer.class).setPackage(c.getPackageName());
                int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                s.commit(PendingIntent.getBroadcast(c, id, answer, flags).getIntentSender());
            }
        } catch (IOException | RuntimeException e) {
            Log.e(TAG, "копирование", e);
            if (id >= 0) drop(installer, id);
            String text = String.valueOf(e.getMessage());
            fail(text.contains("ENOSPC") || text.contains("space") ? "Не хватает места. Освободи примерно 2 ГБ и попробуй снова."
                : "Не получилось подготовить файлы. Возможно, APK скачался не до конца: скачай его заново.");
        }
    }

    private static void drop(PackageInstaller installer, int id) {
        try {
            installer.abandonSession(id);
        } catch (RuntimeException e) {
            Log.w(TAG, "старая установка уже закрыта", e);
        }
    }

    static void fail(String text) {
        problem = text;
        state = State.FAILED;
    }

    /** Ответ системы понятными словами. */
    static String words(int status, String message) {
        String m = message == null ? "" : message;
        switch (status) {
            case PackageInstaller.STATUS_FAILURE_ABORTED:
                return "Установка отменена.";
            case PackageInstaller.STATUS_FAILURE_BLOCKED:
                return "Установку заблокировала защита телефона (Play Защита или Auto Blocker у Samsung).";
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
                return m.contains("DOWNGRADE") ? "Уже стоит версия новее этой." : "Мешает обычный TikTok. Удали его и попробуй снова. Если есть второй профиль или «Защищённая папка», удали и там.";
            case PackageInstaller.STATUS_FAILURE_STORAGE:
                return "Не хватает места. Освободи примерно 2 ГБ и попробуй снова.";
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                return "Этот телефон не подходит.";
            default:
                if (m.contains("DUPLICATE_PACKAGE")) return "Телефон ещё занят прошлой установкой. Подожди минуту и попробуй снова. Не поможет — перезагрузи телефон.";
                return m.contains("DOWNGRADE") ? "Уже стоит версия новее этой." : "Телефон отказался ставить приложение. " + m;
        }
    }
}
