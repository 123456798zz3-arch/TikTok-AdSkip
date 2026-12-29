package android.content;

import android.content.pm.PackageManager;
import android.telephony.TelephonyManager;
import java.util.HashMap;
import java.util.Map;

/** Замена Android для проверки страны: настройки лежат в памяти, а телефон отвечает то, что велел тест. */
public class Context {
    public static final int MODE_PRIVATE = 0;
    public static final String TELEPHONY_SERVICE = "phone";
    public static final Map<String, String> kept = new HashMap<>();
    public static boolean broken, full;

    public SharedPreferences getSharedPreferences(String name, int mode) {
        if (broken) throw new IllegalStateException("хранилище ещё закрыто");
        return new SharedPreferences();
    }

    public Object getSystemService(String name) {
        return TelephonyManager.phone;
    }

    @SuppressWarnings("unchecked")
    public <T> T getSystemService(Class<T> kind) {
        return (T) new android.app.ActivityManager();
    }

    public String getPackageName() {
        return "app";
    }

    public PackageManager getPackageManager() {
        return new PackageManager();
    }
}
