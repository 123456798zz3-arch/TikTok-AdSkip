package app.adskip;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/** Поиск на нарисованных роликах: прерывания, кадры по мере разбора, повтор рекламы, сломанный декодер, случайные ролики. */
public class PlateTest {
    private static final int WIDE = 40, HIGH = 71, CELLS = WIDE * HIGH;
    private static final String[] WORDS = {"ПРОМОКОД ЛЕТО", "СКИДКА 50%", "ССЫЛКА В ПРОФИЛЕ"};
    private static final Words words = new Words();
    private static int good, bad;

    private static void check(String name, boolean ok, Object got) {
        if (ok) good++;
        else {
            bad++;
            System.out.println("НЕТ  " + name + ": " + got);
        }
    }

    /** Нарисованный ролик. Кадры готовы сразу, просмотр никто не прерывает. */
    private static class Tape implements Scan.Source {
        final int[][] film;
        final double[][] ads;
        final String[] text;
        int calls;

        Tape(int[][] film, String[] text, double[]... ads) {
            this.film = film;
            this.text = text;
            this.ads = ads;
        }

        /** Каждое обращение за кадрами и текстом. Здесь просмотр могут прервать. */
        void turn() throws Bounds.Stop {
            calls++;
        }

        public double duration() {
            return film.length / 30.0 + .001;
        }

        public int reach(int least) throws Bounds.Stop {
            turn();
            return film.length;
        }

        public int[] at(int mark) {
            return film[Math.max(0, Math.min(film.length - 1, mark))];
        }

        public Scan.Page read(int mark) throws Bounds.Stop {
            turn();
            List<Bounds.Line> page = new ArrayList<>();
            if (inside(ads, (mark + .5) / 30)) {
                float y = .7f;
                for (String line : text) {
                    page.add(new Bounds.Line(line, .2f, y, .8f, y + .04f));
                    y += .05f;
                }
            }
            return new Scan.Page(page);
        }
    }

    private static boolean inside(double[][] ads, double t) {
        for (double[] a : ads) if (t >= a[0] && t < a[1]) return true;
        return false;
    }

    private static int[] noise(Random r, int cells) {
        int[] out = new int[cells];
        for (int c = 0, v = 128; c < cells; c++) {
            if (r.nextInt(6) == 0) v = r.nextInt(256);
            out[c] = v << 20 | v << 10 | v;
        }
        return out;
    }

    /** Сюжет движется всё время, реклама стоит плашкой внизу поверх него. По монтажу такую почти не видно, находят слова. */
    private static int[][] moving(int seed, double seconds, double[]... ads) {
        Random r = new Random(seed);
        int[] story = noise(r, CELLS * 3), plate = noise(r, CELLS);
        int[][] film = new int[(int) (seconds * 30)][CELLS];
        for (int k = 0; k < film.length; k++) {
            for (int c = 0; c < CELLS; c++) film[k][c] = story[(c + (k + 1) * 123) % story.length];
            if (inside(ads, (k + .5) / 30)) for (int y = 50; y < 60; y++) System.arraycopy(plate, y * WIDE + 5, film[k], y * WIDE + 5, 30);
        }
        return film;
    }

    /** Сюжет медленно едет и замирает на время рекламы, а она выходит плашкой по центру. cut: после этой секунды другая сцена. */
    private static int[][] frozen(double seconds, double cut, double[]... ads) {
        int[][] film = new int[(int) (seconds * 30)][CELLS];
        double shift = 0;
        for (int k = 0; k < film.length; k++) {
            double t = (k + .5) / 30;
            boolean ad = inside(ads, t);
            if (!ad) shift += .3;
            int seed = t >= cut ? 99 : 3;
            for (int y = 0; y < HIGH; y++) for (int x = 0; x < WIDE; x++) {
                int box = Math.floorDiv(x + (int) shift, 9), a = hash(box, y / 9, seed), b = hash(box, y / 9, seed + 5);
                boolean plate = ad && y >= 22 && y < 50 && x >= 6 && x < 34;
                film[k][y * WIDE + x] = !plate ? a << 20 | b << 10 | (a + b) / 2 : y > 40 && (k / 5 + x) % 7 == 0 ? 0 : 255 << 20 | 200 << 10 | 40;
            }
        }
        return film;
    }

