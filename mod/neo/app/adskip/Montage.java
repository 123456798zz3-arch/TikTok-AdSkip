package app.adskip;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Вставка по одному монтажу, без слов. Пока идёт реклама, картинка вокруг неё стоит: сюжет заморозили, размыли или
 * закрыли фоном. Значит, множество точек кадра замирает в один миг и в один миг оживает. По таким совпадениям видно
 * и начало, и конец, какой бы ни была сама реклама. Второй признак ещё сильнее: после вставки сюжет продолжается
 * с того же кадра, на котором прервался.
 * Кадры идут по 30 в секунду, картинка шириной 40 точек. Время здесь в номерах кадров.
 * Точка лежит в одном числе: красный, зелёный и синий по десять бит. Так три цвета сравниваются за одно действие.
 */
final class Montage {
    static final int W = 40;
    /** Насколько точка дрожит от сжатия и насколько отличается чужая картинка. */
    private static final int STILL = lift(7), LOOSE = lift(9), CHANGE = lift(12), SHARP = lift(24);
    private static final int GUARD = 1 << 29 | 1 << 19 | 1 << 9;
    /**
     * Какая часть неподвижного вокруг плашки должна остаться на месте, пока идёт вставка. Меньшая доля прощает помехи, но если
     * половина кадра стоит и без вставки, край уезжает в сюжет. Большая ловит кадр, на котором сюжет замер.
     */
    private static final double[] KEEP = {.55, .96};
    /** Сколько точек на месте плашки может сменить сам сюжет, пока её нет: спокойный и подвижный. */
    private static final double QUIET = .1, BUSY = .35;
    /** Замирания ищем по каждому третьему кадру. Длины в этих шагах: от 1,2 до 22 с. */
    private static final int STEP = 3, SHORT = 12, LONG = 220;

    interface Strip {
        /** Картинка кадра. */
        int[] at(int mark);
    }

    static final class Find {
        /** Первый кадр вставки и первый кадр после неё. */
        int from, to;
        /** Вставка стоит в самом начале или в самом конце ролика. */
        boolean head, tail;
        /** Доля точек, которые замерли и ожили вместе, и доля всех неподвижных. */
        double votes, quiet;
        /** С каждой стороны: доля кадра, которую заняло чужое, насколько плотно и сколько изменилось вокруг. */
        double area0 = 1, fill0, loose0, area1 = 1, fill1, loose1;
        /** Рамка плашки и насколько рамки с двух сторон совпали. */
        int x0, y0, x1 = W, y1;
        double match;
        /** Отличие последнего кадра сюжета до вставки от первого после неё. 1, если одной стороны нет. */
        double gap = 1;
        /** То же для найденных краёв, даже если пары кадров не нашлось. */
        double step = 1;
        /** Движение сюжета до и после, вокруг плашки во время вставки, внутри плашки. */
        double before, after, inside, life;
        int scenes;
        /** Собрано из нескольких сцен подряд. Найдено только по продолжению сюжета. По точкам, вернувшимся к прежнему виду. */
        boolean chain, resumed, returned;
        /** Края нашёл текст, а не монтаж. Тогда здесь и его уверенность: сумма баллов за слова и как найдены края. */
        boolean told, exact, paused;
        double sum;
        /** Края взяты по точкам, которые рядом двигались, а не по всем неподвижным. */
        boolean live;
        /** Похож ли фон вставки на размытый или затемнённый сюжет. */
        double kin;
        /** На какой доле кадра под вставкой виден сюжет до и после неё, и сколько от его яркости осталось. */
        double under0, under1, gain = 1;
        /** Какой части плашки ещё не видно через полсекунды после начала или уже не видно за полсекунды до конца. */
        double idle;
        /**
         * Насколько верны сами края. drift: у края внутри вставки сюжет ещё шёл, значит, край стоит в сюжете. fore: за краем на
         * месте плашки что-то разом сменилось, а вокруг ничего, значит, там ещё реклама. snap: на самом крае плашка появляется
         * или пропадает разом. late: какой её части не видно сразу за краем.
         */
        double drift, fore, snap, late;
        /** Это просто крайняя сцена ролика: своего края у плашки не видно. */
        boolean outer;
        /** Сколько на плашке каждого из 64 цветов. */
        final int[] tones = new int[64];

        double length() {
            return (to - from) / 30.0;
        }

        /** Похоже на вставку уже по одному монтажу. */
        boolean strong() {
            double area = Math.min(area0, area1);
            return quiet >= .85 && inside <= .03 && area >= .05 && area <= .7 && (gap < .3 || head || tail) && to - from >= 45;
        }
    }

    private final Strip film;
    private final int from, to, cells, rows;
    private final boolean head, tail;

    /** Непрерывный кусок ролика. head и tail: он начинается с начала ролика и доходит до конца. */
    Montage(Strip film, int from, int to, boolean head, boolean tail) {
        this.film = film;
        this.from = from;
        this.to = to;
        this.head = head;
        this.tail = tail;
        cells = film.at(from).length;
        rows = cells / W;
    }

    /** Добавляет, сколько точек каждого цвета: по четыре ступени красного, зелёного и синего. */
    private static void tones(int[] x, int[] mask, int[] to) {
        for (int c = 0; c < x.length; c++) if (mask == null || mask[c] != 0) to[x[c] >>> 26 << 4 | (x[c] >>> 16 & 3) << 2 | x[c] >>> 6 & 3]++;
    }

    /** Облик ролика по секундам. По нему видно, выделяется ли вставка: в обзоре меню или инфографике стоит на месте всё. */
    static final class Style {
        /** Сколько точек простояло две секунды. Отрицательное: эта секунда ещё не разобрана. */
        private final double[] rest;
        /** Какие точки за эти две секунды сменились, по биту на точку. */
        private final long[][] moved;
        private final int[][] tones;
        private int cells;

        Style(int frames) {
            rest = new double[Math.max(1, frames / 30)];
            tones = new int[rest.length][];
            moved = new long[rest.length][];
            Arrays.fill(rest, -1);
        }

        /** Разбирает новые секунды куска. */
        void learn(Strip film, int from, int to, int total) {
            for (int s = (from + 29) / 30; s < rest.length && s * 30 < to; s++) {
                if (rest[s] >= 0 || s * 30 + 60 > to && to < total) continue;
                int[] ref = film.at(Math.min(to - 1, s * 30 + 30)), gone = new int[ref.length];
                for (int t = s * 30; t < s * 30 + 60; t += 6) {
                    int[] x = film.at(Math.min(to - 1, t));
                    for (int c = 0; c < gone.length; c++) gone[c] |= differs(x[c], ref[c], STILL);
                }
                cells = gone.length;
                rest[s] = cells - sum(gone);
                moved[s] = new long[cells / 64 + 1];
                for (int c = 0; c < cells; c++) moved[s][c / 64] |= (long) gone[c] << c;
                tones(film.at(Math.min(to - 1, s * 30 + 15)), null, tones[s] = new int[64]);
            }
        }

