package app.adskip;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Решение по ролику, просмотренному заранее: где начинается и кончается рекламная вставка.
 * Точный перенос bounds.js. Кадры и надписи берёт через Io и не знает, откуда они, поэтому проверяется без телефона.
 * Время в секундах и только в double: от последнего знака зависит, какой кадр попадёт в проверку.
 * Один экземпляр работает в одном потоке: на время второй проверки он помнит, что цены тоже засчитываются.
 */
public class Bounds {
    /** Просмотр прерван: кадры нужны другому ролику (broken = false) или прочитать кадр не удалось (broken = true). */
    public static final class Stop extends Exception {
        private static final long serialVersionUID = 1;
        public final boolean broken;

        public Stop(boolean broken) {
            super(broken ? "read failed" : "yield", null, false, false);
            this.broken = broken;
        }
    }

    /** Прочитанная надпись. Координаты в долях кадра. */
    public static final class Line {
        public final String text;
        public final float x0, y0, x1, y1;

        public Line(String text, float x0, float y0, float x1, float y1) {
            this.text = text;
            this.x0 = x0;
            this.y0 = y0;
            this.x1 = x1;
            this.y1 = y1;
        }

        private String key;
        /** Какая это надпись ролика. У одной и той же, прочитанной с разными опечатками, номер один. Ставит Scan. */
        int kind = -1;
        /** Эта надпись стоит дольше любой рекламы. Слово вроде «донат» в ней о рекламе не говорит. Ставит Scan. */
        boolean own;

        /** Надпись в едином написании. */
        String key() {
            if (key == null) key = Words.skeleton(text);
            return key;
        }
    }

    /** Просмотренный кадр. small — уменьшенная картинка RGB, hits — есть ли рекламные слова. */
    public static final class Sample {
        public final double t;
        public final List<Line> lines;
        public final byte[] small;
        public boolean hits;

        public Sample(double t, List<Line> lines, byte[] small, boolean hits) {
            this.t = t;
            this.lines = lines;
            this.small = small;
            this.hits = hits;
        }
    }

    /** Найденная вставка. exact — края совпали кадр в кадр, paused — сюжет на это время останавливали. */
    public static final class Seg {
        public final double start, end, score;
        public final boolean paused, exact;
        public final String brand;
        public final List<String> why;

        public Seg(double start, double end, double score, boolean paused, boolean exact, String brand, List<String> why) {
            this.start = start;
            this.end = end;
            this.score = score;
            this.paused = paused;
            this.exact = exact;
            this.brand = brand;
            this.why = Collections.unmodifiableList(why);
        }
    }

    /** Отказ: здесь точно не реклама. В bounds.js это false, а null значит «данных пока мало». */
    public static final Seg REFUSED = new Seg(0, 0, 0, false, false, "", new ArrayList<String>());

    /** Источник кадров одного ролика. Время может выйти за края ролика, тогда ответ null. */
    public interface Io {
        double duration();

        /** Ширина уменьшенной картинки, 40. */
        int width();

        /** Уменьшенная картинка RGB, одинаковая по размеру для всех t, или null. Менять массив нельзя. */
        byte[] thumb(double t) throws Stop;

        /**
         * Надписи на этой секунде или null, если кадра нет.
         * Обязательно: новый кадр сразу попадает в тот самый список samples, который передан в decide,
         * на своё место по времени. Если там уже есть кадр ближе 0,045 с, берутся его надписи и ничего не добавляется.
         * Дальнейшие шаги смотрят в список и рассчитывают на эти кадры.
         */
        List<Line> lines(double t) throws Stop;

        /** Этот кадр скоро попросят через lines. Его можно начать читать заранее. */
        default void soon(double t) {}

        /** Границы ещё уточняются, но между start и end точно реклама. */
        void draft(Seg s);

        /** Уже найденное в этом ролике. */
        List<Seg> found();
    }

    private static final int SAME = 7;
    static final double LONGEST = 13;
    private static final double SHORTEST = 1.2;
    private static final double PAUSED = 1.5, OPEN = 2.5;
    private static final double FAR = 7;
    /** На столько секунд рекламные слова могут отставать от самой плашки. */
    private static final double LATE = 1;
    private static final double FRAME = 1.0 / 30;
    private static final double NONE = Double.NaN;

    // Цена сама рекламу не начинает, но продолжает уже начатую: после «промокод» часто остаётся одна надпись «499 ₽»
    // или «-50%». Простые проценты и очки сюда не входят, это счётчики в сюжете.
    private static final Pattern OFFER = Pattern.compile("[\u20bd\u20ac\\$\u20b8]|руб|тг|(?:^|[" + Words.WS + "])[\\-\u2212\u2013]["
            + Words.WS + "]?[0-9]{1,3}[" + Words.WS + "]?%");

    private final Words words;
    private boolean offers;
    /** Слабые признаки плашки, которую проверяем сейчас: надпись и её вес. */
    private Map<String, Words.Hit> plate = Collections.emptyMap();

    public Bounds(Words words) {
        this.words = words;
    }

    private static final class Range {
        final double start, end;
        final boolean held, twin;

        Range(double start, double end, boolean held, boolean twin) {
            this.start = start;
            this.end = end;
            this.held = held;
            this.twin = twin;
        }
    }

    private static boolean differs(byte[] a, byte[] b, int i, int limit) {
        return Math.abs((a[i] & 255) - (b[i] & 255)) > limit || Math.abs((a[i + 1] & 255) - (b[i + 1] & 255)) > limit
                || Math.abs((a[i + 2] & 255) - (b[i + 2] & 255)) > limit;
    }

    private static List<String> texts(List<Sample> samples) {
        List<String> out = new ArrayList<>();
        for (Sample s : samples) for (Line l : s.lines) if (!l.own) out.add(l.text);
        return out;
    }

    private static boolean known(List<Seg> found, double t) {
        for (Seg f : found) if (t > f.start - .6 && t < f.end + .6) return true;
        return false;
    }

    /** Надписи самого ролика. */
    private static final class Constant {
        private final Set<String> keys = new HashSet<>();
        private final List<String> large = new ArrayList<>();

