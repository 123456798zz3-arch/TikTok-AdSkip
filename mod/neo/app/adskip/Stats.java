package app.adskip;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

/** Сколько вставок пропущено и сколько времени это сберегло. Хранится только на этом телефоне. */
final class Stats {
    private static final String FILE = "adskip", COUNT = "count", TIME = "time";
    private static SharedPreferences store;
    private static Runnable viewer;

    private Stats() {}

    static synchronized void open(Context context) {
        if (store == null) store = context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static synchronized int count() {
        return store == null ? 0 : store.getInt(COUNT, 0);
    }

    /** Сбережённое время в миллисекундах. */
    static synchronized long time() {
        return store == null ? 0 : store.getLong(TIME, 0);
    }

    static synchronized void add(int count, long ms) {
        if (store == null || count == 0 && ms == 0) return;
        store.edit().putInt(COUNT, Math.max(0, count() + count)).putLong(TIME, Math.max(0, time() + ms)).apply();
        if (viewer != null) new Handler(Looper.getMainLooper()).post(viewer);
    }

    /** Кому показать новые числа. */
    static synchronized void watch(Runnable viewer) {
        Stats.viewer = viewer;
    }

    /** Время словами: две самые крупные части. */
    static String words(long ms) {
        long s = ms / 1000, m = s / 60, h = m / 60, d = h / 24;
        return d > 0 ? d + " дн " + h % 24 + " ч" : h > 0 ? h + " ч " + m % 60 + " мин" : m > 0 ? m + " мин " + s % 60 + " с" : s + " с";
    }

    /** Подпись под числом: реклама, рекламы, реклам. */
    static String label(int n) {
        int ten = n % 10, all = n % 100;
        return ten == 1 && all != 11 ? "реклама пропущена" : ten > 1 && ten < 5 && (all < 12 || all > 14) ? "рекламы пропущено" : "реклам пропущено";
    }
}
