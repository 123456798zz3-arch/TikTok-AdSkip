package app.adskip;

import java.io.Closeable;
import java.io.IOException;
import java.util.concurrent.atomic.AtomicInteger;

/** Поддельный декодер. Что за ролик, написано в самом файле: см. Load.file. */
final class Frames implements Closeable {
    static class Unfit extends IOException {}

    interface Picture {
        int width();

        int height();

        byte[] rgba(byte[] to);
    }

    private static final class Blank implements Picture {
        public int width() {
            return 16;
        }

        public int height() {
            return 16;
        }

        public byte[] rgba(byte[] to) {
            return new byte[16 * 16 * 4];
        }
    }

    static final AtomicInteger alive = new AtomicInteger();
    /** Столько раз подряд видеоблок занят. */
    static volatile int busy;

    final double duration;
    final int width = 576, height = 1024;
    double at = -1;
    /** Секунда, на которой декодер ломается. */
    private final double breaks;
    /** Кадров за 4 мс. */
    private final int speed;
    private int next;
    private double from = -1;
    private boolean closed;

    Frames(byte[] data, boolean hardware) throws IOException {
        if (busy > 0) {
            busy--;
            throw new IOException("занят");
        }
        duration = data[0];
        breaks = data[1] == Load.NEVER ? Double.MAX_VALUE : data[1];
        speed = data[2];
        alive.incrementAndGet();
    }

    boolean next() throws IOException {
        while (true) {
            if (closed) throw new IllegalStateException("декодер закрыт");
            double t = next / 30.0;
            if (t >= breaks) throw new IOException("декодер не отвечает");
            if (t >= duration) return false;
            if (next++ % speed == 0) try {
                Thread.sleep(4);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            at = t;
            if (t >= from) return true;
        }
    }

    int[] load(boolean full) {
        return new int[40 * 71];
    }

    Picture packed() {
        return new Blank();
    }

    Picture shot() {
        return new Blank();
    }

    void seek(double t) {
        from = Math.max(0, t);
        next = Math.max(0, (int) (from * 30) - 30);
    }

    @Override
    public void close() {
        if (!closed) alive.decrementAndGet();
        closed = true;
    }
}
