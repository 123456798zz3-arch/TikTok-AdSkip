package android.app;

import android.content.Context;
import android.content.Intent;
import java.util.ArrayList;
import java.util.List;

public class Activity extends Context {
    /** Всё, что приложение сделало с собой, по порядку. */
    public static final List<String> done = new ArrayList<>();

    public void startActivity(Intent i) {
        done.add(i.fresh ? "запуск" : "не тот запуск");
    }
}
