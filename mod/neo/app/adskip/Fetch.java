package app.adskip;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Качает файл целиком. Связь оборвалась: продолжает с того же места, а если сервер так не умеет, начинает заново. */
final class Fetch {
    /** Открывает соединение, но ещё ничего не просит. */
    interface Door {
        HttpURLConnection open(String url, int wait, int silence) throws IOException;
    }

    /** all меньше нуля: размер неизвестен. */
    interface Meter {
        void at(long done, long all);
    }

    /** Все адреса отказали: ссылка устарела или файла больше нет. Повторять незачем. */
    static final class Refused extends IOException {
        Refused(int code) {
            super("отказ " + code);
        }
    }

    /** Связь подвела, и повторы не помогли. */
    static final class Lost extends IOException {
        Lost(IOException why) {
            super("связь подвела", why);
        }
    }

    /** Файл не записался на телефон. */
    static final class Unwritten extends IOException {
        Unwritten(IOException why) {
            super("файл не записался", why);
        }
    }

    private static final int WAIT = 8000, SILENCE = 12_000;
    /** Сколько попыток подряд могут не дать ничего нового и сколько их может быть всего. */
    private static final int IDLE = 4, MANY = 40;
    private final Door door;
    /** Пауза после первой пустой попытки, в мс. С каждой следующей она вдвое больше. */
    private final long rest;

    Fetch(Door door, long rest) {
        this.door = door;
        this.rest = rest;
    }

    /** По всем адресам лежит один и тот же файл. Ответ: сколько в нём байт, или минус один, если отменили. */
    long file(List<String> urls, File to, Meter meter, BooleanSupplier needed) throws IOException {
        List<String> alive = new ArrayList<>(urls);
        IOException last = new IOException("нет адреса");
        long done = 0, all = -1;
        byte[] part = new byte[1 << 16];
        try (RandomAccessFile out = blank(to)) {
            for (int i = 0, idle = 0; !alive.isEmpty() && idle < IDLE && i < MANY; i++) {
                if (idle > 0 && !pause(rest << (idle - 1), needed)) return -1;
                if (!needed.getAsBoolean()) return -1;
                String url = alive.get(i % alive.size());
                long before = done;
                HttpURLConnection link = null;
                try {
                    link = door.open(url, WAIT, SILENCE);
                    // Иначе Android сам попросит сжатый ответ и скроет размер файла.
                    link.setRequestProperty("Accept-Encoding", "identity");
                    if (done > 0) link.setRequestProperty("Range", "bytes=" + done + "-");
                    int code = link.getResponseCode();
                    if (code >= 400 && code < 500 && code != 408 && code != 416 && code != 429) {
                        alive.remove(url);
                        throw new Refused(code);
                    }
                    if (code == 200) {
                        done = 0;
                        all = link.getContentLengthLong();
                    } else if (code != 206 || done == 0 || !follows(link.getHeaderField("Content-Range"), done, all)) {
                        // Продолжение не от того места: собранному верить нельзя.
                        if (code == 206 || code == 416) done = 0;
                        throw new IOException("ответ " + code);
                    }
                    try (InputStream in = link.getInputStream()) {
                        for (int n; (n = in.read(part)) > 0; ) {
                            write(out, done, part, n);
                            done += n;
                            meter.at(done, all);
                            if (!needed.getAsBoolean()) return -1;
                        }
                    }
                    if (all >= 0 ? done != all : done == 0) throw new IOException("файл оборвался");
                    trim(out, done);
                    return done;
                } catch (Unwritten e) {
                    throw e;
                } catch (IOException e) {
                    last = e;
                } finally {
                    if (link != null) link.disconnect();
                }
                idle = done > before ? 0 : idle + 1;
            }
        }
        throw last instanceof Refused ? last : new Lost(last);
    }

    /** Ответ сервера продолжает файл ровно с байта from, и файл всё той же длины. */
    private static boolean follows(String range, long from, long all) {
        return range != null && range.replace(" ", "").startsWith("bytes" + from + "-") && (all < 0 || range.endsWith("/" + all));
    }

    /** Ответ: ещё нужно. */
    private static boolean pause(long ms, BooleanSupplier needed) {
        try {
            for (long left = ms; left > 0; left -= 100) {
                if (!needed.getAsBoolean()) return false;
                Thread.sleep(Math.min(100, left));
            }
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static RandomAccessFile blank(File to) throws Unwritten {
        try {
            RandomAccessFile out = new RandomAccessFile(to, "rw");
            out.setLength(0);
            return out;
        } catch (IOException e) {
            throw new Unwritten(e);
        }
    }

    private static void write(RandomAccessFile out, long at, byte[] part, int n) throws Unwritten {
        try {
            out.seek(at);
            out.write(part, 0, n);
        } catch (IOException e) {
            throw new Unwritten(e);
        }
    }

    /** Прошлая попытка могла записать больше. */
    private static void trim(RandomAccessFile out, long size) throws Unwritten {
        try {
            out.setLength(size);
        } catch (IOException e) {
            throw new Unwritten(e);
        }
    }

    /** Память телефона кончилась. Android говорит об этом только словами. */
    static boolean full(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) if (t.getMessage() != null && (t.getMessage().contains("ENOSPC") || t.getMessage().contains("No space left"))) return true;
        return false;
    }
}