    private static int hash(int a, int b, int seed) {
        int h = a * 73856093 ^ b * 19349663 ^ seed * 83492791;
        h ^= h >>> 13;
        h *= 0x5bd1e995;
        h ^= h >>> 15;
        return h & 255;
    }

    private static Scan scan(Scan.Source source, double from) {
        Scan s = new Scan(words, Verdict.ready(), source, () -> Speech.NONE, false);
        finish(s, from);
        return s;
    }

    private static void finish(Scan s, double from) {
        for (int n = 0; s.step(from); n++) if (n > 20_000) throw new IllegalStateException("просмотр не кончается");
    }

    private static boolean exact(List<Bounds.Seg> found, double[] ad) {
        for (Bounds.Seg s : found) if (Math.min(s.end, ad[1]) - Math.max(s.start, ad[0]) > .8 * (Math.max(s.end, ad[1]) - Math.min(s.start, ad[0]))) return true;
        return false;
    }

    /** Просмотр прерывают на каждом обращении по очереди, а потом по четыре раза в случайные мгновения. */
    private static void stops() {
        int runs = 0, lost = 0, many = 0, gone = 0;
        for (double start : new double[]{6.5, 14.2, 25.7}) {
            double[] ad = {start, start + 4};
            int[][] film = moving(1, 40, ad);
            Tape plain = new Tape(film, WORDS, ad);
            check("плашка на " + start + " с найдена без прерываний", exact(scan(plain, 0).found(), ad), "");
            for (int k = 0; k < plain.calls; k++, runs++) if (!exact(scan(stopped(film, ad, Collections.singleton(k)), 0).found(), ad)) lost++;
            Random r = new Random(5);
            for (int k = 0; k < 40; k++, many++) {
                Set<Integer> at = new HashSet<>();
                for (int n = 0; n < 4; n++) at.add(r.nextInt(plain.calls));
                if (!exact(scan(stopped(film, ad, at), 0).found(), ad)) gone++;
            }
        }
        check("одно прерывание ничего не теряет", lost == 0, lost + " из " + runs);
        check("четыре прерывания тоже", gone == 0, gone + " из " + many);
    }

    private static Tape stopped(int[][] film, double[] ad, Set<Integer> at) {
        return new Tape(film, WORDS, ad) {
            @Override
            void turn() throws Bounds.Stop {
                if (at.contains(calls++)) throw new Bounds.Stop(false);
            }
        };
    }

    /**
     * Ролик уже на экране, кадры поступают понемногу: 90 в секунду, страница читается .3 с. Перед рекламой сюжет замирает под
     * живой картинкой, поэтому слова находят раньше, чем разобран монтаж. Вставка у края разобранного куска не должна обрезаться.
     */
    private static void gradual() {
        int runs = 0, cut = 0, lost = 0;
        for (double start = 6.5; start <= 12; start += .5) for (double length : new double[]{4, 6}) for (double gap : new double[]{.4, .9, 2.2}) {
            double[] ad = {start, start + length}, trap = {start - gap - 3.3, start - gap};
            int[][] film = moving(2, 60, ad);
            int still = (int) Math.ceil(trap[0] * 30 - .5);
            int[] card = noise(new Random(7), CELLS);
            for (int k = still; k < trap[1] * 30 - .5; k++) {
                film[k] = film[still].clone();
                for (int y = 25; y < 45; y++) for (int x = 8; x < 32; x++) film[k][y * WIDE + x] = card[(y * WIDE + x + k / 6 * 7) % CELLS];
            }
            Tape t = new Tape(film, WORDS, ad) {
                double clock = .3;

                @Override
                public int reach(int least) {
                    clock = Math.max(clock, Math.min(least, film.length) / 90.0);
                    return (int) Math.min(film.length, Math.max(least, clock * 90));
                }

                @Override
                public Scan.Page read(int mark) throws Bounds.Stop {
                    clock += .3;
                    return super.read(mark);
                }
            };
            Scan s = new Scan(words, Verdict.ready(), t, () -> Speech.NONE, false);
            boolean wrong = false;
            for (int k = 0; s.step(.15 + k * .05); k++) for (Bounds.Seg g : s.found()) wrong |= g.end > ad[0] && g.start < ad[1] && !exact(Collections.singletonList(g), ad);
            runs++;
            if (wrong) cut++;
            if (!exact(s.found(), ad)) lost++;
        }
        check("плееру не отдают обрезанную вставку", cut == 0, cut + " из " + runs);
        check("и в конце она найдена целиком", lost == 0, lost + " из " + runs);
    }