        boolean has(String key) {
            if (keys.contains(key)) return true;
            // Водяной знак иногда читается без первой или последней буквы.
            if (key.length() >= 6) for (String k : large) if (k.contains(key) || key.contains(k)) return true;
            return false;
        }
    }

    // Надпись, которая видна и далеко от этого места, принадлежит ролику: водяной знак, заголовок, имя автора.
    // Повтор уже найденной рекламы в том же ролике сюда не относится.
    private static Constant constant(List<Sample> samples, double from, double to, List<Seg> found) {
        Map<String, Integer> count = new LinkedHashMap<>();
        for (Sample s : samples) {
            if (s.t >= from - 3.5 && s.t <= to + 3.5 || known(found, s.t)) continue;
            Set<String> here = new HashSet<>();
            for (Line l : s.lines) here.add(l.key());
            for (String key : here) {
                Integer old = count.get(key);
                count.put(key, old == null ? 1 : old + 1);
            }
        }
        Constant out = new Constant();
        for (Map.Entry<String, Integer> e : count.entrySet()) {
            if (e.getValue() < 2) continue;
            out.keys.add(e.getKey());
            if (e.getKey().length() >= 6) out.large.add(e.getKey());
        }
        return out;
    }

    private Words.Score rate(List<Sample> samples, double from, double to, List<Sample> all, List<Seg> found) {
        Constant skip = constant(all, from, to, found);
        List<String> list = new ArrayList<>();
        for (String s : texts(samples)) if (!skip.has(Words.skeleton(s))) list.add(s);
        return words.score(list, plate);
    }

    private boolean offer(Line l) {
        Words.Hit h = words.line(l.text);
        return h != null && h.kind.equals("price") && OFFER.matcher(Words.fold(l.text)).find();
    }

    private boolean offered(Sample s) {
        for (Line l : s.lines) if (offer(l)) return true;
        return false;
    }

    private boolean plated(Sample s) {
        if (!plate.isEmpty()) for (Line l : s.lines) if (plate.containsKey(l.key())) return true;
        return false;
    }

    private boolean told(Line l) {
        return !l.own && (words.telling(l.text) || offers && offer(l) || plate.containsKey(l.key()));
    }

    /** Соседние кадры с рекламными словами. Один нечитаемый кадр между ними группу не разрывает. */
    public List<Sample> group(List<Sample> samples, Sample at) {
        List<Sample> near = new ArrayList<>();
        for (Sample s : samples) if (s.hits || offers && offered(s) || plated(s)) near.add(s);
        int i = near.indexOf(at);
        if (i < 0) return new ArrayList<>();
        int a = i, b = i;
        while (a > 0 && near.get(a).t - near.get(a - 1).t <= 2.6 && at.t - near.get(a - 1).t < LONGEST) a--;
        while (b < near.size() - 1 && near.get(b + 1).t - near.get(b).t <= 2.6 && near.get(b + 1).t - at.t < LONGEST) b++;
        return new ArrayList<>(near.subList(a, b + 1));
    }

    private static Sample middle(List<Sample> list) {
        return list.get(list.size() >> 1);
    }

    private static Sample last(List<Sample> list) {
        return list.get(list.size() - 1);
    }

    /** Точки, которые на картинке не изменились. */
    private static int[] still(int[] cells, byte[] image, byte[] ref, int limit) {
        int[] out = new int[cells.length];
        int n = 0;
        for (int i : cells) if (!differs(image, ref, i, limit)) out[n++] = i;
        return Arrays.copyOf(out, n);
    }

    private static final class Side {
        final double t;
        final int[] still;
        final boolean sharp;

        Side(double t, int[] still, boolean sharp) {
            this.t = t;
            this.still = still;
            this.sharp = sharp;
        }
    }

    // Автор ставит сюжет на паузу, показывает рекламу и продолжает с того же места. Пока картинка вокруг рекламы
    // неподвижна, реклама не кончилась.
    private Range pause(Io io, List<Sample> samples, List<Sample> core) throws Stop {
        double mid = middle(core).t;
        byte[] ref = io.thumb(mid);
        if (ref == null) return null;
        int cells = ref.length / 3, size = 0;
        int[] live = new int[cells];
        double first = core.get(0).t, last = last(core).t;
        List<Sample> outside = new ArrayList<>();
        for (Sample s : samples) if (s.small != null && (s.t < first - 3 || s.t > last + 3)) outside.add(s);
        for (int c = 0; c < cells; c++) {
            // Поля и постоянные рамки неподвижны всегда и о паузе не говорят.
            int fixed = 0;
            for (Sample s : outside) if (!differs(s.small, ref, c * 3, SAME)) fixed++;
            if (outside.isEmpty() || fixed < outside.size() * .6) live[size++] = c * 3;
        }
        if (size < cells * .15) return null;
        live = Arrays.copyOf(live, size);
        double least = Math.max(size * .15, cells * .05);
        Side a = side(io, mid, ref, live, least, -1);
        if (a == null || !a.sharp) return null;
        Side b = side(io, mid, ref, live, least, 1);
        if (b == null || !b.sharp) return null;
        // Обе стороны должны опираться на одну и ту же неподвижную часть кадра.
        boolean[] common = new boolean[ref.length];
        for (int i : a.still) common[i] = true;
        int both = 0;
        for (int i : b.still) if (common[i]) both++;
        return both < least ? null : new Range(a.t, b.t, false, false);
    }

    private static Side side(Io io, double mid, byte[] ref, int[] live, double least, int dir) throws Stop {
        int[] still = live;
        double good = mid, bad = NONE;
        double step = .2, edge = dir < 0 ? 0 : io.duration();
        for (int k = 1; k <= LONGEST / step; k++) {
            double t = mid + dir * k * step;
            if (t <= .03 || t >= io.duration() - .03) return new Side(edge, still, true);
            byte[] image = io.thumb(t);
            if (image == null) return null;
            int[] next = still(still, image, ref, SAME);
            if (next.length < least) {
                bad = t;
                break;
            }
            still = next;
            good = t;
        }
        if (Double.isNaN(bad)) return null;
        while (Math.abs(bad - good) > .035) {
            double t = (good + bad) / 2;
            byte[] image = io.thumb(t);
            if (image == null) return null;
            if (still(still, image, ref, SAME).length < Math.max(least, still.length * .6)) bad = t;
            else good = t;
        }
        // Сюжет сдвинулся весь сразу. Постепенная убыль означает обычную спокойную сцену, а не паузу.
        byte[] after = io.thumb(bad + dir * .12);
        if (after == null) after = io.thumb(bad);
        if (after == null) return null;
        int left = still(still, after, ref, SAME).length;
        return new Side(dir < 0 ? good : bad, still, left < still.length * .55);
    }