        /** Насколько неподвижен остальной ролик и насколько чужие в нём цвета плашки. */
        double[] rate(Find f) {
            int a = f.from / 30 - 1, b = f.to / 30 + 1, n = 0;
            double usual = 0, both = 0;
            int[] there = new int[64];
            long[] ever = new long[cells / 64 + 1];
            for (int s = 0; s < rest.length; s++) {
                if (s >= a && s <= b || rest[s] < 0) continue;
                usual += rest[s];
                for (int i = 0; i < ever.length; i++) ever[i] |= moved[s][i];
                for (int k = 0; k < 64; k++) there[k] += tones[s][k];
                n++;
            }
            if (n < 4) return new double[2];
            double x = Math.max(1, sum(f.tones)), y = Math.max(1, sum(there));
            for (int k = 0; k < 64; k++) both += Math.min(f.tones[k] / x, there[k] / y);
            // Поля вокруг фильма стоят весь ролик и о самом сюжете ничего не говорят.
            int live = 0;
            for (long i : ever) live += Long.bitCount(i);
            int always = live < cells / 10 ? 0 : cells - live;
            return new double[]{(usual / n - always) / (cells - always), 1 - both};
        }
    }

    /** Готовит порог для сравнения сразу трёх цветов. */
    private static int lift(int limit) {
        return limit * (1 << 20 | 1 << 10 | 1) + (1 << 29 | 1 << 19 | 1 << 9);
    }

    static int[] pack(byte[] rgb) {
        int[] out = new int[rgb.length / 3];
        for (int c = 0, i = 0; c < out.length; c++, i += 3) out[c] = (rgb[i] & 255) << 20 | (rgb[i + 1] & 255) << 10 | rgb[i + 2] & 255;
        return out;
    }

    static byte[] unpack(int[] image) {
        byte[] out = new byte[image.length * 3];
        for (int c = 0, i = 0; c < image.length; c++, i += 3) {
            out[i] = (byte) (image[c] >>> 20);
            out[i + 1] = (byte) (image[c] >>> 10);
            out[i + 2] = (byte) image[c];
        }
        return out;
    }

    /** 1, если хоть один цвет отличается сильнее порога, иначе 0. Без ветвлений, поэтому процессор считает по несколько точек. */
    private static int differs(int a, int b, int lift) {
        return ((a + lift - b & b + lift - a & GUARD) - GUARD) >>> 31;
    }

    private int[] at(int mark) {
        return film.at(Math.max(from, Math.min(to - 1, mark)));
    }

    /**
     * Сколько мест, похожих на вставку, приходится на минуту, кроме самого места f и его повторов. В мультике или обзоре меню их
     * много, вставка обычно одна. strong: такие места всего ролика, длинные впереди.
     */
    static double crowd(List<Find> strong, Find f, List<Find> twins, double duration) {
        List<Find> apart = new ArrayList<>();
        for (Find x : strong) {
            boolean free = (x.to <= f.from || x.from >= f.to) && !twins.contains(x);
            for (Find y : apart) free &= Math.min(x.to, y.to) - Math.max(x.from, y.from) < (x.to - x.from) * .3;
            if (free) apart.add(x);
        }
        return apart.size() * 60 / Math.max(40, duration);
    }

    /** Приметы места, найденного по тексту. Первым идёт само место с теми краями, что даны, потом с уточнёнными. */
    List<Find> at(double start, double end) {
        int a = Math.max(from, (int) Math.round(start * 30)), b = Math.min(to, (int) Math.round(end * 30));
        List<Find> out = new ArrayList<>();
        if (b - a < 33) return out;
        boolean first = head && a <= from + 6, last = tail && b >= to - 12;
        Find f = new Find();
        f.head = first;
        f.tail = last;
        f.from = first ? from : a;
        f.to = last ? to : b;
        f.told = true;
        if (signs(f)) out.add(f);
        for (Find x : measure(a, b, first, last, new int[cells], 0, out)) add(out, x);
        return out;
    }

    // --- Где много точек замерло и ожило вместе ----------------------------

    List<Find> find() {
        int n = (to - from) / STEP;
        List<Find> out = new ArrayList<>();
        if (n < SHORT + 2) return out;
        int[] began = new int[cells];
        int[] ref = at(from + 1).clone();
        // Отрезки: начало, конец, точка. Всегда неподвижные точки сюда не входят.
        int[] runs = new int[cells * 12];
        int size = 0;
        for (int g = 1; g <= n; g++) {
            int[] x = g < n ? at(from + g * STEP + 1) : null;
            for (int c = 0; c < cells; c++) {
                if (x != null && differs(x[c], ref[c], STILL) == 0) continue;
                int s = began[c], length = g - s;
                if (length >= SHORT && length <= LONG && !(s == 0 && x == null) && !(s == 0 && !head) && !(x == null && !tail)) {
                    if (size + 3 > runs.length) runs = Arrays.copyOf(runs, runs.length * 2);
                    runs[size++] = s;
                    runs[size++] = g;
                    runs[size++] = c;
                }
                if (x == null) continue;
                began[c] = g;
                ref[c] = x[c];
            }
        }
        for (int[] p : peaks(runs, size, n)) measure(out, p, runs, size, n);
        resume(out);
        chain(out);
        returned(out, n);
        int[] jump = jumps();
        swapped(out, jump);
        for (Find f : new ArrayList<>(out)) if (f.idle > .7) tight(out, f);
        outer(out, jump);
        return out;
    }

    /** Сюжет замер раньше, чем появилась плашка, или ожил позже, чем она ушла. Добавляет вариант с краями ровно по плашке. */
    private void tight(List<Find> all, Find f) {
        Find o = new Find();
        o.head = f.head;
        o.tail = f.tail;
        o.returned = f.returned;
        o.from = f.head ? f.from : shown(f, true);
        o.to = f.tail ? f.to : shown(f, false);
        if (o.from - f.from + f.to - o.to >= 9 && o.to - o.from >= 33 && !known(all, o) && signs(o)) all.add(o);
    }

    /** Кадр, с которого на месте плашки уже не сюжет, или кадр после последнего такого. */
    private int shown(Find f, boolean left) {
        int[] clean = at(left ? f.from - 1 : f.to), own = cover(clean, f);
        int total = sum(own), a = left ? f.from : f.to - 1, dir = left ? 1 : -1;
        for (int t = a; t != (f.from + f.to) / 2; t += dir) {
            int[] x = at(t);
            int gone = 0;
            for (int c = 0; c < cells; c++) gone += own[c] & differs(x[c], clean[c], CHANGE);
            if (gone * 8 >= total) return left ? t : t + 1;
        }
        return left ? f.from : f.to;
    }

    // --- Где плашка закрыла неподвижный фон ----------------------------------

    /** Столько прежних видов точки помним. Запоминаем только те, что стояли секунду: плашка внутри меняется чаще. */
    private static final int PAST = 5, STOOD = 10;
    /** На столько шагов раньше могла появиться первая часть плашки: она часто влетает по кускам. */
    private static final int ENTRY = 10;

