package app.adskip;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Скачанный ролик, который просматривается наперёд. Один поток декодирует его подряд, уменьшает каждый кадр для монтажа и
 * откладывает сжатыми кадры, на которых может понадобиться текст. Чтение начинается, только когда Scan попросит страницу.
 */
final class Film implements Scan.Source {
    /** Сколько отложенных кадров держать. В ролике не длиннее SHORT помещаются все, по два на секунду. */
    private static final int SPARE = 230;
    private static final double SHORT = SPARE / 2 - 1;
    private static final long PATIENCE = 20_000;
    /** Очередь чтения: этого кадра уже ждут, этот попросят следующим. */
    private static final long NOW = -2, SOON = -1;

    private byte[] data;
    private final Reader reader;
    private final int clip;
    /** Можно ли сейчас читать и можно ли декодировать: пока один ролик читается, следующий готовит кадры. */
    private final BooleanSupplier allowed, decodes;
    private final boolean hardware;
    private final double duration;
    /** Уменьшенная картинка каждого кадра. В длинном ролике соседние кадры делят одну. */
    private final int[][] small;
    private final int every;
    private final Map<Integer, Reader.Task> pages = new HashMap<>();
    private final Map<Integer, Frames.Picture> spare = new HashMap<>();
    private Frames pass, spot;
    /** Все кадры до этого номера уже разобраны. */
    private int reached;
    /** Декодер споткнулся в самом конце: с этого номера стоит последний удачный кадр, а настоящих нет. */
    private int whole = Integer.MAX_VALUE;
    private boolean passed, closed;
    private String broken = "";
    int spots;
    /** Для журнала: сколько мс занял просмотр подряд и отдельные кадры. */
    volatile long passTook, spotsTook;
    private final long since = System.nanoTime();

    /** length: длина по данным ленты в секундах. Нужна, если в самом файле её нет. room: сколько памяти можно занять. */
    Film(byte[] data, double length, long room, Reader reader, int clip, BooleanSupplier allowed, BooleanSupplier decodes, boolean hardware) throws IOException {
        this.data = data;
        this.reader = reader;
        this.clip = clip;
        this.allowed = allowed;
        this.decodes = decodes;
        this.hardware = hardware;
        pass = new Frames(data, hardware);
        duration = pass.duration > 0 ? pass.duration : length;
        small = new int[(int) Math.max(1, Math.ceil(duration * 30) + 2)][];
        every = (int) Math.max(1, Math.ceil(small.length * (Tiny.WIDE * Tiny.high(pass.width, pass.height) * 4.0 + 16) / room));
        new Thread(this::run, "adskip-film").start();
    }

    static int mark(double t) {
        return (int) Math.floor(t * 30 + .01);
    }

    private static double middle(int mark) {
        return (mark + .5) / 30;
    }

    @Override
    public double duration() {
        return duration;
    }

    // --- Просмотр подряд -------------------------------------------------

    /** Кадры, на которых могут попросить текст: середина каждой секунды, последний кадр, а в коротком ролике ещё и начало секунды. */
    private boolean page(int mark) {
        return mark % 30 == 15 || mark == mark(duration - Scan.CLOSE) || mark == mark(Math.min(.5, duration / 2)) || mark % 30 == 0 && mark > 0 && duration <= SHORT;
    }

