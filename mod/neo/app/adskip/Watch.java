package app.adskip;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Очередь просмотра. Сначала у каждого нужного ролика разбирается монтаж и читаются подозрительные места, это быстро, и
 * следующий ролик успевает подготовиться до показа. Обход остальных секунд идёт потом. Загрузка, субтитры и поиск работают
 * в своих потоках и друг друга не ждут.
 */
final class Watch {
    /** Сколько роликов помним и у скольких последних храним прочитанное. */
    private static final int REMEMBER = 200, WARM = 12;
    /** Столько файлов качаем сразу: для экрана и для следующего. */
    private static final int LOADERS = 2;
    /** Столько раз пробуем просмотреть ролик, если не получается, и через сколько мс. */
    private static final int TRIES = 3;
    private static final long PAUSE = 30_000;
    /** Сколько мс держать открытым ролик, с которого ушли. */
    private static final long STAY = 30_000;
    private static final long MOST = 40L << 20, LEAST = 8L << 20;
    /** Через сколько мс без работы отпускать сети и на сколько мс сдвинуты часы. Меняет только проверка. */
    static volatile long idle = 20_000, shift;

    private final Reader reader;
    private final BooleanSupplier hidden;
    /** Списки слов и веса разбираются долго, поэтому открывает их поток просмотра. */
    private Words words;
    /** Найденное помним, чтобы не просматривать ролик второй раз. */
    private final Map<String, Clip> clips = new LinkedHashMap<String, Clip>(64, .75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Clip> old) {
            return size() > REMEMBER && !wanted.contains(old.getValue());
        }
    };
    private volatile List<Clip> wanted = Collections.emptyList();
    /** Ролик, который был на экране перед этим. К нему часто возвращаются, поэтому открытое пока не закрываем. */
    private volatile Clip past;
    private volatile long left;
    /** Телефон горячий или бережёт заряд: у следующих роликов смотрим только монтаж и подозрительные места. */
    private volatile boolean light;
    private volatile boolean off;
    /** Чей ход сейчас. stale: появилось что-то важнее, пора выбрать снова. */
    private volatile Clip turn;
    private volatile boolean stale;
    private boolean started;
    private int count, broken;
    private long bytes;
    private final List<Clip> open = new ArrayList<>(), warm = new ArrayList<>(), told = new ArrayList<>();
    /** Ролик, разбор которого ждёт отчёт. */
    private volatile Clip asked;

    Watch(Reader reader, BooleanSupplier hidden) {
        this.reader = reader;
        this.hidden = hidden;
    }

    private static long now() {
        return System.nanoTime() / 1_000_000 + shift;
    }

    synchronized Clip clip(String id) {
        return clips.get(id);
    }

    /** Есть ли просмотренный или начатый ролик. Ссылки живут недолго: если просмотр не удался, берём свежие. */
    synchronized Clip known(String id) {
        Clip c = clips.get(id);
        return c != null && c.over && c.failures > 0 && c.failures < TRIES && now() >= c.later ? null : c;
    }

    synchronized Clip add(String id, double length, List<Clip.Source> sources, boolean paid, List<String> voice) {
        Clip old = clips.get(id), c = new Clip(id, ++count, length, sources, paid, voice);
        if (old != null) c.follow(old);
        clips.put(id, c);
        return c;
    }

    /** Плеер может называть этот же ролик другим номером, например номером сообщения, в котором его прислали. */
    synchronized void alias(String id, Clip c) {
        if (id == null || id.isEmpty()) return;
        Clip old = clips.get(id);
        if (old == null || old != c && old.id.equals(c.id)) clips.put(id, c);
    }

    /** Кого просматривать, самый нужный первым. */
    synchronized void want(List<Clip> list, boolean light) {
        this.light = light;
        List<Clip> now = wanted;
        if (off || list.equals(now)) return;
        if (!now.isEmpty() && (list.isEmpty() || list.get(0) != now.get(0))) {
            past = now.get(0);
            left = now();
        }
        wanted = list;
        if (!list.isEmpty() && list.get(0).shown == 0) list.get(0).shown = Math.max(1, list.get(0).age());
        if (!started) {
            started = true;
            // Сети открываются до пяти секунд, поэтому не ждём первого файла.
            new Thread(this::warm, "adskip-open").start();
            for (int i = 0; i < LOADERS; i++) new Thread(this::load, "adskip-load-" + i).start();
            new Thread(this::listen, "adskip-voice").start();
            new Thread(this::scan, "adskip-scan").start();
        }
        hurry();
        notifyAll();
    }

    /** Ролик сейчас играет, что бы ни говорила лента. */
    synchronized void playing(Clip c) {
        List<Clip> now = wanted;
        if (off || !now.isEmpty() && now.get(0) == c) return;
        List<Clip> next = new ArrayList<>();
        next.add(c);
        for (Clip o : now) if (o != c) next.add(o);
        want(next, light);
    }

    List<Clip> wanted() {
        return wanted;
    }

    boolean off() {
        return off;
    }

    /** Начатый ролик больше не нужен, или ролик на экране ждёт разбора, а работаем над другим: пусть тот уступит. */
    private void hurry() {
        Clip first = wanted.isEmpty() ? null : wanted.get(0), now = turn;
        Scan s = first == null ? null : first.scan;
        if (now != null && !wanted.contains(now)
            || first != null && first != now && !first.over && first.data != null && (s == null || !s.rough())) stale = true;
    }

    private synchronized void rest(long ms) throws InterruptedException {
        wait(ms);
    }

    /** Разбор ролика для отчёта. Места и надписи принадлежат потоку просмотра, поэтому пишет их он, а мы ждём не дольше ms. */
    synchronized void explain(Clip c, long ms) throws InterruptedException {
        if (off || c.scan == null) return;
        asked = c;
        // Поток просмотра может ждать кадров другого ролика, пусть отвлечётся.
        stale = true;
        notifyAll();
        for (long until = System.nanoTime() / 1_000_000 + ms, left; asked == c && (left = until - System.nanoTime() / 1_000_000) > 0; ) wait(left);
        if (asked == c) asked = null;
    }

    private void explained() {
        Clip c = asked;
        if (c == null) return;
        describe(c);
        synchronized (this) {
            asked = null;
            notifyAll();
        }
    }

    /** Отчёт нужен редко. Ошибка в нём не должна мешать просмотру. */
    private static void describe(Clip c) {
        Scan s = c.scan;
        try {
            if (s != null) c.report = Report.details(s);
        } catch (RuntimeException | OutOfMemoryError e) {
            Log.error("разбор для отчёта", e);
        }
    }

    // --- Загрузка --------------------------------------------------------

    /** Самый срочный ролик без файла, который ещё никто не качает. */
    private synchronized Clip lacking() {
        int seen = 0;
        if (!hidden.getAsBoolean()) for (Clip c : wanted) {
            if (!c.lacks(now())) continue;
            if (seen++ >= LOADERS) break;
            if (c.loading) continue;
            c.loading = true;
            return c;
        }
        return null;
    }

    /** Файл всё ещё среди самых срочных. */
    private boolean urgent(Clip c) {
        int before = 0;
        if (hidden.getAsBoolean()) return false;
        for (Clip o : wanted) {
            if (o == c) return before < LOADERS;
            if (o.lacks(now())) before++;
        }
        return false;
    }

    private void load() {
        Log.background();
        while (!off) {
            Clip c = null;
            try {
                c = lacking();
                if (c == null) rest(400);
                else fetch(c);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Throwable e) {
                Log.error("загрузка", e);
                if (c != null) give(c, "файл не поместился в память");
            } finally {
                if (c != null) free(c);
            }
        }
    }

    private synchronized void free(Clip c) {
        c.loading = false;
    }

    private void fetch(Clip c) {
        if (c.source >= c.sources.size()) {
            // Виновата сеть, а не файл: такая неудача не считается, иначе после долгого обрыва ролик не взяли бы никогда.
            if (c.lost > 6) c.failures = Math.max(0, c.failures - 1);
            give(c, "нет рабочей версии файла");
            return;
        }
        try {
            byte[] data = Load.get(c.sources.get(c.source), c.lost > 0, () -> urgent(c));
            if (data == null) return;
            Log.say("ролик " + c.number + ": " + Math.round(c.length) + " с, файл " + data.length / 1024 + " КБ за " + c.age() + " мс, всего " + (total(data.length) >> 20) + " МБ");
            c.lost = 0;
            take(c, data);
        } catch (IOException e) {
            Log.say("ролик " + c.number + ": файл не скачан, " + e.getClass().getSimpleName() + " " + plain(e));
            c.source++;
            // Сеть пропала: файл ни при чём, пробуем позже и всё реже.
            boolean network = e.getClass() != IOException.class && !(e instanceof Load.TooBig);
            if (network && c.source >= c.sources.size() && c.lost++ < 6) c.source = 0;
            c.later = now() + (network ? Math.min(8000, 500L << c.lost) : 300);
        }
    }

    private synchronized long total(int more) {
        return bytes += more;
    }

    private synchronized void take(Clip c, byte[] data) {
        if (!off && wanted.contains(c)) c.data = data;
        hurry();
        notifyAll();
    }

    /** Чужие сообщения об ошибке содержат адрес. Берём только свои. */
    private static String plain(Throwable e) {
        String m = e.getMessage();
        return m != null && (e.getClass() == IOException.class || e instanceof Load.TooBig) && !m.contains("/") ? m : "";
    }

    // --- Субтитры --------------------------------------------------------

    private synchronized Clip silent() {
        if (!hidden.getAsBoolean()) for (Clip c : wanted) if (!c.asked && !c.over && !c.voice.isEmpty()) {
            c.asked = true;
            return c;
        }
        return null;
    }

    /** Речь помогает решить, но ждать её никто не должен. */
    private void listen() {
        Log.background();
        while (!off) {
            try {
                Clip c = silent();
                if (c == null) {
                    rest(400);
                    continue;
                }
                List<Speech.Cue> cues = Speech.parse(Load.text(c.voice));
                if (!cues.isEmpty()) c.speech = new Speech(cues, Verdict.ready().voice);
                Log.say("ролик " + c.number + ": фраз " + cues.size() + " через " + c.age() + " мс");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            } catch (Throwable e) {
                Log.say("субтитры не скачаны, " + e.getClass().getSimpleName() + " " + plain(e));
            }
        }
    }

    // --- Просмотр --------------------------------------------------------

    private void warm() {
        try {
            long since = System.nanoTime();
            reader.open();
            Log.say("сети открыты за " + (System.nanoTime() - since) / 1_000_000 + " мс");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable e) {
            // Поток просмотра попробует сам.
            Log.error("сети не открылись", e);
        }
    }

    /** Кому сейчас работать. */
    private Clip pick() {
        if (hidden.getAsBoolean()) return null;
        List<Clip> now = wanted;
        long time = now();
        for (int i = 0; i < now.size(); i++) {
            Clip c = now.get(i);
            if (ready(c, time) && (c.scan == null || !c.scan.rough() || i == 0 && c.scan.pressing(c.player.position(), Scan.MARGIN))) return c;
        }
        for (int i = 0; i < now.size(); i++) if (ready(now.get(i), time) && (i == 0 || !light)) return now.get(i);
        return null;
    }

    private static boolean ready(Clip c, long time) {
        return !c.over && c.data != null && time >= c.later;
    }

    /**
     * Работаем над этим роликом, а более нужный ждёт: его файл пришёл позже, видеоблок освободился или ролику на экране
     * вот-вот понадобятся непрочитанные секунды. Спрашивает только поток просмотра.
     */
    private boolean pressed(Clip c) {
        List<Clip> now = wanted;
        long time = now();
        for (int i = 0; i < now.size() && now.get(i) != c; i++) {
            Clip o = now.get(i);
            if (ready(o, time) && (o.scan == null || !o.scan.rough() || i == 0 && o.scan.pressing(o.player.position(), Scan.MARGIN / 2))) return true;
        }
        return false;
    }

    /** Декодирует всегда один ролик: самый нужный из тех, у кого разобраны не все кадры. Чтение другого ролика этому не мешает. */
    private boolean decodes(Clip c) {
        if (hidden.getAsBoolean()) return false;
        long time = now();
        for (Clip o : wanted) {
            if (o == c) return true;
            Film f = o.film;
            Scan s = o.scan;
            // Разобранный, но закрытый ролик декодера не ждёт.
            if (ready(o, time) && (f == null ? s == null || !s.rough() : !f.passed())) return false;
        }
        return false;
    }

    /** Пока у этого ролика идёт только чтение, следующий может начать декодироваться. */
    private void overlap(Clip c) {
        long time = now();
        if (c.film == null || !c.film.passed()) return;
        for (Clip o : wanted) if (o != c && ready(o, time) && (o.scan == null || !o.scan.rough())) {
            if (o.film == null) start(o);
            if (o.film != null && !o.film.passed()) return;
        }
    }

    private void scan() {
        Log.background();
        long quiet = 0;
        while (!off) {
            Clip c = null;
            try {
                tidy(quiet);
                // Сначала сбрасываем: просьба, которая придёт позже, поднимет признак снова.
                stale = false;
                explained();
                turn = c = pick();
                if (c == null) {
                    rest(200);
                    quiet += 200;
                    if (quiet >= idle && reader.opened()) reader.close();
                    continue;
                }
                quiet = 0;
                if (!open() || c.film == null && !start(c)) continue;
                List<Clip> now = wanted;
                boolean first = !now.isEmpty() && now.get(0) == c;
                boolean more = c.scan.step(first ? c.player.position() + .15 : 0);
                if (c.rough == 0 && c.scan.rough()) c.rough = c.age();
                if (c.first == 0 && !c.scan.found().isEmpty()) c.first = c.age();
                if (more) overlap(c);
                else finish(c);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Throwable e) {
                // Беда одного ролика не выключает остальные.
                Log.error(c == null ? "просмотр" : "ролик " + c.number, e);
                if (c != null) {
                    close(c);
                    c.found = c.segments();
                    c.scan = null;
                    fail(c);
                }
            }
        }
        for (Clip c : new ArrayList<>(open)) close(c);
        if (reader.opened()) reader.close();
    }

    /** Отпускает память тех, кто больше не нужен. Прочитанное у последних роликов остаётся: к ним возвращаются. */
    private void tidy(long quiet) {
        List<Clip> now = wanted;
        boolean gone = hidden.getAsBoolean() && quiet >= idle;
        if (now() - left > STAY) past = null;
        for (Clip c : new ArrayList<>(open)) if (gone || !now.contains(c) && c != past) close(c);
        while (told.size() > WARM) told.remove(0).report = "";
        while (warm.size() > WARM) {
            Clip c = warm.remove(0);
            if (now.contains(c) || c.scan == null) continue;
            c.found = c.segments();
            c.scan = null;
        }
        synchronized (this) {
            for (Clip c : clips.values()) if (c.data != null && c.film == null && (gone || c.over || !now.contains(c) && c != past)) c.data = null;
        }
    }

    /** Сети. Одна неудача мод не выключает: пробуем снова всё реже. */
    private boolean open() throws InterruptedException {
        if (reader.opened()) return true;
        try {
            reader.open();
            broken = 0;
            return true;
        } catch (Exception | LinkageError | OutOfMemoryError e) {
            if (e instanceof InterruptedException) throw (InterruptedException) e;
            Log.error("сети не открылись", e);
            if (++broken >= 3 && e instanceof LinkageError) off = true;
            else rest(Math.min(15_000, 2000L * broken * broken));
            return false;
        }
    }

    private boolean start(Clip c) {
        try {
            Runtime r = Runtime.getRuntime();
            long free = r.maxMemory() - r.totalMemory() + r.freeMemory();
            c.film = new Film(c.data, c.length, Math.max(LEAST, Math.min(MOST, free / 4)), reader, c.number,
                () -> turn == c && !stale && !hidden.getAsBoolean() && !pressed(c), () -> decodes(c), c.tries < 2);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            Log.error("ролик " + c.number + " не открылся", e);
            // Файл с такой картинкой телефон не откроет никогда. Но видеоблок мог быть и просто занят: пробуем позже,
            // напоследок программным декодером.
            if (!(e instanceof Frames.Unfit) && ++c.tries < 3) c.later = now() + 1500;
            else {
                c.tries = 0;
                next(c);
            }
            return false;
        }
        if (c.begun == 0) c.begun = c.age();
        open.add(c);
        warm.remove(c);
        warm.add(c);
        if (words == null) words = new Words();
        if (c.scan == null) c.scan = new Scan(words, Verdict.ready(), c.film, () -> c.speech, c.paid);
        else c.scan.resume(c.film);
        return true;
    }

    /** Эта версия файла не подошла. */
    private void next(Clip c) {
        c.found = c.segments();
        c.data = null;
        c.scan = null;
        if (++c.source >= c.sources.size()) give(c, "ни одна версия не открылась");
    }

    /** Просмотр не удался. Через полминуты попробуем снова, но не больше трёх раз. */
    private void give(Clip c, String why) {
        Log.say("ролик " + c.number + ": " + why);
        fail(c);
    }

    private void fail(Clip c) {
        c.failures++;
        c.later = now() + PAUSE;
        c.over = true;
        c.data = null;
    }

    private void finish(Clip c) {
        String bad = c.film.broken(), failed = c.scan.failed();
        List<Bounds.Seg> found = c.segments();
        StringBuilder text = new StringBuilder("ролик " + c.number + ": " + Math.round(c.film.duration()) + " с, на экране через " + c.shown + " мс, начат " + c.begun
            + ", монтаж " + c.rough + ", всё " + c.age() + ", вставок " + found.size() + (c.first > 0 ? ", первая через " + c.first : ""));
        for (Bounds.Seg s : found) text.append(String.format(java.util.Locale.ROOT, " [%.2f-%.2f %.1f]", s.start, s.end, s.score));
        text.append(", страниц ").append(c.scan.samples().size()).append(", кадры за ").append(c.film.passTook).append(" мс");
        if (c.film.spots > 0) text.append(", отдельных кадров ").append(c.film.spots);
        synchronized (reader) {
            // В среднем на кадр с прошлого ролика.
            if (reader.frames > 0) text.append(", чтение ").append(reader.spent / reader.frames / 1_000_000).append(" мс");
            reader.spent = reader.frames = 0;
        }
        boolean fail = !failed.isEmpty() || !bad.isEmpty();
        if (fail) text.append(", сбой ").append(failed).append(' ').append(bad);
        Log.say(text.toString());
        c.took = c.age();
        describe(c);
        told.remove(c);
        told.add(c);
        close(c);
        // Просмотр оборвался на середине: найденное остаётся, а остальное досмотрим по другой версии файла или позже.
        if (fail && c.source + 1 < c.sources.size()) {
            next(c);
            return;
        }
        c.found = found;
        c.scan = null;
        if (fail) fail(c);
        else {
            c.failures = 0;
            c.over = true;
        }
    }

    private void close(Clip c) {
        open.remove(c);
        if (c.scan != null) c.scan.rest();
        if (c.film != null) c.film.close();
        c.film = null;
        c.data = null;
    }
}