    /**
     * Точка стояла, сменилась и через несколько секунд стала прежней: её закрывала плашка. Сюжет вокруг может и двигаться.
     * Отрезки те же, что в find: начало, конец, точка.
     */
    private void returned(List<Find> all, int n) {
        int[] ref = at(from + 1).clone(), began = new int[cells];
        int[][] look = new int[PAST][cells], left = new int[PAST][cells];
        int[] runs = new int[cells * 6];
        int size = 0;
        for (int k = 0; k < PAST; k++) Arrays.fill(left[k], -1);
        for (int g = 1; g < n; g++) {
            int[] x = at(from + g * STEP + 1);
            for (int c = 0; c < cells; c++) {
                boolean moved = differs(x[c], ref[c], STILL) != 0;
                int still = g - began[c];
                // Новый вид держится 0,3 с: сверяем его с прежними.
                if (!moved && still == 3) for (int k = 0; k < PAST && left[k][c] >= 0; k++) {
                    int s = left[k][c], length = began[c] - s;
                    if (length > LONG) break;
                    if (length < SHORT || differs(x[c], look[k][c], LOOSE) != 0) continue;
                    if (size + 3 > runs.length) runs = Arrays.copyOf(runs, runs.length * 2);
                    runs[size++] = s;
                    runs[size++] = began[c];
                    runs[size++] = c;
                    break;
                }
                if (!moved) continue;
                if (still >= STOOD) {
                    for (int k = PAST - 1; k > 0; k--) {
                        look[k][c] = look[k - 1][c];
                        left[k][c] = left[k - 1][c];
                    }
                    look[0][c] = ref[c];
                    left[0][c] = g;
                }
                began[c] = g;
                ref[c] = x[c];
            }
        }
        // Плашка появилась сразу или влетела по кускам. Верны оба варианта, выбирают из них приметы краёв.
        for (int[] p : peaks(runs, size, n)) for (int entry : new int[]{2, ENTRY}) {
            int[] own = new int[cells];
            for (int i = 0; i < size; i += 3) if (runs[i] >= p[0] - entry && runs[i] <= p[0] + 2 && Math.abs(runs[i + 1] - p[1]) <= 2) own[runs[i + 2]] = 1;
            if (entry == ENTRY && sum(own) < p[2] * 1.2) break;
            Find f = new Find();
            f.returned = true;
            f.votes = (double) p[2] / cells;
            f.from = change(from + p[0] * STEP + 1, entry * STEP, own, true);
            f.to = change(from + p[1] * STEP + 1, 2 * STEP, own, false);
            if (f.to - f.from >= 33 && !known(all, f) && signs(f)) all.add(f);
        }
    }

    /** Точный кадр, на котором плашка начала закрывать картинку (on) или полностью ушла. Ищем не дальше wide кадров от near. */
    private int change(int near, int wide, int[] own, boolean on) {
        int[] clean = at(on ? near - wide - 1 : near + wide + 1);
        int total = sum(own);
        for (int k = -wide; k <= 2 * STEP; k++) {
            int t = on ? near + k : near - k;
            int[] x = at(t);
            int gone = 0;
            for (int c = 0; c < cells; c++) gone += own[c] & differs(x[c], clean[c], CHANGE);
            if (gone * 8 >= total) return on ? t : t + 1;
        }
        return near;
    }

    // --- Где картинка сменилась разом и разом вернулась -----------------------

    /**
     * Плашка появилась и пропала за мгновение, а до и после неё на экране один и тот же кадр. Так видно вставку и там, где сюжет
     * почти стоит и сам: слайд, переписка, медленный наезд камеры.
     */
    private void swapped(List<Find> all, int[] jump) {
        int n = to - from, least = cells / 25;
        List<Integer> ends = new ArrayList<>();
        for (int t = 2; t + 2 < n; t++) if (jump[t] >= least && jump[t] >= jump[t + 1] && calmer(jump, t + 4, t + 13, jump[t], 3)) ends.add(t + 1);
        for (int t = 2; t + 2 < n; t++) {
            if (jump[t] < least || jump[t] < jump[t - 1] || !calmer(jump, t - 13, t - 4, jump[t], 3)) continue;
            int[] clean = at(from + t - 1);
            for (int e : ends) {
                if (e - t < SHORT * STEP) continue;
                if (e - t > LONG * STEP) break;
                int gap = count(clean, at(from + e), LOOSE, cells / 8);
                if (gap >= cells / 8 || count(clean, at(from + (t + e) / 2), CHANGE, least) < least) continue;
                Find f = new Find();
                f.from = from + t;
                f.to = from + e;
                f.from = near(f, true, QUIET);
                f.to = near(f, false, QUIET);
                f.gap = (double) gap / cells;
                if (f.to - f.from >= 33 && !known(all, f) && signs(f)) all.add(f);
                // Дальше сюжет уже шёл. Следующий возврат к этому кадру относится к другому месту.
                break;
            }
        }
    }

    /** Сколько точек сменилось вокруг каждого кадра. */
    private int[] jumps() {
        int[] jump = new int[to - from];
        for (int t = 1; t + 1 < jump.length; t++) jump[t] = count(at(from + t - 1), at(from + t + 1), CHANGE, cells);
        return jump;
    }

    /** На сколько кадров от начала и от конца ролика ищем крайнюю сцену с рекламой. */
    private static final int OUTER = 300;

    /**
     * Реклама в самом конце или в самом начале видна только с одной стороны, а фон под плашкой может и двигаться. Поэтому
     * проверяем каждую крайнюю сцену: от склейки до конца ролика и от начала до склейки. Решают надписи и голос.
     */
    private void outer(List<Find> all, int[] jump) {
        int n = to - from;
        for (int t = 2; t + 2 < n; t++) {
            boolean first = head && t < OUTER, last = tail && t > n - OUTER;
            if (!first && !last || jump[t] < cells / 2 || jump[t] < jump[t - 1] || jump[t] <= jump[t + 1] || !calmer(jump, t - 13, t - 4, jump[t], 2) || !calmer(jump, t + 4, t + 13, jump[t], 2)) continue;
            int cut = from + (count(at(from + t - 1), at(from + t), CHANGE, cells) >= count(at(from + t), at(from + t + 1), CHANGE, cells) ? t : t + 1);
            for (boolean end : new boolean[]{false, true}) {
                if (end ? !last : !first) continue;
                Find f = new Find();
                f.head = !end;
                f.tail = end;
                f.outer = true;
                f.from = end ? cut : from;
                f.to = end ? to : cut;
                if (f.to - f.from >= 33 && !known(all, f) && signs(f)) all.add(f);
            }
        }
    }

    /** На соседних кадрах картинка меняется хотя бы в times раз меньше: это склейка, а не обычное движение. */
    private static boolean calmer(int[] jump, int a, int b, int peak, int times) {
        int sum = 0, count = 0;
        for (int t = Math.max(1, a); t < Math.min(jump.length - 1, b); t++, count++) sum += jump[t];
        return sum * times <= peak * count;
    }

    // --- Где сюжет продолжился с того же кадра ------------------------------

    /** Крупные клетки 4x4: средний цвет. По ним пары кадров сравниваются в двадцать раз быстрее. */
    private byte[][] rough() {
        byte[][] out = new byte[to - from][];
        int high = Math.max(1, rows / 4);
        int[] last = null;
        for (int t = from; t < to; t++) {
            int[] x = at(t);
            if (x == last) {
                out[t - from] = out[t - from - 1];
                continue;
            }
            last = x;
            byte[] d = new byte[10 * high * 3];
            for (int y = 0; y < high; y++) for (int k = 0; k < 10; k++) {
                int r = 0, g = 0, b = 0, size = 0;
                for (int dy = 0; dy < 4 && y * 4 + dy < rows; dy++) {
                    int c = (y * 4 + dy) * W + k * 4, four = x[c] + x[c + 1] + x[c + 2] + x[c + 3];
                    r += four >>> 20;
                    g += four >>> 10 & 1023;
                    b += four & 1023;
                    size += 4;
                }
                int i = (y * 10 + k) * 3;
                d[i] = (byte) (r / size);
                d[i + 1] = (byte) (g / size);
                d[i + 2] = (byte) (b / size);
            }
            out[t - from] = d;
        }
        return out;
    }

