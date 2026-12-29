package app.adskip;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Замены сети, декодера и чтения для проверки очереди без телефона. */
class Log {
    static final List<String> errors = Collections.synchronizedList(new ArrayList<>());
    static final List<String> said = Collections.synchronizedList(new ArrayList<>());

    static void say(String t) {
        said.add(t);
    }

    static void error(String w, Throwable e) {
        errors.add(w + " " + e);
    }

    static void background() {}
}

class Load {
    static final int LIMIT = 40 << 20;

    static class TooBig extends IOException {}

    static volatile int count, texts, now, most;
    static volatile long takes = 60;
    static volatile IOException fail;
    static volatile boolean memory;
    static volatile String text = "";

    static byte[] get(Clip.Source s, boolean patient, BooleanSupplier needed) throws IOException {
        synchronized (Load.class) {
            most = Math.max(most, ++now);
        }
        try {
            for (long end = System.currentTimeMillis() + takes; System.currentTimeMillis() < end; ) {
                Thread.sleep(5);
                if (!needed.getAsBoolean()) return null;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            synchronized (Load.class) {
                now--;
                count++;
            }
        }
        if (memory) throw new OutOfMemoryError();
        if (fail != null) throw fail;
        return needed.getAsBoolean() ? new byte[s.size] : null;
    }

    static String text(List<String> urls) throws IOException {
        texts++;
        if (text.isEmpty()) throw new IOException("ответ 403");
        return text;
    }
}

class Frames {
    static class Unfit extends IOException {}
}

class Reader {
    long frames, spent;
    volatile boolean open;
    volatile int opens;
    volatile Throwable trouble;
    volatile int troubles;

    synchronized void open() throws IOException, InterruptedException {
        opens++;
        if (troubles > 0) {
            troubles--;
            if (trouble instanceof Error) throw (Error) trouble;
            throw (IOException) trouble;
        }
        open = true;
    }

    boolean opened() {
        return open;
    }

    void close() {
        open = false;
    }
}

/** Ролик на 30 секунд: ровная картинка, ни одной надписи. Декодер разбирает rate кадров за миллисекунду. */
class Film implements Scan.Source {
    static volatile int busy, made, alive, decoding, both;
    static volatile boolean explode, slowStart, unfit;
    static volatile int rate = 60;
    static volatile long page = 4;
    static final List<String> order = Collections.synchronizedList(new ArrayList<>());
    int spots;
    long passTook;
    final int clip, all = 30 * 30;
    final BooleanSupplier allowed, decodes;
    private final int[] image = new int[40 * 71];
    private int reached;
    private boolean closed;
    String bad = "";

    Film(byte[] d, double length, long room, Reader r, int clip, BooleanSupplier allowed, BooleanSupplier decodes, boolean hardware) throws IOException {
        made++;
        this.clip = clip;
        this.allowed = allowed;
        this.decodes = decodes;
        if (unfit) throw new Frames.Unfit();
        if (slowStart) try { Thread.sleep(300); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        if (busy > 0) { busy--; throw new IOException("занят"); }
        synchronized (Film.class) { alive++; }
        order.add("открыт " + clip);
        new Thread(this::run).start();
    }

    private void run() {
        while (true) {
            synchronized (this) {
                if (closed || reached >= all) return;
            }
            if (decodes.getAsBoolean()) {
                synchronized (Film.class) { both = Math.max(both, ++decoding); }
                try { Thread.sleep(1); } catch (InterruptedException e) { return; }
                synchronized (Film.class) { decoding--; }
                synchronized (this) {
                    reached = Math.min(all, reached + rate);
                    notifyAll();
                }
            } else try { Thread.sleep(2); } catch (InterruptedException e) { return; }
        }
    }

    public double duration() {
        return 30;
    }

    String broken() {
        return bad;
    }

    synchronized boolean passed() {
        return reached >= all;
    }

    synchronized void close() {
        closed = true;
        synchronized (Film.class) { alive--; }
        order.add("закрыт " + clip);
    }

    public synchronized int reach(int least) throws Bounds.Stop {
        while (reached < Math.min(all, least)) {
            if (!allowed.getAsBoolean()) throw new Bounds.Stop(false);
            try { wait(5); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new Bounds.Stop(false); }
        }
        return reached;
    }

    public int[] at(int mark) {
        return image;
    }

    public Scan.Page read(int mark) throws Bounds.Stop {
        if (explode) throw new OutOfMemoryError();
        if (!allowed.getAsBoolean()) throw new Bounds.Stop(false);
        try { Thread.sleep(page); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        order.add(clip + "@" + mark / 30);
        return new Scan.Page(new ArrayList<>());
    }
}