    /** Доля картинки, которая отличается. */
    private static double apart(byte[] a, byte[] b, int cells) {
        int n = 0;
        for (int i = 0; i < a.length; i += 3) if (differs(a, b, i, SAME + 2)) n++;
        return (double) n / cells;
    }

    private static final class Shot {
        final double t;
        final byte[] image;

        Shot(double t, byte[] image) {
            this.t = t;
            this.image = image;
        }
    }

    private static final class Pair {
        final double min;
        final Shot a, b;

        Pair(double min, Shot a, Shot b) {
            this.min = min;
            this.a = a;
            this.b = b;
        }
    }

    private static List<Shot> collect(Io io, byte[] mid, double from, double to, double step) throws Stop {
        List<Shot> list = new ArrayList<>();
        for (double t = from; t <= to + 1e-6; t += step) {
            if (t < .03 || t > io.duration() - .03) continue;
            byte[] image = io.thumb(t);
            // Кадры с той же плашкой тоже одинаковы между собой. Нужны чистые.
            if (image != null && apart(image, mid, mid.length / 3) >= .04) list.add(new Shot(t, image));
        }
        return list;
    }

    private static Pair best(List<Shot> a, List<Shot> b, double slack, int cells) {
        double min = 2;
        double[][] d = new double[a.size()][b.size()];
        for (int i = 0; i < a.size(); i++) for (int j = 0; j < b.size(); j++) {
            d[i][j] = apart(a.get(i).image, b.get(j).image, cells);
            if (d[i][j] < min) min = d[i][j];
        }
        // Из одинаково похожих пар берём самую тесную: внутри паузы чистых кадров бывает несколько.
        for (int i = a.size() - 1; i >= 0; i--) for (int j = 0; j < b.size(); j++)
            if (d[i][j] <= min + slack) return new Pair(min, a.get(i), b.get(j));
        return null;
    }

    /** Пауза дорогая и нужна не всегда. Считаем её один раз и по первому требованию. */
    private final class Stopped {
        private final Io io;
        private final List<Sample> samples, core;
        private boolean asked;
        private Range range;

        Stopped(Io io, List<Sample> samples, List<Sample> core) {
            this.io = io;
            this.samples = samples;
            this.core = core;
        }

        Range get() throws Stop {
            if (!asked) {
                range = pause(io, samples, core);
                asked = true;
            }
            return range;
        }
    }

    // После вставки сюжет продолжается с того же кадра. Последний чистый кадр до рекламы и первый после неё почти
    // одинаковы, а всё, что между ними, отличается. Такая пара даёт границы с точностью до кадра.
    private Range comeback(Io io, List<Sample> core, Stopped still) throws Stop {
        double first = core.get(0).t, last = last(core).t;
        byte[] mid = io.thumb(middle(core).t);
        if (mid == null) return null;
        int cells = mid.length / 3;
        double duration = io.duration();
        List<Shot> before = collect(io, mid, Math.max(0, first - 3.4), first - .1, .1);
        List<Shot> after = collect(io, mid, last + .1, Math.min(duration, last + 2.4), .1);
        Pair rough = best(before, after, .006, cells);
        double from, to;
        if (rough == null || rough.min > .3) {
            // Сюжет движется быстро, и кадры через 0,1 с уже непохожи. Тогда ищем возле тех мест, где он замер
            // и пошёл дальше.
            Range held = still.get();
            if (held == null) return null;
            from = Math.min(first, held.start);
            to = Math.max(last, held.end);
        } else {
            from = rough.a.t;
            to = rough.b.t;
        }
        before = collect(io, mid, from - 6 * FRAME, Math.min(first, from + 4 * FRAME), FRAME);
        after = collect(io, mid, Math.max(last, to - 6 * FRAME), to + 4 * FRAME, FRAME);
        Pair exact = best(before, after, .006, cells);
        if (exact == null || exact.min > .12) return null;
        // Сама вставка должна заметно отличаться от чистого кадра.
        double over = apart(exact.a.image, mid, cells);
        if (over < .04 || over < exact.min * 2) return null;
        // Если рядом с обеими границами сюжет движется, а сами кадры совпали, значит, его остановили на время вставки.
        byte[] early = io.thumb(Math.max(.03, exact.a.t - .45)), late = io.thumb(Math.min(duration - .03, exact.b.t + .45));
        double moves = Math.max(.12, exact.min * 3);
        boolean held = early != null && late != null && exact.min < .06 && apart(early, exact.a.image, cells) > moves
                && apart(late, exact.b.image, cells) > moves;
        double start = Math.min(first, exact.a.t + FRAME);
        // Кадр замер чуть раньше, чем показалась плашка. Эти кадры одинаковы, пропустить их не жалко.
        if (held) for (double t = exact.a.t - FRAME; t > .03 && exact.a.t - t < .6; t -= FRAME) {
            byte[] image = io.thumb(t);
            if (image == null || apart(image, exact.a.image, cells) > .008) break;
            start = t + FRAME;
        }
        // Кадр в кадр совпавшие края бывают только у вставки поверх сюжета.
        return new Range(start, exact.b.t, held, exact.min < .03 && over > .12);
    }