    private static int apart(byte[] a, byte[] b, int limit) {
        int sum = 0;
        for (int i = 0; i < a.length; ) {
            for (int stop = Math.min(a.length, i + 30); i < stop; i++) {
                int d = (a[i] & 255) - (b[i] & 255);
                sum += d < 0 ? -d : d;
            }
            if (sum > limit) return sum;
        }
        return sum;
    }

    /** Вставка может двигаться вся целиком. Её выдаёт сюжет: он шёл, прервался и пошёл дальше с того же места. */
    private void resume(List<Find> all) {
        byte[][] d = rough();
        int n = d.length, size = d[0].length;
        double[] ago = new double[n], ahead = new double[n];
        for (int t = 0; t < n; t++) {
            ago[t] = t < 20 ? 0 : (double) apart(d[t], d[t - 20], Integer.MAX_VALUE) / size;
            ahead[t] = t + 20 >= n ? 0 : (double) apart(d[t], d[t + 20], Integer.MAX_VALUE) / size;
        }
        // Быстрый отсев: средний цвет шести частей кадра.
        int[][] tiny = new int[n][];
        for (int t = 0; t < n; t++) tiny[t] = t > 0 && d[t] == d[t - 1] ? tiny[t - 1] : tiny(d[t]);
        List<double[]> pairs = new ArrayList<>();
        for (int i = 20; i < n - 36; i++) {
            if (ago[i] < 3) continue;
            double limit = Math.min(3.5, ago[i] * .4);
            for (int j = i + 36; j < n - 20 && j <= i + 450; j++) {
                if (ahead[j] < 3) continue;
                double most = Math.min(limit, ahead[j] * .4);
                int[] p = tiny[i], q = tiny[j];
                int sum = 0;
                for (int k = 0; k < p.length; k++) sum += Math.abs(p[k] - q[k]);
                if (sum > most * size) continue;
                double g = (double) apart(d[i], d[j], (int) (most * size)) / size;
                if (g > most) continue;
                pairs.add(new double[]{Math.min(ago[i], ahead[j]) / (g + .4), i, j, g});
            }
        }
        pairs.sort((a, b) -> Double.compare(b[0], a[0]));
        List<int[]> kept = new ArrayList<>();
        int room = 6 + n / 300;
        for (double[] p : pairs) {
            int i = (int) p[1], j = (int) p[2];
            boolean old = false;
            for (int[] k : kept) old |= Math.abs(k[0] - i) < 12 && Math.abs(k[1] - j) < 12;
            if (old) continue;
            // Между ними должно быть другое, а не тот же стоящий сюжет.
            int same = 0, count = 0;
            for (int t = i + 5; t < j - 3; t += 5, count++) if (apart(d[t], d[i], (int) (Math.max(3, p[3] * 2.5) * size)) <= Math.max(3, p[3] * 2.5) * size) same++;
            kept.add(new int[]{i, j});
            if (kept.size() > room * 6) break;
            if (same > count * .12) continue;
            for (Find f : all) old |= Math.abs(f.from - from - i - 1) < 9 && Math.abs(f.to - from - j) < 9;
            if (old) continue;
            boolean fresh = false;
            for (Find f : measure(from + i + 1, from + j, false, false, new int[cells], 0, all)) {
                if (f.gap == 1) continue;
                f.resumed = fresh = true;
                add(all, f);
            }
            if (fresh && --room == 0) break;
        }
    }

    private static int[] tiny(byte[] d) {
        int[] out = new int[18];
        int cells = d.length / 3, high = cells / 10;
        for (int c = 0; c < cells; c++) {
            int part = (c / 10 * 3 / Math.max(1, high) * 2 + (c % 10 < 5 ? 0 : 1)) * 3;
            for (int k = 0; k < 3; k++) out[part + k] += d[c * 3 + k] & 255;
        }
        return out;
    }

    /**
     * Внутри одной вставки плашка меняется целиком, и каждая сцена находится отдельно. Если от начала первой до конца
     * второй сюжет не сдвинулся, это одна вставка.
     */
    private void chain(List<Find> all) {
        for (int round = 0, begin = 0; round < 3; round++) {
            List<Find> fresh = new ArrayList<>();
            for (int i = 0; i < all.size(); i++) for (int j = 0; j < all.size(); j++) {
                Find a = all.get(i), b = all.get(j);
                if (i < begin && j < begin || i == j || Math.abs(b.from - a.to) > 15 || b.to - a.from > LONG * STEP || b.to <= a.to) continue;
                boolean old = false;
                for (Find f : all) old |= Math.abs(f.from - a.from) < 9 && Math.abs(f.to - b.to) < 9;
                for (Find f : fresh) old |= Math.abs(f.from - a.from) < 9 && Math.abs(f.to - b.to) < 9;
                if (old) continue;
                // Сюжет после второй сцены должен быть тем же, что до первой. Почти все пары отпадают уже здесь.
                if (!a.head && !b.tail && moved(at(a.from - 1), at(b.to), LOOSE) > .35) continue;
                for (Find u : measure(a.from, b.to, a.head, b.tail, new int[cells], Math.min(a.votes, b.votes), fresh)) {
                    if (!a.head && !b.tail && (u.gap > .15 || u.gap > Math.min(a.gap, b.gap) - .02) || u.quiet < .3) continue;
                    u.chain = true;
                    add(fresh, u);
                }
            }
            begin = all.size();
            all.addAll(fresh);
            if (fresh.isEmpty() || all.size() > 400) return;
        }
    }

    /** Пары «начало, конец», за которые проголосовало больше всего точек. */
    private List<int[]> peaks(int[] runs, int size, int n) {
        Map<Integer, int[]> count = new HashMap<>();
        for (int i = 0; i < size; i += 3) count.computeIfAbsent(runs[i] << 13 | runs[i + 1], k -> new int[1])[0]++;
        List<int[]> all = new ArrayList<>();
        int least = Math.max(24, cells * 4 / 100);
        for (Map.Entry<Integer, int[]> e : count.entrySet()) {
            if (e.getValue()[0] < 4) continue;
            int s = e.getKey() >> 13, t = e.getKey() & 8191, sum = 0;
            for (int ds = -2; ds <= 2; ds++) for (int dt = -2; dt <= 2; dt++) {
                if (s + ds < 0 || t + dt < 0) continue;
                int[] v = count.get(s + ds << 13 | t + dt);
                if (v != null) sum += v[0];
            }
            if (sum >= least) all.add(new int[]{s, t, sum, e.getValue()[0]});
        }
        all.sort((a, b) -> b[2] != a[2] ? b[2] - a[2] : b[3] != a[3] ? b[3] - a[3] : a[0] != b[0] ? a[0] - b[0] : a[1] - b[1]);
        List<int[]> out = new ArrayList<>();
        for (int[] p : all) {
            boolean old = false;
            for (int[] q : out) if (Math.abs(p[0] - q[0]) <= 4 && Math.abs(p[1] - q[1]) <= 4) {
                old = true;
                break;
            }
            if (!old) out.add(p);
            if (out.size() >= 40 + n / 10) break;
        }
        return out;
    }

