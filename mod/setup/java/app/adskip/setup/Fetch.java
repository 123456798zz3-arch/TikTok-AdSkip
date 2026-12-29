package app.adskip.setup;

import android.util.Log;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import java.util.function.LongConsumer;

/**
 * Докачивает нужные куски оригинала. Каждый сначала сверяется с отпечатком и только потом пишется в файл, поэтому после обрыва
 * или перезапуска качается лишь недостающее, а подменённый файл не пройдёт. Куски лежат на своих местах, между ними пустота.
 * Экран смотрит на lost, idle и stop: по ним видно, что со связью.
 */
final class Fetch {
    /** Файл не тот: пробовать снова нет смысла. */
    static final class Wrong extends IOException {
        Wrong(String text) {
            super(text);
        }
    }

    /** Человек нажал «Остановить». */
    static final class Stopped extends IOException {
    }

    /** Не записалось на телефон. Связь тут ни при чём, ждать нечего. */
    static final class Disk extends IOException {
        Disk(IOException e) {
            super(e);
        }
    }

    /** Сервер ответил отказом. */
    static final class Refused extends IOException {
        private final int code;

        Refused(int code) {
            super("сервер ответил " + code);
            this.code = code;
        }

        /** Просить снова бесполезно. */
        boolean forever() {
            return code >= 400 && code < 500 && code != 408 && code != 429;
        }

        /** Файла на сервере больше нет, или его не отдают кусками. Остальные отказы бывают из-за страны и проходят с VPN. */
        boolean gone() {
            return code == 404 || code == 410 || code == 416;
        }
    }

    /** Сколько неудач подряд терпеть: около минуты, если отказ приходит сразу, и минут пять, если сайт просто молчит. */
    private static final int TRIES = 8;
    /** Первая пауза после неудачи, дальше они удваиваются. И сколько всего ждать ответа. Проверка на ПК их сокращает. */
    static long pause = 1000, patience = 30_000;
    /** Сколько пауз ждать, пока появится интернет: это час. */
    private static final int HOUR = 3600;

    /** Человек нажал «Остановить». */
    volatile boolean stop;
    /** Сколько раз подряд связь уже рвалась. */
    volatile int lost;
    /** Интернета нет совсем, ждём его. */
    volatile boolean idle;
    private final Recipe recipe;
    private final FileChannel file;
    private final LongConsumer progress;
    private final BooleanSupplier online;
    private final boolean[] have;
    private final byte[] block;
    private final MessageDigest sha;
    private long done;
    /** Запрос отправлен, а ответа ещё нет. */
    private volatile boolean waiting;