    // Части плашки, которые не меняются всё время рекламы. По ним виден конец, даже когда текст уже исчез,
    // а сюжет под плашкой идёт дальше.
    private Range panel(Io io, List<Sample> samples, List<Sample> core) throws Stop {
        double first = core.get(0).t, last = last(core).t;
        byte[] ref = middle(core).small;
        List<Sample> outside = new ArrayList<>();
        for (Sample s : samples) if (s.small != null && (s.t < first - 1.2 || s.t > last + 1.2)) outside.add(s);
        if (core.size() < 2) return null;
        // Только строки кадра, где стоит текст рекламы. Неподвижная стена за автором тоже не меняется,
        // но к плашке не относится.
        double y0 = Double.POSITIVE_INFINITY, y1 = Double.NEGATIVE_INFINITY;
        for (Sample s : core) for (Line l : s.lines) if (told(l)) {
            y0 = Math.min(y0, l.y0);
            y1 = Math.max(y1, l.y1);
        }
        y0 -= .02;
        y1 += .02;
        int row = io.width() * 3, size = 0;
        double rows = (double) ref.length / row;
        double begin = Math.max(0, Math.floor(y0 * rows)) * row, stop = Math.min(rows, Math.ceil(y1 * rows)) * row;
        int[] own = new int[ref.length / 3];
        if (begin < stop) for (int i = (int) begin; i < stop; i += 3) {
            boolean moved = false;
            for (Sample s : core) if (differs(s.small, ref, i, SAME + 3)) {
                moved = true;
                break;
            }
            if (moved) continue;
            int fixed = 0;
            for (Sample s : outside) if (!differs(s.small, ref, i, SAME + 3)) fixed++;
            if (outside.isEmpty() || fixed < outside.size() * .5) own[size++] = i;
        }
        if (size < ref.length / 3.0 * .012) return null;
        own = Arrays.copyOf(own, size);
        double start = walk(io, own, ref, first, -1);
        if (Double.isNaN(start)) return null;
        double end = walk(io, own, ref, last, 1);
        if (Double.isNaN(end)) return null;
        // Тёмная плашка на тёмном сюжете сливается с ним. Для точных краёв берём только те части, каких в сюжете нет.
        int[] rare = new int[size];
        int n = 0;
        for (int i : own) {
            int same = 0;
            for (Sample s : outside) if (!differs(s.small, ref, i, SAME + 3)) same++;
            if (same <= outside.size() * .1) rare[n++] = i;
        }
        if (outside.size() < 3 || n < size * .4) return new Range(start, end, false, false);
        rare = Arrays.copyOf(rare, n);
        double from = grown(io, rare, widen(io, rare, ref, start, -1)), to = widen(io, rare, ref, end, 1);
        // Лишнее отодвигание не должно сделать из рекламы слишком длинный кусок.
        return to - from > LONGEST ? new Range(start, end, false, false) : new Range(from, to, false, false);
    }

    // Содержимое плашки сменилось, а сама она на месте: сначала крупное название, потом карточки в той же рамке.
    // Идём дальше по тем её частям, что остались. Когда плашка вырастает из точки или сжимается, остаётся только
    // середина, и это длится доли секунды.
    private static double widen(Io io, int[] own, byte[] ref, double edge, int dir) throws Stop {
        double duration = io.duration();
        for (int n = 0; n < 5; n++) {
            double t = edge + dir * .07;
            if (t <= .03 || t >= duration - .03) return edge;
            byte[] image = io.thumb(t);
            if (image == null) return edge;
            int[] rest = still(own, image, ref, SAME + 3);
            if (rest.length < Math.max(8, own.length * .12)) return edge;
            double next = walk(io, rest, ref, t, dir);
            if (Double.isNaN(next) || (next - edge) * dir <= 0) return edge;
            if (Math.abs(next - edge) > .4 && span(io, rest) < span(io, own) * .75) return edge;
            edge = next;
        }
        return edge;
    }

    // Плашка часто вырастает из точки за четверть секунды. Рамки тогда ещё нет, но середина места уже её цвета.
    private static double grown(Io io, int[] own, double edge) throws Stop {
        if (edge < .5) return edge;
        byte[] plate = io.thumb(edge), story = io.thumb(edge - .42);
        if (plate == null || story == null) return edge;
        int x0 = Integer.MAX_VALUE, x1 = 0, y0 = Integer.MAX_VALUE, y1 = 0;
        for (int i : own) {
            int x = i / 3 % io.width(), y = i / 3 / io.width();
            x0 = Math.min(x0, x);
            x1 = Math.max(x1, x);
            y0 = Math.min(y0, y);
            y1 = Math.max(y1, y);
        }
        double w = (x1 - x0) * .36, h = (y1 - y0) * .36;
        int[] box = {(int) Math.round(x0 + w), (int) Math.round(x1 - w), (int) Math.round(y0 + h), (int) Math.round(y1 - h)};
        double[] a = tone(io, plate, box);
        double far = gap(tone(io, story, box), a), first = edge;
        if (far < 25) return edge;
        for (double t = edge - FRAME; edge - t < .36; t -= FRAME) {
            byte[] image = io.thumb(t);
            if (image == null || gap(tone(io, image, box), a) > far * .4) break;
            first = t;
        }
        return first;
    }

    /** Средний цвет прямоугольника. */
    private static double[] tone(Io io, byte[] image, int[] box) {
        double[] sum = new double[3];
        int n = 0;
        for (int y = box[2]; y <= box[3]; y++) for (int x = box[0]; x <= box[1]; x++, n++)
            for (int c = 0; c < 3; c++) sum[c] += image[(y * io.width() + x) * 3 + c] & 255;
        for (int c = 0; c < 3; c++) sum[c] /= Math.max(1, n);
        return sum;
    }

    private static double gap(double[] a, double[] b) {
        return Math.max(Math.abs(a[0] - b[0]), Math.max(Math.abs(a[1] - b[1]), Math.abs(a[2] - b[2])));
    }

    /** Ширина места, которое занимают ячейки. */
    private static int span(Io io, int[] cells) {
        int left = Integer.MAX_VALUE, right = -1;
        for (int i : cells) {
            int x = i / 3 % io.width();
            left = Math.min(left, x);
            right = Math.max(right, x);
        }
        return right - left + 1;
    }

    /** Какая доля плашки на месте. NONE — кадра нет. */
    private static double left(Io io, int[] own, byte[] ref, double t) throws Stop {
        byte[] image = io.thumb(t);
        return image == null ? NONE : (double) still(own, image, ref, SAME + 3).length / own.length;
    }