    // --- Приметы найденного места ------------------------------------------

    /** Чужое на кадре: точки, отличные от чистого кадра, их рамка и сколько таких вокруг неё. В масках 1 значит «да». */
    private static final class Patch {
        int x0, y0, x1, y1, inside, outside;
        int[] own;

        double fill() {
            return (double) inside / Math.max(1, (x1 - x0) * (y1 - y0));
        }
    }

    private void measure(List<Find> out, int[] p, int[] runs, int size, int n) {
        int[] voted = new int[cells];
        for (int i = 0; i < size; i += 3) if (Math.abs(runs[i] - p[0]) <= 2 && Math.abs(runs[i + 1] - p[1]) <= 2) voted[runs[i + 2]] = 1;
        for (Find f : measure(from + p[0] * STEP + 1, p[1] == n ? to : from + p[1] * STEP + 1, p[0] == 0, p[1] == n, voted, (double) p[2] / cells, out)) add(out, f);
    }

    private static void add(List<Find> all, Find f) {
        if (!known(all, f)) all.add(f);
    }

    /** Такие края уже есть. Голоса берём лучшие. */
    private static boolean known(List<Find> all, Find f) {
        for (Find o : all) if (Math.abs(o.from - f.from) <= 1 && Math.abs(o.to - f.to) <= 1 && o.head == f.head && o.tail == f.tail) {
            o.votes = Math.max(o.votes, f.votes);
            return true;
        }
        return false;
    }

    /**
     * a и b: примерные края. Уточняет их до кадра и снимает приметы. Края ищем дважды: по всем неподвижным точкам и только
     * по тем, что рядом двигались. Первое вернее в спокойном сюжете, второе, когда вокруг ролика широкие поля.
     * Края из списка old уже измерены, второй раз приметы не снимаем.
     */
    private List<Find> measure(int a, int b, boolean head, boolean tail, int[] voted, double votes, List<Find> old) {
        int deep = Math.min(28, (b - a) / 3);
        int[] calm = calm(head ? a : a + deep, tail ? b - 1 : b - deep), live = live(calm, voted, a, b);
        int[] pair = head || tail ? null : comeback(a, b, deep);
        List<Find> out = new ArrayList<>();
        for (int[] rest : live == calm ? new int[][]{calm} : new int[][]{calm, live}) for (double keep : KEEP) {
            Find f = measure(a, b, head, tail, deep, rest, keep, pair);
            if (f == null) continue;
            f.votes = votes;
            f.live = rest != calm;
            if (known(old, f) || known(out, f) || !signs(f)) continue;
            out.add(f);
            snug(f, old, out);
        }
        return out;
    }

    /** Тот же вариант, но с краями вплотную к плашке: сюжет под ней мог двигаться и до неё, и после. */
    private void snug(Find f, List<Find> old, List<Find> out) {
        Find o = new Find();
        o.head = f.head;
        o.tail = f.tail;
        o.live = f.live;
        o.votes = f.votes;
        o.from = f.head ? f.from : near(f, true, BUSY);
        o.to = f.tail ? f.to : near(f, false, BUSY);
        if (o.from - f.from + f.to - o.to >= 2 && o.to - o.from >= 33 && !known(old, o) && !known(out, o) && signs(o)) out.add(o);
    }

    /** Точные края места. null: места не получилось. */
    private Find measure(int a, int b, boolean head, boolean tail, int deep, int[] calm, double keep, int[] pair) {
        Find f = new Find();
        f.head = head;
        f.tail = tail;
        // Каждый край отдельно, а если сюжет продолжился с того же кадра, то оба вместе: так точнее.
        f.from = head ? from : edge(a, deep, -1, calm, keep) + 1;
        f.to = tail ? to : edge(b - 1, deep, 1, calm, keep);
        if (f.to - f.from < 33) return null;
        if (!head) f.from = near(f, true, QUIET);
        if (!tail) f.to = near(f, false, QUIET);
        if (f.to - f.from < 33) return null;
        // Пара внутри вставки не годится: плашка на обоих кадрах одна и та же, а сюжет дальше.
        if (pair != null && pair[3] >= Math.min(foreign(at(f.from - 1), a, b, deep), foreign(at(f.to), a, b, deep)) * .5) {
            f.gap = (double) pair[2] / cells;
            f.from = pair[0] + 1;
            f.to = pair[1];
            f.from = near(f, true, QUIET);
            f.to = near(f, false, QUIET);
        }
        return f;
    }

    /** Снимает приметы места с готовыми краями. false: ничего чужого там не видно. */
    private boolean signs(Find f) {
        boolean head = f.head, tail = f.tail;
        int[] ad = at((f.from + f.to) / 2);
        Veil first = head ? null : veil(at(f.from - 1), ad), last = tail ? null : veil(at(f.to), ad);
        Patch left = head ? null : plate(first.look, f), right = tail ? null : plate(last.look, f);
        if (first != null) {
            f.under0 = first.share;
            f.gain = first.gain;
        }
        if (last != null) {
            f.under1 = last.share;
            if (f.under1 > f.under0) f.gain = last.gain;
        }
        if (left != null) {
            f.area0 = (double) left.inside / cells;
            f.fill0 = left.fill();
            f.loose0 = (double) left.outside / cells;
        }
        if (right != null) {
            f.area1 = (double) right.inside / cells;
            f.fill1 = right.fill();
            f.loose1 = (double) right.outside / cells;
        }
        // Сюжет мог замереть и раньше, чем появилась плашка. Вставка начинается с плашки.
        int wait = Math.min(15, (f.to - f.from) / 4);
        f.idle = Math.max(head ? 0 : idle(left.own, first.look, f.from + wait), tail ? 0 : idle(right.own, last.look, f.to - 1 - wait));
        Patch main = left == null ? right : right == null || left.inside > 0 && left.inside + left.outside <= right.inside + right.outside ? left : right;
        if (main == null || main.inside == 0) return false;
        f.x0 = main.x0;
        f.y0 = main.y0;
        f.x1 = main.x1;
        f.y1 = main.y1;
        if (left != null && right != null && left.inside > 0 && right.inside > 0) {
            int w = Math.min(left.x1, right.x1) - Math.max(left.x0, right.x0), h = Math.min(left.y1, right.y1) - Math.max(left.y0, right.y0);
            double both = w > 0 && h > 0 ? w * h : 0, one = (left.x1 - left.x0) * (left.y1 - left.y0), two = (right.x1 - right.x0) * (right.y1 - right.y0);
            f.match = both / (one + two - both);
        }
        if (!head && !tail) f.step = (double) count(at(f.from - 1), at(f.to), LOOSE, cells) / cells;
        int[] own = main.own, rest = new int[cells];
        for (int c = 0; c < cells; c++) rest[c] = 1 - own[c];
        still(f, own);
        for (int t = f.from + 10; t < f.to - 6; t += Math.max(6, (f.to - f.from) / 5)) tones(at(t), own, f.tones);
        f.before = head ? -1 : motion(rest, f.from - 27, f.from - 1);
        f.after = tail ? -1 : motion(rest, f.to, f.to + 26);
        f.inside = motion(rest, f.from + 8, f.to - 5);
        f.life = motion(own, f.from + 8, f.to - 5);
        for (int t = f.from + 18; t < f.to - 9; t += 3) {
            if (moved(at(t), at(t - 9), own, SHARP) < .35) continue;
            f.scenes++;
            t += 18;
        }
        if (left != null) f.kin = kin(at(f.from - 1), at(Math.min(f.from + 15, (f.from + f.to) / 2)), own);
        if (left != null) border(f, true, own, rest, first.look);
        if (right != null) border(f, false, own, rest, last.look);
        if (left != null && right != null) f.snap /= 2;
        return true;
    }