    /** progress: сколько байтов уже на месте. online: есть ли сейчас сеть. */
    Fetch(Recipe recipe, FileChannel file, LongConsumer progress, BooleanSupplier online) throws IOException {
        this.recipe = recipe;
        this.file = file;
        this.progress = progress;
        this.online = online;
        have = new boolean[recipe.chunks.size()];
        int most = 0;
        for (Recipe.Chunk c : recipe.chunks) most = Math.max(most, c.size);
        block = new byte[most];
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    /** Что осталось на диске с прошлого раза. */
    private void check() throws IOException {
        for (int i = 0; i < have.length; i++) {
            Recipe.Chunk c = recipe.chunks.get(i);
            ByteBuffer b = ByteBuffer.wrap(block, 0, c.size);
            for (long p = c.at; b.hasRemaining(); ) {
                int n = file.read(b, p);
                if (n < 0) break;
                p += n;
            }
            if (!b.hasRemaining() && right(c)) {
                have[i] = true;
                done += c.size;
            }
            halt();
        }
        progress.accept(done);
    }

    private boolean right(Recipe.Chunk c) {
        sha.update(block, 0, c.size);
        return Arrays.equals(sha.digest(), c.sha);
    }

    private void halt() throws Stopped {
        if (stop) throw new Stopped();
    }

    /**
     * Сторож соединения. Само оно отпускает не скоро: чтение ждёт полминуты, а если сайт молчит, Android перебирает больше десятка
     * его адресов, каждый со своим ожиданием. Рвём не один раз: после переадресации внутри того же вызова открывается новое соединение.
     */
    private Thread guard(HttpURLConnection c) {
        long end = System.nanoTime() + patience * 1_000_000;
        Thread t = new Thread(() -> {
            try {
                for (;; Thread.sleep(100)) if (stop || waiting && System.nanoTime() > end) c.disconnect();
            } catch (InterruptedException e) {
                // Соединение больше не нужно, и сторож тоже.
            }
        }, "guard");
        t.start();
        return t;
    }

    void run() throws IOException {
        check();
        // good: адрес, который отвечал последним, с него и начинаем.
        int wrong = 0, refused = 0, good = 0;
        for (int from = 0; from < have.length; ) {
            if (have[from]) {
                from++;
                continue;
            }
            int to = from + 1;
            while (to < have.length && !have[to] && recipe.chunks.get(to).at == recipe.chunks.get(to - 1).at + recipe.chunks.get(to - 1).size) to++;
            int link = (good + lost + wrong + refused) % recipe.links.size();
            HttpURLConnection c = (HttpURLConnection) new URL(recipe.links.get(link)).openConnection();
            Thread guard = guard(c);
            try {
                ask(c, recipe.chunks.get(from).at, recipe.chunks.get(to - 1));
                try (InputStream in = c.getInputStream()) {
                    for (; from < to; from++) {
                        if (!take(in, from)) throw new Wrong("на сервере другой файл");
                        good = link;
                        lost = refused = wrong = 0;
                    }
                }
            } catch (Stopped | Disk e) {
                throw e;
            } catch (Wrong e) {
                // Может быть, на другом адресе файл верный.
                if (++wrong > recipe.links.size()) throw e;
            } catch (IOException e) {
                halt();
                Log.w(Install.TAG, "обрыв загрузки: " + e);
                if (!online.getAsBoolean()) {
                    await();
                    continue;
                }
                if (e instanceof Refused && ((Refused) e).forever() ? ++refused > recipe.links.size() : ++lost > TRIES) throw e;
                rest(Math.min(pause << lost, 15 * pause));
            } finally {
                guard.interrupt();
                c.disconnect();
            }
        }
    }

    /** Метро, лифт, роутер перезагружается: это не неудача, интернет вернётся. */
    private void await() throws IOException {
        idle = true;
        for (int i = 0; !online.getAsBoolean(); i++) {
            if (i == HOUR) throw new IOException("интернет так и не появился");
            rest(pause);
        }
        idle = false;
    }

    /** То же из файла, который человек скачал сам. */
    void take(InputStream in) throws IOException {
        long at = 0;
        for (int i = 0; i < have.length; i++) {
            Recipe.Chunk c = recipe.chunks.get(i);
            try {
                for (long left = c.at - at, n; left > 0; left -= n) {
                    halt();
                    if ((n = in.read(block, 0, (int) Math.min(left, block.length))) < 0) throw new EOFException();
                }
                if (!take(in, i)) throw new Wrong("выбран другой файл");
            } catch (EOFException e) {
                throw new Wrong("выбранный файл короче нужного");
            }
            at = c.at + c.size;
        }
    }

    /** Читает кусок и кладёт на место. false: отпечаток не сошёлся. */
    private boolean take(InputStream in, int i) throws IOException {
        Recipe.Chunk c = recipe.chunks.get(i);
        for (int got = 0; got < c.size; ) {
            int n = in.read(block, got, c.size - got);
            if (n < 0) throw new EOFException("сервер закрыл соединение");
            got += n;
            progress.accept(done + got);
            halt();
        }
        if (!right(c)) return false;
        ByteBuffer b = ByteBuffer.wrap(block, 0, c.size);
        try {
            for (long p = c.at; b.hasRemaining(); ) p += file.write(b, p);
        } catch (IOException e) {
            throw new Disk(e);
        }
        have[i] = true;
        done += c.size;
        return true;
    }

    /** Просит байты с from до конца куска last и проверяет, что сервер отдаёт именно их. */
    private void ask(HttpURLConnection c, long from, Recipe.Chunk last) throws IOException {
        long to = last.at + last.size - 1;
        c.setConnectTimeout(8_000);
        c.setReadTimeout(30_000);
        c.setUseCaches(false);
        c.setRequestProperty("User-Agent", "TikTokAdSkipSetup/1");
        c.setRequestProperty("Accept-Encoding", "identity");
        c.setRequestProperty("Range", "bytes=" + from + "-" + to);
        waiting = true;
        int code = c.getResponseCode();
        waiting = false;
        if (code == HttpURLConnection.HTTP_PARTIAL) {
            String range = c.getHeaderField("Content-Range");
            if (!("bytes " + from + "-" + to + "/" + recipe.whole).equals(range)) throw new Wrong("на сервере файл другого размера: " + range);
            return;
        }
        // 200 вместо 206: сервер не отдаёт файл кусками, читать его с начала каждый раз нельзя.
        throw new Refused(code == HttpURLConnection.HTTP_OK ? 416 : code);
    }

    private void rest(long time) throws IOException {
        for (; time > 0; time -= 200) {
            halt();
            try {
                Thread.sleep(Math.min(time, 200));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new Stopped();
            }
        }
    }
}