    private static double walk(Io io, int[] own, byte[] ref, double from, int dir) throws Stop {
        double good = from, bad = NONE, duration = io.duration();
        for (double t = from + dir * .1; Math.abs(t - from) <= 3; t += dir * .1) {
            if (t <= .03 || t >= duration - .03) return dir < 0 ? 0 : duration;
            double n = left(io, own, ref, t);
            if (Double.isNaN(n)) return NONE;
            if (n < .55) {
                bad = t;
                break;
            }
            good = t;
        }
        if (Double.isNaN(bad)) return NONE;
        while (Math.abs(bad - good) > .035) {
            double t = (good + bad) / 2, n = left(io, own, ref, t);
            if (Double.isNaN(n)) return NONE;
            if (n < .55) bad = t; else good = t;
        }
        // Плашка исчезает целиком. Если половина осталась, это не она.
        double rest = left(io, own, ref, Math.max(.03, Math.min(duration - .03, bad + dir * .2)));
        return rest < .45 ? dir < 0 ? good : bad : NONE;
    }

    // Без паузы границы даёт сам текст. Полноэкранную вставку расширяем до ближайшей склейки, сюжет за ней не трогаем.
    private Range spoken(Io io, List<Sample> core, Constant skip) throws Stop {
        Set<String> keys = new HashSet<>();
        for (Sample s : core) for (Line l : s.lines) if (told(l)) {
            String k = l.key();
            if (!skip.has(k)) keys.add(k);
        }
        double start = edge(io, core, keys, skip, core.get(0).t, -1);
        if (Double.isNaN(start)) return null;
        double end = edge(io, core, keys, skip, last(core).t, 1);
        if (Double.isNaN(end)) return null;
        // Уточняем по резкой перемене в той части кадра, где стоял текст.
        double y0 = Double.POSITIVE_INFINITY, y1 = Double.NEGATIVE_INFINITY;
        for (Sample s : core) for (Line l : s.lines) if (keys.contains(l.key())) {
            y0 = Math.min(y0, l.y0);
            y1 = Math.max(y1, l.y1);
        }
        y0 -= .03;
        y1 += .03;
        double cut = snap(io, y0, y1, Math.max(.03, start - .7), start + .03, true);
        if (!Double.isNaN(cut)) start = cut;
        cut = snap(io, y0, y1, end - .03, end + .5, false);
        if (!Double.isNaN(cut)) end = cut;
        return new Range(start, end, false, false);
    }

    /** Та же надпись плашки, в том числе прочитанная с опечаткой: пока плашка движется, буквы путаются, и край вставал бы на этот кадр. */
    private static boolean among(Set<String> keys, String key) {
        if (keys.contains(key)) return true;
        if (key.length() >= 5) for (String k : keys) if (k.length() >= 5 && Words.typo(k, key)) return true;
        return false;
    }

    private boolean shown(Io io, Set<String> keys, Constant skip, double t) throws Stop {
        List<Line> list = io.lines(t);
        if (list == null) return false;
        for (Line l : list) {
            String k = l.key();
            if (!l.own && !skip.has(k) && (among(keys, k) || told(l))) return true;
        }
        return false;
    }

    private double edge(Io io, List<Sample> core, Set<String> keys, Constant skip, double from, int dir) throws Stop {
        double good = from, bad = NONE, duration = io.duration();
        for (int k = 1; k <= 4; k++) {
            double t = from + dir * k * .5;
            if (t <= .05 || t >= duration - .05) return dir < 0 ? 0 : duration;
            if (!shown(io, keys, skip, t)) {
                bad = t;
                break;
            }
            good = t;
            if (k == 4) {
                from = good;
                k = 0;
                if (Math.abs(good - core.get(0).t) > LONGEST) return NONE;
            }
        }
        if (Double.isNaN(bad)) return NONE;
        while (Math.abs(bad - good) > .13) {
            double t = (good + bad) / 2;
            if (shown(io, keys, skip, t)) good = t; else bad = t;
        }
        return good;
    }

    /**
     * Быстрые края рекламы, которую уже нашли по монтажу. a и b: её приблизительные края. От каждого шагаем к странице, где рекламные
     * слова пропадают, а точный кадр даёт резкая перемена в полосе с текстом. Хватает нескольких страниц вместо двух десятков, и точный
     * край появляется раньше, чем до него дойдёт зритель. Полное решение всё равно будет позже. null: слов мало, край не виден или
     * слова с ним согласны.
     */
    Seg quick(Io io, List<Sample> samples, double a, double b) throws Stop {
        List<Sample> core = new ArrayList<>();
        for (Sample s : samples) if (s.hits && s.t > a && s.t < b) core.add(s);
        if (core.isEmpty()) return null;
        Words.Score score = rate(core, a, b, samples, io.found());
        if (score.sum < PAUSED) return null;
        Constant skip = constant(samples, a, b, io.found());
        Set<String> keys = new HashSet<>();
        double y0 = Double.POSITIVE_INFINITY, y1 = Double.NEGATIVE_INFINITY;
        for (Sample s : core) for (Line l : s.lines) if (told(l) && !skip.has(l.key())) {
            keys.add(l.key());
            y0 = Math.min(y0, l.y0 - .03);
            y1 = Math.max(y1, l.y1 + .03);
        }
        if (keys.isEmpty()) return null;
        double start = brink(io, samples, keys, skip, y0, y1, a, core.get(0).t, -1);
        if (Double.isNaN(start)) return null;
        double end = brink(io, samples, keys, skip, y0, y1, b, last(core).t, 1);
        if (Double.isNaN(end) || start == a && end == b || end - start < SHORTEST || end - start > LONGEST) return null;
        List<String> why = new ArrayList<>();
        for (Words.Hit h : score.hits) why.add(h.key);
        return new Seg(start, end, score.sum, false, false, score.brand, why);
    }