    /** Сколько кадров за краем проверяем, нет ли там ещё рекламы. */
    private static final int BEYOND = 45;

    /** Приметы одного края. own: точки плашки, rest: остальные, clean: сюжет в том виде, в каком он лежит под ней. */
    private void border(Find f, boolean left, int[] own, int[] rest, int[] clean) {
        int dir = left ? 1 : -1, in = left ? f.from : f.to - 1, half = (f.to - f.from) / 2;
        boolean full = sum(rest) < cells / 10;
        if (!full) f.drift = Math.max(f.drift, moved(at(in + dir), at(in + dir * Math.min(14, half)), rest, LOOSE));
        int[] before = at(in - dir), after = at(in + dir);
        f.snap += Math.max(0, moved(before, after, own, CHANGE) - (full ? 0 : moved(before, after, rest, CHANGE)));
        f.late = Math.max(f.late, idle(own, clean, in + dir * Math.min(3, half)));
        if (full) return;
        for (int k = 2; k < BEYOND; k += 3) {
            int t = in - dir * k;
            if (t - 3 < from || t + 3 >= to) break;
            double there = moved(at(t), at(t - 3 * dir), own, CHANGE);
            if (there > f.fore) f.fore = Math.max(f.fore, there - 2 * moved(at(t), at(t - 3 * dir), rest, CHANGE));
        }
    }

    /** Доля точек плашки, на которых в этом кадре ещё виден сюжет. */
    private double idle(int[] own, int[] clean, int mark) {
        int[] x = at(mark);
        int n = 0;
        for (int c = 0; c < cells; c++) n += own[c] & 1 - differs(x[c], clean[c], CHANGE);
        return (double) n / Math.max(1, sum(own));
    }

    /** Точки, которые простояли весь отрезок. */
    private int[] calm(int a, int b) {
        int[] out = new int[cells], ref = at((a + b) / 2);
        Arrays.fill(out, 1);
        for (int t = a; t <= b; t += 3) {
            int[] x = at(t);
            for (int c = 0; c < cells; c++) out[c] &= 1 - differs(x[c], ref[c], STILL);
        }
        return out;
    }

    /** Поля и постоянные рамки стоят всегда и о границах не говорят. Оставляет точки, которые до или после двигались. */
    private int[] live(int[] calm, int[] voted, int a, int b) {
        int[] ref = at((a + b) / 2), out = voted.clone();
        for (int k = 14; k <= 44; k += 6) {
            for (int t : new int[]{a - k, b + k}) {
                if (t < from || t >= to) continue;
                int[] x = at(t);
                for (int c = 0; c < cells; c++) out[c] |= calm[c] & differs(x[c], ref[c], LOOSE);
            }
        }
        return sum(out) < cells / 20 ? calm : out;
    }

    private static int sum(int[] mask) {
        int n = 0;
        for (int m : mask) n += m;
        return n;
    }

    /** Каким сюжет виден под вставкой. Его часто затемняют и размывают, чтобы плашку было лучше видно. */
    private static final class Veil {
        /** Чистый кадр в том же виде, в каком он лежит под плашкой. */
        int[] look;
        double gain = 1, share;
    }

    /** Размытие в точках, по которому узнаём сюжет. */
    private static final int[] BLUR = {0, 3, 7};
    /** На сколько ступеней яркости крупная клетка может отличаться от ожидаемой. */
    private static final double FIT = 7;

    /**
     * Ищет, как чистый кадр превратился в фон вставки: яркость умножили и сдвинули, картинку размыли. Плашка в это правило
     * не укладывается, поэтому считаем по той части клеток, где правило выполняется, и начинаем с разных краёв кадра.
     */
    private Veil veil(int[] clean, int[] ad) {
        Veil out = new Veil();
        out.look = clean;
        int high = rows / 4, n = high * 10;
        double[] y = blocks(ad, high);
        double best = 0, shift = 0;
        int blur = 0;
        for (int r : BLUR) {
            double[] x = blocks(r == 0 ? clean : soft(clean, r), high);
            if (r == 0) {
                // Сюжет просто замер.
                out.share = share(x, y, 1, 0);
                if (out.share >= .5) return out;
                best = out.share + .08;
            }
            for (int part = 0; part < 6; part++) {
                double g = 1, o = 0;
                boolean ok = true;
                for (int round = 0; round < 5 && ok; round++) {
                    double sx = 0, sy = 0, xx = 0, xy = 0;
                    int k = 0;
                    for (int i = 0; i < n; i++) {
                        int row = i / 10, col = i % 10;
                        boolean in = round > 0 ? Math.abs(y[i] - g * x[i] - o) <= FIT * (round < 3 ? 2 : 1)
                            : part == 0 || part == 1 && row < high / 3 || part == 2 && row >= high * 2 / 3 || part == 3 && col < 3 || part == 4 && col > 6
                            || part == 5 && (row < high / 4 || row >= high * 3 / 4 || col < 2 || col > 7);
                        if (!in) continue;
                        k++;
                        sx += x[i];
                        sy += y[i];
                        xx += x[i] * x[i];
                        xy += x[i] * y[i];
                    }
                    double v = k == 0 ? 0 : xx - sx * sx / k;
                    // На ровном фоне подойдёт любое правило.
                    if (k < n / 8 || v < k * 25) ok = false;
                    else {
                        g = (xy - sx * sy / k) / v;
                        o = (sy - g * sx) / k;
                        ok = g > .12 && g < 1.2;
                    }
                }
                if (!ok) continue;
                double s = share(x, y, g, o) - (r == 0 ? 0 : .03);
                if (s <= best) continue;
                best = s;
                blur = r;
                shift = o;
                out.gain = g;
                out.share = s;
            }
        }
        if (out.gain != 1 || blur != 0) out.look = paint(blur == 0 ? clean : soft(clean, blur), ad, out.gain, shift);
        return out;
    }

    /** Доля клеток, где правило выполняется. Ровные места ничего не доказывают, поэтому без разброса яркости доля меньше. */
    private static double share(double[] x, double[] y, double g, double o) {
        double sy = 0, yy = 0;
        int k = 0;
        for (int i = 0; i < x.length; i++) if (Math.abs(y[i] - g * x[i] - o) <= FIT) {
            k++;
            sy += y[i];
            yy += y[i] * y[i];
        }
        if (k == 0) return 0;
        double spread = Math.sqrt(Math.max(0, yy / k - sy * sy / k / k));
        return (double) k / x.length * Math.min(1, spread / 12);
    }

