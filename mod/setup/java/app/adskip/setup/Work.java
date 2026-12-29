package app.adskip.setup;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

/**
 * Держит установщик в живых, пока он качает, собирает и ставит: иначе Android усыпляет приложение, стоит его свернуть. И зовёт человека,
 * если дальше нужен он, а окно закрыто.
 */
public final class Work extends Service {
    private static final int RUN = 1, CALL = 2;
    private static final String QUIET = "work", LOUD = "call";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private PowerManager.WakeLock lock;

    static void start(Context c) {
        try {
            c.startForegroundService(new Intent(c, Work.class));
        } catch (RuntimeException e) {
            Log.w(Install.TAG, "служба не запустилась, загрузка идёт, пока открыто окно", e);
        }
    }

    static void call(Context c) {
        if (Main.visible) return;
        String text;
        switch (Install.state) {
            case REMOVE:
            case CONFIRM:
                text = "Мод собран. Нажми, чтобы закончить установку.";
                break;
            case DONE:
                text = "Мод установлен. Открой TikTok и войди в аккаунт.";
                break;
            case FAILED:
                text = Install.problem;
                break;
            default:
                return;
        }
        NotificationManager m = channel(c, LOUD, "Когда нужен ты", NotificationManager.IMPORTANCE_DEFAULT);
        m.notify(CALL, new Notification.Builder(c, LOUD).setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle("TikTok AdSkip")
            .setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text)).setContentIntent(open(c)).setAutoCancel(true).build());
    }

    /** Человек пришёл, звать больше не надо. */
    static void hush(Context c) {
        c.getSystemService(NotificationManager.class).cancel(CALL);
    }

    private static NotificationManager channel(Context c, String id, String name, int weight) {
        NotificationManager m = c.getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel(id, name, weight));
        return m;
    }

    private static PendingIntent open(Context c) {
        return PendingIntent.getActivity(c, 0, new Intent(c, Main.class), PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    public void onCreate() {
        channel(this, QUIET, "Ход установки", NotificationManager.IMPORTANCE_LOW);
        lock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "adskip:setup");
        lock.setReferenceCounted(false);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int id) {
        if (Build.VERSION.SDK_INT >= 29) startForeground(RUN, note(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(RUN, note());
        handler.removeCallbacksAndMessages(null);
        watch();
        return START_NOT_STICKY;
    }

    private void watch() {
        if (!Install.busy() && Install.state != Install.State.INSTALLING) {
            stopSelf();
            return;
        }
        // Каждый раз продлеваем на минуту: если служба вдруг замрёт, телефон всё равно уснёт. Пока нет интернета, пусть спит.
        Fetch f = Install.fetch();
        if (f == null || !f.idle) lock.acquire(60_000);
        getSystemService(NotificationManager.class).notify(RUN, note());
        handler.postDelayed(this::watch, 1000);
    }

    private Notification note() {
        Install.State s = Install.state;
        return new Notification.Builder(this, QUIET).setSmallIcon(android.R.drawable.stat_sys_download).setContentTitle("TikTok AdSkip")
            .setContentText(s == Install.State.LOADING ? Install.own ? "Читаю выбранный файл" : "Скачиваю TikTok" : s == Install.State.MAKING ? "Собираю мод" : "Телефон ставит мод")
            .setProgress(100, Install.percent, !Install.busy()).setContentIntent(open(this)).setOngoing(true).setOnlyAlertOnce(true).build();
    }

    /** С Android 15 такой службе дают шесть часов в сутки, после них её надо закрыть самим. Докачать можно с того же места. */
    @Override
    public void onTimeout(int id, int type) {
        stopSelf();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (lock.isHeld()) lock.release();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