    /**
     * Один край для quick. near: где он по картинке, good: ближайшая к нему страница с рекламными словами. Картинке верим больше: надписи
     * проявляются позже самой плашки. Поэтому край двигаем, только если слова видны и за ним или их долго нет внутри.
     */
    private double brink(Io io, List<Sample> samples, Set<String> keys, Constant skip, double y0, double y1, double near, double good, int dir) throws Stop {
        double duration = io.duration(), t = near + dir * .35, bad;
        // Рядом могла быть уже прочитанная страница, берём самую близкую к этому месту.
        double off = .36;
        for (Sample s : samples) if (s.small != null && (s.t - near) * dir > .1 && Math.abs((s.t - near) * dir - .35) < off) {
            off = Math.abs((s.t - near) * dir - .35);
            t = s.t;
        }
        if (t <= .05 || t >= duration - .05) return near;
        if (shown(io, keys, skip, t)) {
            do {
                good = t;
                t += dir * .5;
                if (t <= .05 || t >= duration - .05) return dir < 0 ? 0 : duration;
                if (Math.abs(t - near) > 4) return NONE;
            } while (shown(io, keys, skip, t));
            bad = t;
        } else {
            if (Math.abs(good - near) <= LATE || shown(io, keys, skip, near - dir * LATE)) return near;
            bad = near - dir * LATE;
        }
        while (Math.abs(bad - good) > .6) {
            t = (good + bad) / 2;
            if (shown(io, keys, skip, t)) good = t; else bad = t;
        }
        double cut = dir < 0 ? snap(io, y0, y1, Math.max(.03, bad), good + .03, true) : snap(io, y0, y1, good - .03, bad, false);
        if (!Double.isNaN(cut)) return cut;
        while (Math.abs(bad - good) > .13) {
            t = (good + bad) / 2;
            if (shown(io, keys, skip, t)) good = t; else bad = t;
        }
        return good;
    }

    /** Склейка в полосе с текстом. last — нужна последняя из них, иначе первая. NONE — склейки нет. */
    private static double snap(Io io, double y0, double y1, double from, double to, boolean last) throws Stop {
        byte[] prev = io.thumb(from);
        double at = NONE;
        if (prev == null) return NONE;
        int row = io.width() * 3, rows = prev.length / row;
        double top = Math.max(0, Math.floor(y0 * rows)), bottom = Math.min(rows, Math.ceil(y1 * rows));
        int begin = 0, stop = 0;
        if (top < bottom) {
            begin = (int) top * row;
            stop = (int) bottom * row;
        }
        int zone = (stop - begin) / 3;
        for (double t = from + FRAME; t <= to + 1e-6; t += FRAME) {
            if (t >= io.duration() - .03) break;
            byte[] image = io.thumb(t);
            if (image == null) break;
            int n = 0;
            for (int i = begin; i < stop; i += 3) if (differs(image, prev, i, 16)) n++;
            prev = image;
            if (n < zone * .3) continue;
            at = t;
            if (!last) break;
        }
        return at;
    }

    // Доходим до последнего кадра с рекламой в обе стороны. По одному её началу конец не виден.
    private List<Sample> complete(Io io, List<Sample> samples, List<Sample> core) throws Stop {
        Sample at = core.get(0);
        Set<String> keys = new HashSet<>();
        for (Sample s : core) for (Line l : s.lines) if (told(l)) keys.add(l.key());
        for (int dir = 1; dir >= -1; dir -= 2) {
            double edge = dir > 0 ? last(core).t : core.get(0).t;
            int miss = 0;
            for (double t = edge + dir * .5; miss < 3 && Math.abs(t - at.t) <= LONGEST && t > .05 && t < io.duration() - .05;
                    t += dir * .5) {
                // Пока читается этот кадр, второй поток берёт следующий, а в конце пути вперёд первый в обратную сторону.
                io.soon(dir > 0 && miss == 2 ? core.get(0).t - .5 : t + dir * .5);
                List<Line> read = io.lines(t);
                if (read == null) break;
                // Оказалось, что эти слова стоят в ролике почти всегда.
                if (!at.hits && plate.isEmpty() && !offers) return new ArrayList<>();
                boolean hit = false;
                for (Line l : read) {
                    if (l.own) continue;
                    String key = l.key();
                    if (among(keys, key)) hit = true;
                    else if (told(l)) {
                        hit = true;
                        keys.add(key);
                    }
                }
                if (hit) {
                    miss = 0;
                    guess(io, samples, group(samples, at));
                } else miss++;
            }
        }
        return group(samples, at);
    }

    private static void read(Io io, double t, Set<String> to) throws Stop {
        List<Line> list = io.lines(t);
        if (list != null) for (Line l : list) to.add(l.key());
    }

    private static void fresh(Sample s, Set<String> outside, Constant skip, List<String> to) {
        for (Line l : s.lines) {
            String k = l.key();
            if (!l.own && !outside.contains(k) && !skip.has(k)) to.add(l.text);
        }
    }

    /**
     * samples — все просмотренные кадры по возрастанию времени, at — кадр из этого списка, где нашлись слова.
     * Возвращает вставку, REFUSED при отказе или null, если данных пока мало.
     */
    public Seg decide(Io io, List<Sample> samples, Sample at) throws Stop {
        Seg strict = judge(io, samples, at);
        boolean sure = strict != null && strict != REFUSED;
        // Кадры до и после вставки совпали. Точнее уже не будет.
        if (sure && strict.exact) return strict;
        // Сразу за словами могла остаться одна цена, а её кадр ещё не прочитан.
        if (sure) for (double t : new double[] {strict.start - .5, strict.end + .5})
            if (t > .05 && t < io.duration() - .05) io.lines(t);
        // Деньги видны и далеко отсюда: это сюжет, а не реклама.
        int all = 0, close = 0;
        for (Sample s : samples) if (offered(s) && !known(io.found(), s.t)) {
            all++;
            if (Math.abs(s.t - at.t) <= FAR) close++;
        }
        if (close == 0 || all - close >= 2) return strict;
        offers = true;
        try {
            Seg wide = judge(io, samples, at);
            if (wide == null || wide == REFUSED) return strict;
            // Цена перед рекламными словами чаще относится к сюжету.
            return !sure ? wide : new Seg(Math.max(wide.start, strict.start), wide.end, wide.score, wide.paused, wide.exact,
                    wide.brand, wide.why);
        } finally {
            offers = false;
        }
    }

