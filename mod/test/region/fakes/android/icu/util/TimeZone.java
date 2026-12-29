package android.icu.util;

public class TimeZone {
    /** Как на телефоне: у пояса есть страна, а у GMT+3 её нет. */
    public static String getRegion(String id) {
        if (id.startsWith("GMT")) throw new IllegalArgumentException(id);
        return id.equals("Europe/Moscow") || id.equals("Asia/Vladivostok") ? "RU" : id.equals("Europe/Amsterdam") ? "NL" : "001";
    }
}
