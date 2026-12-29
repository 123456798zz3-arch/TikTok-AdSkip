package app.adskip;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

class Log {
    static final List<String> all = Collections.synchronizedList(new ArrayList<>());

    static void say(String text) {
        all.add(text);
    }

    static void error(String where, Throwable e) {
        all.add("[ошибка] " + where + " " + e);
    }

    static void background() {}
}