    /** Плашка: надписи со слабыми признаками, которые вместе появились и пропали. */
    public static final class Plate {
        final List<Sample> run;
        final Map<String, Words.Hit> hits;

        Plate(List<Sample> run, Map<String, Words.Hit> hits) {
            this.run = run;
            this.hits = hits;
        }
    }

    private static Line same(Sample s, String key, Line like) {
        for (Line l : s.lines) if (Math.abs(l.y0 - like.y0) < .05 && Math.abs(l.x0 - like.x0) < .12 && l.key().equals(key)) return l;
        return null;
    }

    /** Название, которое с ошибками читается по всему ролику: имя автора или заголовок. */
    private static boolean everywhere(List<Sample> samples, String key, double a, double b, List<Seg> found) {
        int all = 0, same = 0;
        for (Sample s : samples) {
            if (s.t > a - 1.2 && s.t < b + 1.2 || known(found, s.t)) continue;
            all++;
            for (Line l : s.lines) {
                String k = l.key();
                if (k.length() < 4 || !Words.alike(k, key)) continue;
                same++;
                break;
            }
        }
        return same > 0 && same >= all * .3;
    }

    /** Надписи, про которые уже известно, свои ли они для ролика: сколько тогда было страниц и ответ. Верно, пока список вставок тот же. */
    private final Map<String, int[]> checked = new HashMap<>();
    private List<Seg> checkedFor;

    /**
     * Надпись принадлежит самому ролику, она есть и вдали от плашки. Сверять её со всеми страницами долго, в длинном ролике с
     * перепиской на это уходило больше времени, чем на чтение. Поэтому заново сверяем, только когда страниц заметно прибавилось.
     */
    private boolean own(List<Sample> samples, String key, Words.Hit hit, double a, double b, List<Seg> found) {
        if (found != checkedFor) checked.clear();
        checkedFor = found;
        String place = key + ' ' + Math.round(a * 2) + ' ' + Math.round(b * 2);
        int[] was = checked.get(place);
        if (was == null || samples.size() > was[0] * 5 / 4) {
            boolean own = constant(samples, a, b, found).has(key) || hit.kind.equals("name") && everywhere(samples, key, a, b, found);
            checked.put(place, was = new int[]{samples.size(), own ? 1 : 0});
        }
        return was[1] == 1;
    }

    /** Плашки, у которых уже прочитаны кадры и до появления, и после ухода. */
    public List<Plate> plates(List<Sample> samples, double duration, List<Seg> found) {
        List<Plate> out = new ArrayList<>();
        Set<String> done = new HashSet<>();
        // Имя автора в водяном знаке: «@ name» одной надписью или двумя рядом.
        List<String> handles = new ArrayList<>();
        for (Sample s : samples) for (Line l : s.lines) {
            int at = l.text.indexOf('@');
            String name = at < 0 ? "" : Words.fold(l.text.substring(at + 1)).replaceAll("[^a-z0-9._]", "");
            if (name.length() >= 4 && !name.endsWith("bot") && !handles.contains(name)) handles.add(name);
        }
        for (int i = 0; i < samples.size(); i++) for (Line l : samples.get(i).lines) {
            Words.Hit hit = words.weak(l.text, handles);
            String key = l.key();
            if (hit == null || done.contains(key + i)) continue;
            // Один нечитаемый кадр посреди плашки её не обрывает.
            int last = i, seen = 1;
            for (int j = i + 1; j < samples.size() && j <= last + 2 && samples.get(j).t - samples.get(last).t < 2.1; j++)
                if (same(samples.get(j), key, l) != null) {
                    last = j;
                    seen++;
                    done.add(key + j);
                }
            double a = samples.get(i).t, b = samples.get(last).t;
            boolean before = i == 0 ? a < 1 : a - samples.get(i - 1).t < 1.1, after = last == samples.size() - 1 ? duration - b < 1.2
                    : samples.get(last + 1).t - b < 1.1;
            if (seen < 2 || b - a < .9 || b - a > LONGEST || !before || !after || known(found, (a + b) / 2)) continue;
            if (own(samples, key, hit, a, b, found)) continue;
            Map<String, Words.Hit> hits = new HashMap<>();
            hits.put(key, hit);
            Plate old = out.isEmpty() ? null : out.get(out.size() - 1);
            if (old != null && Math.abs(old.run.get(0).t - a) < 1.1 && Math.abs(last(old.run).t - b) < 1.6) old.hits.putAll(hits);
            else out.add(new Plate(new ArrayList<>(samples.subList(i, last + 1)), hits));
        }
        return out;
    }

    // Подписи и кнопки есть и в играх. Реклама называет себя и тут же что-то предлагает: кнопку, цену, скидку, бота.
    private static boolean offer(Words.Score s) {
        return s.sum >= PAUSED && s.kinds.size() > 1 && (s.kinds.contains("name") || s.kinds.contains("brand") || s.hits.size() > 2
                || s.kinds.contains("topic") || s.kinds.contains("strong"));
    }

    /** То же решение, что в decide, но с опорой на плашку. */
    public Seg decide(Io io, List<Sample> samples, Plate p) throws Stop {
        plate = p.hits;
        try {
            Sample at = null;
            for (Sample s : p.run) if (plated(s) && (at == null || s.t <= (p.run.get(0).t + last(p.run).t) / 2)) at = s;
            // Дорогой поиск границ нужен, только если баллов уже хватает.
            List<Sample> core = at == null ? p.run : group(samples, at);
            Words.Score s = rate(core, core.get(0).t, last(core).t, samples, io.found());
            return at == null || !offer(s) ? REFUSED : judge(io, samples, at);
        } finally {
            plate = Collections.emptyMap();
        }
    }

    /** Добавляет призывы, разбитые на две строки, одной надписью. */
    List<Line> whole(List<Line> lines) {
        List<Line> out = null;
        for (Line a : lines) for (Line b : lines) {
            double high = a.y1 - a.y0, gap = b.y0 - a.y1;
            if (a == b || gap < -high * .6 || gap > high || Math.abs((a.x0 + a.x1) - (b.x0 + b.x1)) > .3 || b.y0 <= a.y0
                    || !words.split(a.text, b.text)) continue;
            if (out == null) out = new ArrayList<>(lines);
            out.add(new Line(a.text + " " + b.text, Math.min(a.x0, b.x0), a.y0, Math.max(a.x1, b.x1), b.y1));
        }
        return out == null ? lines : out;
    }