    /** Одна и та же реклама три раза. Третий показ стоит на смене сцены: его принимает чтение, и его надпись не должна сойти за собственную надпись ролика. */
    private static void thrice() {
        double[][] ads = {{10, 14.5}, {30, 34.5}, {50, 54.5}};
        for (double cut : new double[]{99, 54.5}) {
            Scan s = new Scan(words, Verdict.ready(), new Tape(frozen(62, cut, ads), new String[]{"BEE-CASE.GG", "УСПЕХ x12"}, ads), () -> Speech.NONE, false);
            // Нарисованный монтаж слабее настоящего, поэтому читаем и такие места.
            s.hope = -9;
            finish(s, 0);
            int n = 0;
            for (double[] ad : ads) for (Bounds.Seg g : s.found()) if (g.start < ad[1] && g.end > ad[0]) {
                n++;
                break;
            }
            check("одна реклама три раза" + (cut < 99 ? ", третья на смене сцены" : ""), n == 3 && s.found().size() == 3, n);
        }
    }

    /** Декодер встал раньше конца ролика: просмотр должен закончиться, а не крутиться на месте. */
    private static void broken() {
        double[] ad = {14, 18};
        for (int have : new int[]{0, 900, 1799}) {
            int[] steps = new int[1];
            Tape t = new Tape(moving(3, 60, ad), WORDS, ad) {
                @Override
                public int reach(int least) {
                    return have;
                }
            };
            Scan s = new Scan(words, Verdict.ready(), t, () -> Speech.NONE, false);
            while (s.step(0) && steps[0] < 500) steps[0]++;
            check("кадров " + have + " из 1800: просмотр закончен", steps[0] < 500 && s.failed().equals("decoder"), steps[0] + " " + s.failed());
        }
    }

    private static final String[] TEXTS = {"ПРОМОКОД", "rubup.gg", "Забрать бонус", "@some_bot", "MULTICAST", "shevpudge", "shevpude", "СКИНЫ ДЕШЕВО", "499 ₽", "-50%", "и вот тогда", "он пошёл", "CSGO", "И ВЗЯЛ НА",
        "00:15", "", " ", "a", "%", "реклама", "erid: 2VtzqwErT", "ссылка в профиле", "t.me/abc", "😀😀", "İstanbul", "ǅ", "oooooooooooooooooooooooooooooooooooooooooooooooooooooooooooo"};

