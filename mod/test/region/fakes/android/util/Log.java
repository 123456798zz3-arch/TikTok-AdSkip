package android.util;

import java.util.ArrayList;
import java.util.List;

public class Log {
    public static final List<String> lines = new ArrayList<>();

    public static int i(String tag, String text) {
        lines.add(text);
        return 0;
    }

    public static int w(String tag, String text) {
        lines.add(text);
        return 0;
    }
}