    // До точных границ ещё несколько секунд чтения, а реклама может начаться раньше. Начало и конец берём по самой
    // резкой перемене картинки между последним чистым кадром и первым рекламным: эти кадры уже в памяти.
    private void guess(Io io, List<Sample> samples, List<Sample> core) throws Stop {
        if (core.size() < 2) return;
        double first = core.get(0).t, last = last(core).t;
        Words.Score score = rate(core, first, last, samples, io.found());
        if (score.sum < 3 || last - first > LONGEST) return;
        Seg edges = rough(io, core, score);
        // Плашка видна и без чтения: идём по картинке, пока она на месте.
        Range whole = panel(io, samples, core);
        if (whole != null && Math.max(whole.end, edges.end) - Math.min(whole.start, edges.start) <= LONGEST)
            edges = new Seg(Math.min(whole.start, edges.start), Math.max(whole.end, edges.end), score.sum, false, false, score.brand, new ArrayList<String>());
        io.draft(edges);
    }

    private Seg rough(Io io, List<Sample> core, Words.Score score) throws Stop {
        double first = core.get(0).t, last = last(core).t, y0 = Double.POSITIVE_INFINITY, y1 = Double.NEGATIVE_INFINITY;
        for (Sample s : core) for (Line l : s.lines) if (told(l)) {
            y0 = Math.min(y0, l.y0);
            y1 = Math.max(y1, l.y1);
        }
        double start = jump(io, y0 - .03, y1 + .03, Math.max(.03, first - .5), first);
        double end = jump(io, y0 - .03, y1 + .03, last, last + .5);
        return new Seg(Double.isNaN(start) ? first : start, Double.isNaN(end) ? last : end, score.sum, false, false, score.brand,
                new ArrayList<String>());
    }

    /** Самая резкая перемена в полосе с текстом. NONE — картинка менялась плавно. */
    private static double jump(Io io, double y0, double y1, double from, double to) throws Stop {
        byte[] prev = io.thumb(from);
        if (prev == null) return NONE;
        int row = io.width() * 3, rows = prev.length / row;
        int begin = (int) Math.max(0, Math.floor(y0 * rows)) * row, stop = (int) Math.min(rows, Math.ceil(y1 * rows)) * row;
        double at = NONE, most = (stop - begin) / 3 * .3;
        for (double t = from + FRAME; t <= to + 1e-6 && t < io.duration() - .03; t += FRAME) {
            byte[] image = io.thumb(t);
            if (image == null) break;
            int n = 0;
            for (int i = begin; i < stop; i += 3) if (differs(image, prev, i, 16)) n++;
            prev = image;
            if (n <= most) continue;
            most = n;
            at = t;
        }
        return at;
    }

    private Seg judge(Io io, List<Sample> samples, Sample at) throws Stop {
        List<Sample> core = group(samples, at);
        if (core.isEmpty()) return null;
        double first = core.get(0).t, last = last(core).t;
        Words.Score seen = rate(core, first, last, samples, io.found());
        if (seen.sum < PAUSED) return null;
        // Ролик мог уже дойти до этого места. Тогда лучше пропустить известную часть, чем ждать остальную.
        guess(io, samples, core);
        core = complete(io, samples, core);
        if (core.isEmpty()) return REFUSED;
        first = core.get(0).t;
        last = last(core).t;
        Words.Score early = rate(core, first, last, samples, io.found());
        if (early.sum < PAUSED || last - first > LONGEST) return REFUSED;
        Stopped stopped = new Stopped(io, samples, core);
        Range pair = comeback(io, core, stopped);
        boolean paused = pair != null && pair.held || stopped.get() != null, exact = pair != null;
        double least = paused || exact && pair.twin && core.size() > 1 ? PAUSED : OPEN;
        // Сюжет не останавливался, и слов немного. Решает сама плашка: она появилась и ушла целиком,
        // а рекламных слов хотя бы два.
        boolean soft = early.sum < least;
        if (!paused && core.size() < 2 || soft && early.hits.size() < 2) return null;
        Range found = exact ? pair : panel(io, samples, core);
        if (soft && (found == null || found.end - found.start < 2 || found.end - found.start > 9)) return null;
        boolean whole = found != null;
        if (found == null) {
            found = spoken(io, core, constant(samples, first, last, io.found()));
            if (found == null) return REFUSED;
        }
        double length = found.end - found.start;
        if (length < SHORTEST || length > LONGEST) return REFUSED;
        // Слова должны появиться вместе со вставкой и исчезнуть вместе с ней.
        Set<String> outside = new HashSet<>();
        for (double t : new double[] {found.start - .35, found.end + .35})
            if (!(t < .05 || t > io.duration() - .05)) read(io, t, outside);
        Constant skip = constant(samples, found.start, found.end, io.found());
        List<String> inside = new ArrayList<>();
        for (Sample s : samples) if (s.t >= found.start - .02 && s.t <= found.end + .02) fresh(s, outside, skip, inside);
        Words.Score result = words.score(inside, plate);
        // Без рекламных слов верим только сюжету, который остановили, или плашке, ушедшей целиком.
        // Если рядом с названием стоит настоящая рекламная кнопка, хватает и этого.
        boolean named = result.kinds.contains("name") && result.sum >= OPEN && words.score(inside).sum > 0;
        if (!plate.isEmpty() && (!paused && !whole && !named || !offer(result))) return REFUSED;
        if (result.sum < (soft ? PAUSED : least) || soft && result.hits.size() < 2
                || result.hits.size() == 1 && result.hits.get(0).kind.equals("site")) return REFUSED;
        List<String> why = new ArrayList<>();
        for (Words.Hit h : result.hits) why.add(h.key);
        return new Seg(found.start, found.end, result.sum, paused, exact, result.brand, why);
    }
}
