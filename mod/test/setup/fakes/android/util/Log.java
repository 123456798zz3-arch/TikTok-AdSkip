package android.util;

/** Журнал телефона на ПК: просто печатает. */
public final class Log {
    private Log() {}

    public static int w(String tag, String text) {
        System.out.println(text);
        return 0;
    }

    public static int w(String tag, String text, Throwable e) {
        return w(tag, text + ": " + e);
    }
}