    /** Случайные ролики разной длины и высоты со случайными надписями, речью и сбоями. Ищем исключения, зависания и чепуху в ответе. */
    private static void random(int count) {
        for (int seed = 0; seed < count; seed++) {
            Random r = new Random(seed);
            int high = 12 + r.nextInt(79), cells = high * WIDE, frames = 60 + r.nextInt(r.nextInt(3) == 0 ? 90 : 780);
            int from = r.nextInt(6) == 0 ? 0 : r.nextInt(frames), to = r.nextInt(6) == 0 ? frames : Math.min(frames, from + 20 + r.nextInt(300));
            int x0 = r.nextInt(30), x1 = Math.min(WIDE, x0 + 5 + r.nextInt(30)), y0 = r.nextInt(high - 6), y1 = Math.min(high, y0 + 5 + r.nextInt(high - y0));
            boolean stops = r.nextBoolean(), still = r.nextInt(3) == 0;
            int trouble = r.nextInt(4) == 0 ? 20 : 0;
            int[] story = noise(r, cells), plate = noise(r, cells);
            int[][] film = new int[frames][cells];
            for (int k = 0, shift = 0; k < frames; k++) {
                boolean ad = k >= from && k < to;
                if (!still && !(ad && stops)) shift += 1 + k % 2;
                if (r.nextInt(200) == 0) story = noise(r, cells);
                for (int c = 0; c < cells; c++) film[k][c] = story[(c + shift * 7) % cells];
                if (ad) for (int y = y0; y < y1; y++) System.arraycopy(plate, y * WIDE + x0, film[k], y * WIDE + x0, x1 - x0);
            }
            List<Speech.Cue> cues = new ArrayList<>();
            for (double t = 0; r.nextInt(12) > 0 && t < frames / 30.0; t += 1 + r.nextDouble() * 3) cues.add(new Speech.Cue(t, t + 1 + r.nextDouble() * 2, r.nextInt(5) == 0 ? "улучшай на мультикаст точка джи джи" : "и вот он пошёл домой"));
            Speech speech = cues.isEmpty() ? Speech.NONE : new Speech(cues, Verdict.ready().voice);
            Tape t = new Tape(film, new String[0]) {
                int ready = r.nextInt(frames);

                @Override
                void turn() throws Bounds.Stop {
                    if (trouble > 0 && r.nextInt(trouble) == 0) throw new Bounds.Stop(r.nextInt(4) == 0);
                }

                @Override
                public int reach(int least) throws Bounds.Stop {
                    turn();
                    return ready = Math.min(frames, Math.max(ready + r.nextInt(5), least));
                }

                @Override
                public Scan.Page read(int mark) throws Bounds.Stop {
                    turn();
                    if (r.nextInt(60) == 0) return null;
                    List<Bounds.Line> page = new ArrayList<>();
                    if (mark >= from && mark < to) for (int i = 0; i < 3; i++) page.add(new Bounds.Line(TEXTS[(from + i) % TEXTS.length], .3f, .3f + .06f * i, .7f, .35f + .06f * i));
                    if (r.nextInt(2) == 0) page.add(new Bounds.Line(TEXTS[r.nextInt(TEXTS.length)], .3f, .7f, .7f, .74f));
                    return new Scan.Page(page);
                }
            };
            String trap = "";
            try {
                Scan s = new Scan(words, Verdict.ready(), t, () -> speech, r.nextInt(5) == 0);
                double open = r.nextInt(3) == 0 ? r.nextDouble() * frames / 30 : 0;
                int steps = 0;
                while (s.step(open) && steps < 5000) {
                    s.pressing(open, 14);
                    steps++;
                }
                if (steps == 5000) trap = "не кончается";
                for (Bounds.Seg g : s.found()) if (!(g.end > g.start) || g.start < 0 || g.end > frames / 30.0 + .1) trap = "края " + g.start + "-" + g.end;
                for (Scan.Place p : s.places()) if (Double.isNaN(p.score) || Double.isNaN(p.edge)) trap = "балл не число";
            } catch (RuntimeException e) {
                trap = e + " " + (e.getStackTrace().length > 0 ? e.getStackTrace()[0] : "");
            }
            if (!trap.isEmpty()) check("случайный ролик " + seed, false, trap);
        }
        check("случайные ролики пройдены", true, "");
    }

    public static void main(String[] args) {
        stops();
        gradual();
        thrice();
        broken();
        random(500);
        System.out.println(good + " из " + (good + bad));
        System.exit(bad > 0 ? 1 : 0);
    }
}