    private void run() {
        Log.background();
        int[] image = null;
        int next = 0;
        Map<Integer, Frames.Picture> shots = new HashMap<>();
        try {
            double gap = 1 / 30.0, last = -1;
            while (hold() && pass.next()) {
                double t = pass.at;
                if (last >= 0 && t > last) gap = Math.min(.1, gap * .7 + (t - last) * .3);
                last = t;
                if (image != null && middle(next) < t) next = put(next, t, image, shots);
                // До середины нужной доли выйдет ещё один кадр: на экране тогда будет он.
                if (image != null && t + gap * .95 < middle(next)) continue;
                boolean need = image == null, full = false;
                for (int m = next; m < small.length && middle(m) < t + gap * 1.2; m++) {
                    full |= page(m);
                    need |= m % every == 0;
                }
                if (!need && !full) continue;
                image = pass.load(full);
                if (full) for (int m = next; m < small.length && middle(m) < t + gap * 1.2; m++) if (page(m)) shots.put(m, pass.packed());
            }
            if (image != null) put(next, duration + 1, image, shots);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            Log.error("просмотр ролика", e);
            // Споткнулся в самом конце: ради одной секунды качать другой файл незачем, пусть до конца стоит последний кадр.
            if (image != null && middle(next) > duration - 1.5) {
                synchronized (this) {
                    whole = next;
                }
                put(next, duration + 1, image, shots);
            } else synchronized (this) {
                broken = e.getClass().getSimpleName();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        synchronized (this) {
            passed = true;
            passTook = (System.nanoTime() - since) / 1_000_000;
            pass.close();
            pass = null;
            notifyAll();
        }
    }

    /** Ждёт, пока ролику снова можно работать. false: ролик закрыт. */
    private synchronized boolean hold() throws InterruptedException {
        while (!closed && !decodes.getAsBoolean()) wait(30);
        return !closed;
    }

    private synchronized int put(int next, double until, int[] image, Map<Integer, Frames.Picture> shots) {
        for (; next < small.length && middle(next) < until; next++) {
            small[next] = image;
            Frames.Picture shot = shots.remove(next);
            if (shot != null) keep(next, shot);
        }
        reached = next;
        notifyAll();
        return next;
    }

    /** Откладывает сжатый кадр. Если их накопилось много, забывает самый далёкий: его можно достать снова. */
    private void keep(int mark, Frames.Picture shot) {
        spare.put(mark, shot);
        if (spare.size() <= SPARE) return;
        int far = mark;
        for (int m : spare.keySet()) if (Math.abs(m - mark) > Math.abs(far - mark)) far = m;
        spare.remove(far);
    }

    private void ask(int mark, Frames.Picture shot, long order) {
        Reader.Task task = new Reader.Task(shot, clip, order);
        pages.put(mark, task);
        reader.add(task);
    }

    // --- Ответы для Scan -------------------------------------------------

    private void turn() throws Bounds.Stop {
        if (closed || !allowed.getAsBoolean()) throw new Bounds.Stop(false);
    }

    @Override
    public synchronized int reach(int least) throws Bounds.Stop {
        long until = System.currentTimeMillis() + PATIENCE;
        int was = reached;
        try {
            while (true) {
                turn();
                if (passed || reached >= least) return reached;
                if (reached > was) {
                    was = reached;
                    until = System.currentTimeMillis() + PATIENCE;
                } else if (System.currentTimeMillis() > until) throw new Bounds.Stop(true);
                wait(100);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Bounds.Stop(false);
        }
    }

    @Override
    public synchronized int[] at(int mark) {
        return small[Math.max(0, Math.min(reached - 1, mark))];
    }

    @Override
    public Scan.Page read(int mark) throws Bounds.Stop {
        if (mark < 0 || mark >= small.length) return null;
        Reader.Task task;
        synchronized (this) {
            if (mark >= whole) return null;
            task = pages.get(mark);
            if (task == null) {
                Frames.Picture shot = spare.remove(mark);
                if (shot != null) ask(mark, shot, NOW);
                task = pages.get(mark);
            } else reader.first(task, NOW);
        }
        if (task == null) {
            Frames.Picture shot = fetch(mark);
            if (shot == null) return null;
            synchronized (this) {
                ask(mark, shot, NOW);
                task = pages.get(mark);
            }
        }
        long until = System.currentTimeMillis() + PATIENCE;
        try {
            while (!task.await(100)) {
                turn();
                if (System.currentTimeMillis() > until) throw new Bounds.Stop(true);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Bounds.Stop(false);
        }
        List<Bounds.Line> lines = task.lines();
        synchronized (this) {
            pages.remove(mark);
            if (lines != null) return new Scan.Page(lines);
            // Кадр ещё понадобится: не прочитался или чтение закрыли на время.
            Frames.Picture shot = task.shot();
            if (shot != null) spare.put(mark, shot);
            throw new Bounds.Stop(true);
        }
    }

    @Override
    public synchronized void soon(int mark) {
        if (closed || pages.containsKey(mark)) return;
        Frames.Picture shot = spare.remove(mark);
        if (shot != null) ask(mark, shot, SOON);
    }

    /** Достаёт один кадр вторым декодером: тот, что стоит на экране в середине доли mark. */
    private Frames.Picture fetch(int mark) throws Bounds.Stop {
        turn();
        long begun = System.nanoTime();
        try {
            if (spot == null) spot = new Frames(data, hardware);
            spots++;
            // Кадр держится до следующего. Начинаем раньше, чтобы не пропустить тот, что уже на экране.
            spot.seek(middle(mark) - .12);
            Frames.Picture out = null;
            while (spot.next() && (out == null || spot.at <= middle(mark))) {
                turn();
                spot.load(true);
                out = spot.shot();
            }
            return out;
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            Log.error("отдельный кадр", e);
            if (spot != null) spot.close();
            spot = null;
            throw new Bounds.Stop(true);
        } finally {
            spotsTook += (System.nanoTime() - begun) / 1_000_000;
        }
    }

    synchronized String broken() {
        return broken;
    }

    /** Все кадры разобраны, декодер свободен. */
    synchronized boolean passed() {
        return passed;
    }

    /** Вызывает тот же поток, что и Scan. */
    void close() {
        synchronized (this) {
            closed = true;
            pages.clear();
            spare.clear();
            notifyAll();
        }
        reader.forget(clip);
        if (spot != null) spot.close();
        spot = null;
        // Прочитанное у последних роликов помним, а вместе с ним и этот объект. Сам файл больше не нужен.
        data = null;
        java.util.Arrays.fill(small, null);
    }
}
