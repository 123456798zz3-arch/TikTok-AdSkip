package app.adskip;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Весь поиск на записях роликов, как на телефоне: монтаж, чтение, решение.
 * R ключ найденное; S ключ длина страниц-до-первого-вывода страниц-всего мс; P ключ начало конец балл ранний вид приметы: все места (-Dplaces=1).
 * -Dlive=место: ролик открыт с этой секунды, часы идут: L ключ когда:всё-найденное-к-этому-времени, и так при каждой перемене.
 * -Dload, -Dspeed, -Dpage: через сколько секунд пришёл файл, во сколько раз быстрее ролика идут кадры, сколько секунд читается страница.
 * -Dstop=доля -Dseed=N: столько чтений прерывает другой ролик, как при листании.
 * -Dblank=1: мод не знает ни одного названия. -Dtrain=1 вместе с -Dplaces=1: приметы для обучения весов.
 */
public class Run {
    static String read(String p) throws IOException { return new String(Files.readAllBytes(Paths.get(p)), StandardCharsets.UTF_8); }

    /** Разбор какого-то ролика упал. Без этого он просто пропал бы из итога, и никто бы не заметил. */
    static volatile boolean broken;

    static final class Tape implements Scan.Source {
        final Off.Case c;
        final int[][] film;
        final Map<Integer, List<Bounds.Line>> pages = new HashMap<>();
        int asked;
        final double stop = Double.parseDouble(System.getProperty("stop", "0"));
        final Random chance;
        boolean stopped;
        double clock, speed = 1e9, page;
        /** Перед каждым ожиданием: то, что уже найдено, зритель получает сразу. */
        Runnable each = () -> {};

        Tape(Off.Case c, int every) {
            this.c = c;
            chance = new Random(Long.getLong("seed", 1) * 31 + c.key.hashCode());
            film = new int[Math.max(1, (int) (c.d * 30))][];
            int last = -1;
            for (int k = 0; k < film.length; k++) {
                int i = c.index((k - k % every + .5) / 30);
                film[k] = i == last ? film[k - 1] : Montage.pack(c.picture(i));
                last = i;
            }
        }

        public double duration() { return c.d; }
        public int reach(int least) {
            each.run();
            clock = Math.max(clock, Math.min(least, film.length) / speed);
            return (int) Math.min(film.length, Math.max(least, clock * speed));
        }
        public int[] at(int mark) { return film[mark]; }
        public Scan.Page read(int mark) throws Bounds.Stop {
            // Два раза подряд не прерываем: следующий шаг всегда хоть что-то читает.
            stopped = !stopped && chance.nextDouble() < stop;
            if (stopped) throw new Bounds.Stop(false);
            each.run();
            asked++;
            clock += page;
            return new Scan.Page(c.lists.get(c.ids[c.index((mark + .5) / 30)]));
        }
    }

    public static void main(String[] a) throws Exception {
        Verdict verdict = Verdict.ready();
        boolean all = System.getProperty("places") != null;
        String live = System.getProperty("live"), only = System.getProperty("only");
        int every = Integer.getInteger("every", 1);
        Arrays.asList(a).parallelStream().forEach(f -> {
            try (DataInputStream in = Off.open(Paths.get(f))) {
                DataInputStream d = new DataInputStream(new ByteArrayInputStream(in.readAllBytes()));
                while (d.available() > 0) {
                    Off.Case c = new Off.Case(d);
                    if (!c.key.matches("[a-z0-9\\-]+") || only != null && !Arrays.asList(only.split(",")).contains(c.key)) continue;
                    c.load();
                    StringBuilder o = new StringBuilder();
                    Path told = Paths.get(c.base + ".vtt");
                    Speech speech = Files.exists(told) ? new Speech(Speech.parse(read(told.toString())), verdict.voice) : Speech.NONE;
                    boolean paid = Files.exists(Paths.get(c.base + ".paid"));
                    Tape tape = new Tape(c, every);
                    if (live != null) {
                        tape.clock = Double.parseDouble(System.getProperty("load", "1"));
                        tape.speed = 30 * Double.parseDouble(System.getProperty("speed", "9"));
                        tape.page = Double.parseDouble(System.getProperty("page", ".17"));
                    }
                    long begun = System.nanoTime();
                    boolean train = System.getProperty("train") != null;
                    // Для обучения слова проверяют каждую страницу сами, даже там, где уже видно монтаж.
                    Words words = new Words();
                    // Проверка на рекламе, названия которой мод никогда не видел.
                    if (System.getProperty("blank") != null) {
                        java.lang.reflect.Field list = Words.class.getDeclaredField("brands");
                        list.setAccessible(true);
                        ((List<?>) list.get(words)).clear();
                    }
                    Scan scan = new Scan(words, verdict, tape, () -> speech, paid) {
                        @Override boolean covered(double t) { return !train && super.covered(t); }
                        @Override void choose() { if (!train) super.choose(); }
                    };
                    int first = -1, n = 0;
                    StringBuilder log = new StringBuilder();
                    List<?>[] known = {scan.found()};
                    if (live != null) tape.each = () -> {
                        if (scan.found() == known[0]) return;
                        known[0] = scan.found();
                        log.append(String.format(Locale.ROOT, "%.2f:", tape.clock));
                        for (Bounds.Seg s : scan.found()) log.append(String.format(Locale.ROOT, "%.2f-%.2f,", s.start, s.end));
                        log.append(' ');
                    };
                    double open = live == null ? 0 : Double.parseDouble(live), start = tape.clock;
                    double[] ready = new double[1];
                    while (scan.step(live == null ? 0 : open + tape.clock + .15) && n++ < 20000) {
                        if (first < 0 && scan.rough()) { first = tape.asked; ready[0] = tape.clock; }
                        tape.each.run();
                    }
                    if (train) {
                        for (double t = .5; t < c.d - .08; t++) scan.look(t);
                        scan.hope = -99;
                        scan.weigh();
                    }
                    double ms = (System.nanoTime() - begun) / 1e6;
                    o.append("R\t").append(c.key).append("\t");
                    for (Bounds.Seg s : scan.found()) o.append(String.format(Locale.ROOT, "%.2f-%.2f ", s.start, s.end));
                    o.append("\t").append(tape.asked).append("\n");
                    o.append(String.format(Locale.ROOT, "S\t%s\t%.2f\t%d\t%d\t%.0f\t%s\n", c.key, c.d, first, tape.asked, ms, scan.failed()));
                    if (live != null) o.append(String.format(Locale.ROOT, "L\t%s\t%s\t%.1f\t%.1f\n", c.key, log, ready[0], tape.clock));
                    if (all) for (Scan.Place p : scan.places()) {
                        o.append(String.format(Locale.ROOT, "P\t%s\t%.2f\t%.2f\t%.2f\t%.2f\t%d\t", c.key, p.start, p.end, p.score, p.early, p.find.told ? 2 : 0));
                        for (double v : p.traits.x) o.append(String.format(Locale.ROOT, "%.3f ", v));
                        o.append("\t").append(p.traits.note.replace('\t', ' ')).append("\t").append(String.join(" ", p.traits.tokens)).append("\t");
                        for (double v : p.traits.edge) o.append(String.format(Locale.ROOT, "%.3f ", v));
                        o.append("\n");
                    }
                    synchronized (Run.class) { System.out.print(o); }
                }
            } catch (Exception e) {
                e.printStackTrace();
                broken = true;
            }
        });
        if (broken) System.exit(1);
    }
}