    /** Средняя яркость клеток 4x4. */
    private static double[] blocks(int[] x, int high) {
        double[] out = new double[high * 10];
        for (int c = 0; c < high * 4 * W; c++) out[c / W / 4 * 10 + c % W / 4] += light(x[c]);
        for (int i = 0; i < out.length; i++) out[i] /= 64;
        return out;
    }

    /** Размытый кадр: каждая точка становится средним квадрата вокруг. */
    private int[] soft(int[] x, int r) {
        int[] out = new int[cells];
        int[][] sum = new int[3][(W + 1) * (rows + 1)];
        for (int k = 0; k < 3; k++) for (int y = 0; y < rows; y++) for (int q = 0, line = 0; q < W; q++) {
            line += x[y * W + q] >>> 20 - 10 * k & 255;
            sum[k][(y + 1) * (W + 1) + q + 1] = sum[k][y * (W + 1) + q + 1] + line;
        }
        for (int y = 0; y < rows; y++) {
            int y0 = Math.max(0, y - r) * (W + 1), y1 = Math.min(rows, y + r + 1) * (W + 1);
            for (int q = 0; q < W; q++) {
                int x0 = Math.max(0, q - r), x1 = Math.min(W, q + r + 1), size = (x1 - x0) * (y1 - y0) / (W + 1), v = 0;
                for (int k = 0; k < 3; k++) v = v << 10 | (sum[k][y1 + x1] - sum[k][y0 + x1] - sum[k][y1 + x0] + sum[k][y0 + x0]) / size;
                out[y * W + q] = v;
            }
        }
        return out;
    }

    /** Меняет яркость кадра. Затемнять могли и цветным, поэтому сдвиг у каждого цвета свой. */
    private int[] paint(int[] x, int[] ad, double g, double o) {
        double[] shift = new double[3];
        int k = 0;
        for (int c = 0; c < cells; c++) {
            if (Math.abs(light(ad[c]) / 4.0 - g * light(x[c]) / 4 - o) > FIT * 1.5) continue;
            k++;
            for (int i = 0; i < 3; i++) shift[i] += (ad[c] >>> 20 - 10 * i & 255) - g * (x[c] >>> 20 - 10 * i & 255);
        }
        int[] out = new int[cells];
        for (int c = 0; c < cells; c++) {
            int v = 0;
            for (int i = 0; i < 3; i++) v = v << 10 | (int) Math.max(0, Math.min(255, g * (x[c] >>> 20 - 10 * i & 255) + (k == 0 ? o : shift[i] / k)));
            out[c] = v;
        }
        return out;
    }

    /** Насколько совпадает содержимое двух мест: доля точек плашки, одинаковых на четырёх кадрах. 0, если и сюжет вокруг тот же. */
    double twin(Find a, Find b) {
        int long0 = a.to - a.from, long1 = b.to - b.from, all = Math.max(1, (a.x1 - a.x0) * (a.y1 - a.y0));
        if (Math.abs(long0 - long1) > 6 || Math.min(a.to, b.to) > Math.max(a.from, b.from)) return 0;
        // Ролик, который просто повторяется целиком, не считается.
        if (!a.head && !b.head && count(at(a.from - 12), at(b.from - 12), LOOSE, cells) < cells * .4) return 0;
        if (!a.tail && !b.tail && count(at(a.to + 12), at(b.to + 12), LOOSE, cells) < cells * .4) return 0;
        double best = 0;
        for (int shift : new int[]{0, -1, 1, -2, 2, -3, 3}) {
            if (shift != 0 && (best > .9 || best < .3)) break;
            int same = 0;
            double sum = 0, square = 0;
            for (int part = 1; part <= 4; part++) {
                int[] x = at(a.from + long0 * part / 5), y = at(b.from + long0 * part / 5 + shift);
                for (int v = a.y0; v < a.y1; v++) for (int q = a.x0; q < a.x1; q++) {
                    int c = v * W + q, l = light(x[c]) / 4;
                    same += 1 - differs(x[c], y[c], CHANGE);
                    sum += l;
                    square += (double) l * l;
                }
            }
            double spread = Math.sqrt(Math.max(0, square / all / 4 - sum * sum / all / all / 16));
            best = Math.max(best, (double) same / all / 4 * Math.min(1, spread / 15));
        }
        return best;
    }

    /** Что на вставке закрывает чистый кадр: точки, непохожие на него хотя бы треть времени. */
    private int[] cover(int[] clean, Find f) {
        int[] other = new int[cells];
        int count = 0, step = Math.max(3, (f.to - f.from) / 16);
        for (int t = f.from + 6; t < f.to - 5; t += step, count++) {
            int[] x = at(t);
            for (int c = 0; c < cells; c++) other[c] += differs(x[c], clean[c], CHANGE);
        }
        int least = Math.max(1, (count + 2) / 3);
        for (int c = 0; c < cells; c++) other[c] = other[c] >= least ? 1 : 0;
        return other;
    }

    private Patch plate(int[] clean, Find f) {
        Patch p = new Patch();
        p.own = cover(clean, f);
        int all = sum(p.own);
        if (all == 0) return p;
        int[] box = blob(p.own);
        p.x0 = box[0];
        p.y0 = box[1];
        p.x1 = box[2];
        p.y1 = box[3];
        for (int y = p.y0; y < p.y1; y++) for (int x = p.x0; x < p.x1; x++) p.inside += p.own[y * W + x];
        p.outside = all - p.inside;
        return p;
    }

    /** Идёт от вставки наружу, пока неподвижное вокруг плашки остаётся на месте. Ответ: последний кадр, где сюжет ещё стоит. */
    private int edge(int near, int deep, int dir, int[] calm, double keep) {
        int total = sum(calm), start = near - dir * deep, out = start;
        int[] ref = at(start);
        for (int k = 0; k <= deep + 12; k++) {
            int t = start + dir * k;
            if (t < from || t >= to) break;
            int[] x = at(t);
            int gone = 0;
            for (int c = 0; c < cells; c++) gone += calm[c] & differs(x[c], ref[c], LOOSE);
            if (total - gone < total * keep) break;
            out = t;
        }
        // Плашка видна и здесь: сюжет сменился вместе с ней, а не замер под ней.
        return count(at(out), ref, CHANGE, cells) < cells / 50 ? outside(out + dir, dir) : out;
    }

    /** Вставка сменяет сюжет целиком. Если это не мгновенная склейка, а наплыв, выходим из него. */
    private int outside(int t, int dir) {
        for (int k = 0; k < 10; k++, t += dir) {
            if (t + 3 * dir < from || t + 3 * dir >= to) break;
            double now = moved(at(t), at(t + dir), STILL), later = moved(at(t + 2 * dir), at(t + 3 * dir), STILL);
            if (now < .5 || now < later * 1.4 + .1) break;
        }
        return Math.max(from, Math.min(to - 1, t));
    }

    /** Сюжет мог стоять и до плашки. Подходит к ней, пока её место ещё занято сюжетом: сменилось не больше most его точек. */
    private int near(Find f, boolean left, double most) {
        int t = left ? f.from - 1 : f.to, dir = left ? 1 : -1, stop = (f.from + f.to) / 2;
        int[] clean = at(t), own = cover(clean, f);
        int size = sum(own);
        while (t != stop && size > 0) {
            int[] x = at(t + dir);
            int gone = 0;
            for (int c = 0; c < cells; c++) gone += own[c] & differs(x[c], clean[c], LOOSE);
            if (gone > size * most) break;
            t += dir;
        }
        return left ? t + 1 : t;
    }

