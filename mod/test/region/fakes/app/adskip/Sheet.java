package app.adskip;

import android.app.Activity;
import java.util.List;
import java.util.function.IntConsumer;

/** Запоминает, что показали, а выбирает за человека тест. */
final class Sheet {
    static List<String> rows;
    static int now;
    static IntConsumer run;

    static void choose(Activity screen, String title, String note, List<String> rows, int now, IntConsumer run) {
        Sheet.rows = rows;
        Sheet.now = now;
        Sheet.run = run;
    }
}
