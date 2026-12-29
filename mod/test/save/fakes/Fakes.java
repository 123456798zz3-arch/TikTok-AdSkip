package app.adskip;

import android.app.Activity;
import android.content.Context;
import android.net.Uri;
import java.io.File;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Замены журнала, экрана, галереи и сети телефона. */
class Log {
    static final List<String> said = Collections.synchronizedList(new ArrayList<>()), errors = Collections.synchronizedList(new ArrayList<>());

    static void say(String t) {
        said.add(t);
    }

    static void error(String w, Throwable e) {
        errors.add(w + ": " + e);
    }

    static void background() {}
}

class Load {
    static HttpURLConnection open(String url, int wait, int silence) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(Math.min(wait, 700));
        c.setReadTimeout(Math.min(silence, 700));
        c.setUseCaches(false);
        return c;
    }
}

class Note {
    static final List<String> going = Collections.synchronizedList(new ArrayList<>()), done = Collections.synchronizedList(new ArrayList<>());
    static volatile Runnable cancel, action;
    static volatile int hidden;

    static void going(Activity a, String text, Runnable c) {
        main();
        going.add(text);
        cancel = c;
    }

    static void done(String text, String name, Runnable run) {
        main();
        action = run;
        done.add(text + (name == null ? "" : " [" + name + "]"));
    }

    static void hide() {
        main();
        hidden++;
    }

    static void main() {
        if (!Thread.currentThread().getName().equals("main")) throw new IllegalStateException("не главный поток");
    }
}

class Gallery {
    static final String ACCESS = "write";
    static final List<String> names = Collections.synchronizedList(new ArrayList<>());
    static final List<byte[]> files = Collections.synchronizedList(new ArrayList<>());
    static volatile boolean locked;
    static volatile IOException fail;

    static boolean locked(Context c) {
        return locked;
    }

    /** Настоящий телефон открывает WebP и HEIC. Здесь портится только файл с пометкой. */
    static boolean jpeg(File photo) throws IOException {
        byte[] b = Files.readAllBytes(photo.toPath());
        if (b[b.length - 1] == 13) return false;
        b[0] = (byte) 0xff;
        b[1] = (byte) 0xd8;
        b[2] = (byte) 0xff;
        Files.write(photo.toPath(), b);
        return true;
    }

    static Uri put(Context c, File from, String name, String mime) throws IOException, InterruptedException {
        if (fail != null) throw fail;
        files.add(Files.readAllBytes(from.toPath()));
        names.add(name + " " + mime);
        return new Uri(name);
    }
}