    /**
     * Самая близкая пара чистых кадров по обе стороны. Если они почти одинаковы, сюжет продолжился с того же места, и края
     * вставки известны точно. Чистый кадр сильнее непохож на вставку, чем кадр внутри неё: это тоже учитываем.
     * Ответ: последний кадр до, первый после, на сколько точек они отличаются и насколько непохожи на вставку. null: пары нет.
     */
    private int[] comeback(int a, int b, int deep) {
        int lo = Math.max(from, a - 14), hi = Math.min(to - 1, b + 12), least = Math.max(20, cells * 2 / 100);
        int[] after = new int[hi - b + deep + 1], best = null;
        for (int j = b - deep; j <= hi; j++) after[j - b + deep] = foreign(at(j), a, b, deep);
        int top = cells, wide = a + deep - lo + 1;
        int[] before = new int[wide];
        for (int i = 0; i < wide; i++) before[i] = foreign(at(lo + i), a, b, deep);
        // Сначала каждая вторая пара кадров, потом соседние с лучшей: сюжет за одну тридцатую меняется мало.
        for (int round = 0; round < 2; round++) {
            int i0 = lo, i1 = a + deep, j0 = b - deep, j1 = hi, step = 2;
            if (round > 0) {
                if (best == null) return null;
                i0 = Math.max(i0, best[0] - 2);
                i1 = Math.min(i1, best[0] + 2);
                j0 = Math.max(j0, best[1] - 2);
                j1 = Math.min(j1, best[1] + 2);
                step = 1;
            }
            for (int i = i0; i <= i1; i += step) {
                int near = before[i - lo];
                if (near < least) continue;
                int[] x = at(i);
                for (int j = j1; j >= j0; j -= step) {
                    int far = after[j - b + deep];
                    if (far < least) continue;
                    int bonus = Math.min(near, far) * 7 / 10, limit = Math.min(cells * 35 / 100, top + bonus);
                    if (limit <= 0) continue;
                    int d = count(x, at(j), LOOSE, limit);
                    if (d >= limit) continue;
                    top = d - bonus;
                    best = new int[]{i, j, d, Math.min(near, far)};
                }
            }
        }
        double speed = Math.max(moved(at(best[0] - 1), at(best[0]), LOOSE), moved(at(best[1]), at(best[1] + 1), LOOSE));
        return best[2] > cells * Math.max(.12, Math.min(.35, speed * 1.5)) ? null : best;
    }

    /** На сколько точек кадр непохож на самую похожую из трёх картинок вставки. */
    private int foreign(int[] x, int a, int b, int deep) {
        int least = count(x, at((a + b) / 2), CHANGE, cells);
        least = Math.min(least, count(x, at(a + deep), CHANGE, least));
        return Math.min(least, count(x, at(b - deep), CHANGE, least));
    }

    /** Сколько точек отличается. Если уже набралось limit, дальше может не считать. */
    private int count(int[] a, int[] b, int lift, int limit) {
        int n = 0;
        for (int part = 0; part < cells && n < limit; part += 400) {
            int stop = Math.min(cells, part + 400);
            for (int c = part; c < stop; c++) n += differs(a[c], b[c], lift);
        }
        return n;
    }

    /** Доля неподвижных точек вне плашки за всю вставку. */
    private void still(Find f, int[] own) {
        int a = f.from + 8, b = f.to - 5;
        int[] ref = at((a + b) / 2), gone = new int[cells];
        for (int t = a; t <= b; t += 6) {
            int[] x = at(t);
            for (int c = 0; c < cells; c++) gone[c] |= differs(x[c], ref[c], STILL);
        }
        int rest = cells - sum(own), left = 0;
        for (int c = 0; c < cells; c++) left += gone[c] & 1 - own[c];
        f.quiet = rest < cells / 10 ? 1 - (double) sum(gone) / cells : 1 - (double) left / rest;
    }

    /** Доля изменившихся точек кадра. */
    private double moved(int[] a, int[] b, int lift) {
        return (double) count(a, b, lift, cells) / cells;
    }

    /** То же среди точек маски. */
    private double moved(int[] a, int[] b, int[] mask, int lift) {
        int n = 0;
        for (int c = 0; c < cells; c++) n += mask[c] & differs(a[c], b[c], lift);
        return (double) n / Math.max(1, sum(mask));
    }

    /** Сколько точек маски меняется за 0,3 с, в среднем по отрезку. -1: отрезка нет. */
    private double motion(int[] mask, int start, int stop) {
        double sum = 0;
        int count = 0;
        for (int t = Math.max(from, start) + 9; t <= Math.min(to - 1, stop); t += 6) {
            sum += moved(at(t), at(t - 9), mask, STILL);
            count++;
        }
        return count == 0 ? -1 : sum / count;
    }

    private static int light(int c) {
        return (c >>> 20) + 2 * (c >>> 10 & 1023) + (c & 1023);
    }

    /** Насколько яркость фона повторяет сюжет: крупные клетки 4x4 вне плашки, коэффициент корреляции. */
    private double kin(int[] story, int[] ad, int[] own) {
        double sx = 0, sy = 0, xx = 0, yy = 0, xy = 0;
        int n = 0;
        boolean most = sum(own) >= cells * .8;
        for (int y = 0; y + 4 <= rows; y += 4) for (int x = 0; x + 4 <= W; x += 4) {
            int p = 0, q = 0, hidden = 0;
            for (int dy = 0; dy < 4; dy++) for (int dx = 0; dx < 4; dx++) {
                int c = (y + dy) * W + x + dx;
                hidden += own[c];
                p += light(story[c]);
                q += light(ad[c]);
            }
            if (hidden > 8 && !most) continue;
            n++;
            sx += p;
            sy += q;
            xx += (double) p * p;
            yy += (double) q * q;
            xy += (double) p * q;
        }
        if (n < 12) return 0;
        double vx = xx - sx * sx / n, vy = yy - sy * sy / n;
        return vx < 1 || vy < 1 ? 0 : (xy - sx * sy / n) / Math.sqrt(vx * vy);
    }

    /** Самая большая связная область: рамка и размер. Точки через одну тоже считаются соседями. */
    private int[] blob(int[] mask) {
        int[] left = mask.clone(), stack = new int[cells], best = null;
        for (int c = 0; c < cells; c++) {
            if (left[c] == 0) continue;
            int top = 0, size = 0, x0 = W, y0 = rows, x1 = 0, y1 = 0;
            stack[top++] = c;
            left[c] = 0;
            while (top > 0) {
                int k = stack[--top], x = k % W, y = k / W;
                size++;
                x0 = Math.min(x0, x);
                x1 = Math.max(x1, x + 1);
                y0 = Math.min(y0, y);
                y1 = Math.max(y1, y + 1);
                for (int v = Math.max(0, y - 2), stop = Math.min(rows - 1, y + 2); v <= stop; v++)
                    for (int q = v * W + Math.max(0, x - 2), end = v * W + Math.min(W - 1, x + 2); q <= end; q++) if (left[q] != 0) {
                        left[q] = 0;
                        stack[top++] = q;
                    }
            }
            if (best == null || size > best[4]) best = new int[]{x0, y0, x1, y1, size};
        }
        return best;
    }
}
