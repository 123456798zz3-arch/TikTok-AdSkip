package app.adskip;

import android.os.Process;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Журнал: только счётчики и время. Номеров роликов, имён, текста и ссылок здесь нет. Последние строки держим в памяти:
 * они понадобятся, если человек сам соберёт отчёт о плохом пропуске.
 */
final class Log {
    private static final String TAG = "AdSkip";
    private static final int KEEP = 300;
    private static final String[] LAST = new String[KEEP];
    private static final long[] WHEN = new long[KEEP];
    private static int count;

    private Log() {}

    static void say(String text) {
        android.util.Log.i(TAG, text);
        keep(text);
    }

    static void error(String where, Throwable e) {
        StackTraceElement[] at = e.getStackTrace();
        String text = "[ошибка] " + where + ": " + e.getClass().getName() + own(e) + (at.length > 0 ? " в " + at[0] : "");
        android.util.Log.w(TAG, text);
        keep(text);
    }

    private static void keep(String text) {
        synchronized (LAST) {
            LAST[count % KEEP] = text;
            WHEN[count++ % KEEP] = System.currentTimeMillis();
        }
    }

    /** Последние строки журнала со временем. */
    static List<String> last() {
        List<String> out = new ArrayList<>();
        SimpleDateFormat time = new SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT);
        synchronized (LAST) {
            for (int i = Math.max(0, count - KEEP); i < count; i++) out.add(time.format(new Date(WHEN[i % KEEP])) + " " + LAST[i % KEEP]);
        }
        return out;
    }

    /** Текст ошибки берём только свой, он по-русски. В чужом может быть адрес. */
    private static String own(Throwable e) {
        String m = e.getMessage();
        return m != null && !m.isEmpty() && m.charAt(0) >= 'а' && m.charAt(0) <= 'я' && !m.contains("://") ? " (" + m + ")" : "";
    }

    /**
     * Уступаем плееру и прокрутке, но не уходим на самые медленные ядра. TikTok на старте закрепляет главный поток за двумя
     * быстрыми ядрами, и наши потоки обычно остаются там же. Снимать привязку пробовали: разбор ролика стал дольше на 15 %.
     */
    static void background() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT + 5);
    }
}
