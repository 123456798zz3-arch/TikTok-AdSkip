package android.content;

import java.util.HashMap;
import java.util.Map;

/** Замена Android для проверки счётчика: хранилище лежит в памяти. */
public class Context {
    public static final int MODE_PRIVATE = 0;
    public final Map<String, Object> kept = new HashMap<>();

    public Context getApplicationContext() {
        return this;
    }

    public SharedPreferences getSharedPreferences(String name, int mode) {
        return new SharedPreferences(kept);
    }
}
