package app.adskip;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Когда мод перематывает, а когда нет. Плеер изображает простая модель: идёт вперёд и слушается перемотки. */
public class PlayerTest {
    static int bad, all;
    static final long LENGTH = 40_000;

    static Bounds.Seg seg(double a, double b, boolean paused) {
        return new Bounds.Seg(a, b, 5, paused, true, "", new ArrayList<>());
    }

    /** Модель плеера: шаг вызова, задержка перемотки, привязка к ключевому кадру. */
    static class Tv {
        final Player p = new Player();
        long now = 1000, pos, step = 100, delay, pending = -1, at;
        int state = 3;
        boolean exact = true;
        long due;
        Bounds.Seg soon;
        List<Bounds.Seg> found = new ArrayList<>();
        Bounds.Seg draft;
        final List<String> jumps = new ArrayList<>();
        double inside;
        // exact: плеер умеет звать нас в назначенный миг. Без этого остаётся только обычный шаг.
        int skips;

        void run(long ms) {
            for (long end = now + ms; now < end; ) {
                long next = now + step;
                if (soon != null && due > now && due < next) {
                    long d = due - now;
                    now += d; if (state == 3) pos += d;
                    long to = p.due(now, pos, LENGTH, soon);
                    if (p.skipped != null) skips++;
                    if (to >= 0) { jumps.add(pos + ">" + to); if (delay == 0) pos = to; else { pending = to; at = now + delay; } }
                    for (Bounds.Seg s : found) if (state == 3 && pos > s.start * 1000 && pos < s.end * 1000) inside += d;
                }
                soon = null;
                long rest = next - now;
                now = next;
                if (state == 3) pos += rest;
                if (pending >= 0 && now >= at) { pos = pending; pending = -1; }
                if (pos >= LENGTH) pos -= LENGTH;
                long to = p.tick(now, state, pos, LENGTH, found, draft);
                if (exact && p.soon != null) { soon = p.soon; due = now + Math.max(1, p.wait); }
                if (p.skipped != null) skips++;
                if (to >= 0) {
                    jumps.add(pos + ">" + to);
                    if (delay == 0) pos = to; else { pending = to; at = now + delay; }
                }
                for (Bounds.Seg s : found) if (state == 3 && pos > s.start * 1000 && pos < s.end * 1000) inside += step;
            }
        }
    }

    static void check(String name, boolean ok, Object got) {
        all++;
        if (!ok) { bad++; System.out.println("НЕТ  " + name + ": " + got); }
    }

    public static void main(String[] a) {
        for (long step : new long[]{16, 50, 100, 200, 300, 500}) for (long delay : new long[]{0, 150, 700}) for (boolean exact : new boolean[]{false, true}) {
            Tv t = new Tv(); t.step = step; t.exact = exact; t.delay = delay; t.found.add(seg(10, 14, false));
            t.run(9_500);
            check("рано не прыгает " + step, t.jumps.isEmpty(), t.jumps);
            t.run(8_000);
            check("одна перемотка, шаг " + step + " задержка " + delay, t.skips == 1, t.jumps);
            check("рекламы видно не больше шага и задержки, шаг " + step, t.inside <= (exact ? 20 : step * 2) + delay + 20, exact + " " + t.inside);
            check("не раньше начала больше чем на 150 мс", Long.parseLong(t.jumps.get(0).split(">")[0]) >= 9_850, t.jumps);
            if (exact) check("первый кадр рекламы не успевает выйти: плеер слушается через 80 мс, шаг " + step, Long.parseLong(t.jumps.get(0).split(">")[0]) <= 9_920, t.jumps);
            t.run(LENGTH);
            check("на втором круге снова одна, шаг " + step + " задержка " + delay, t.skips == 2, t.jumps);
        }
        Tv t = new Tv(); t.found.add(seg(10, 14, false)); t.run(2000); t.pos = 11_500; t.run(5000);
        check("человек сам перемотал внутрь", t.skips == 0, t.jumps);
        t.run(LENGTH);
        check("после круга правило снова действует", t.skips == 1, t.jumps);

        t = new Tv(); t.run(12_000); t.found.add(seg(10, 14, false)); t.run(1000);
        check("ответ пришёл посреди рекламы", t.skips == 1 && t.pos > 14_000, t.jumps);

        t = new Tv(); t.run(13_900); t.found.add(seg(10, 14, false)); t.run(1000);
        check("за треть секунды до конца уже не дёргаем", t.skips == 0, t.jumps);

        t = new Tv(); Bounds.Seg s = seg(10, 14, false); t.found.add(s); t.run(11_000); t.p.giveBack(s); t.run(1000);
        check("вернуть: назад к началу", t.jumps.size() == 2 && t.jumps.get(1).endsWith(">10000"), t.jumps);
        t.run(LENGTH * 2);
        check("возвращённое больше не режем", t.skips == 1, t.jumps);

        t = new Tv(); t.state = 4; t.found.add(seg(0.2, 14, false)); t.run(3000);
        check("на паузе не трогаем", t.jumps.isEmpty(), t.jumps);

        t = new Tv(); t.step = 300; t.draft = seg(10.5, 13, false); t.run(11_000);
        check("черновик перематывается в назначенный миг, а не со следующим шагом", t.jumps.size() == 1 && Long.parseLong(t.jumps.get(0).split(">")[0]) <= 10_500, t.jumps);
        t = new Tv(); t.draft = seg(10.5, 13, false); t.run(11_000);
        check("черновик работает", t.skips == 1, t.jumps);
        t.found.add(seg(10, 14, false)); t.run(3000);
        check("точный ответ после черновика доматывает хвост", t.pos > 14_000 && t.skips <= 2, t.jumps);

        t = new Tv(); s = seg(10.5, 13, false); t.draft = s; t.run(11_000); t.p.giveBack(s); t.found.add(seg(10, 14, false)); t.run(6000);
        check("возвращённый черновик не режем и по точному ответу", t.skips == 1, t.jumps);

        t = new Tv(); t.found.add(seg(35, 40, false)); t.run(LENGTH + 5000);
        check("реклама до самого конца: ролик начинается заново", t.skips == 1 && t.pos < 11_000 && t.jumps.get(0).endsWith(">" + LENGTH), t.jumps);

        t = new Tv(); t.found.add(seg(10, 14, false)); t.found.add(seg(14.1, 18, false)); t.run(16_000);
        check("две подряд", t.skips == 2 && t.pos > 18_000, t.jumps);

        t = new Tv(); t.found.addAll(Arrays.asList(seg(10, 14, false), seg(25, 29, false))); t.run(35_000);
        check("две порознь", t.skips == 2, t.jumps);

        Player p = new Player(); List<Bounds.Seg> f = Collections.singletonList(seg(0, 5, false));
        check("позиция неизвестна", p.tick(1, 3, -1, LENGTH, f, null) == -1, "");
        check("длина неизвестна", p.tick(2, 3, 100, 0, f, null) == -1 && p.tick(3, 3, 100, -1, f, null) == -1, "");
        check("с самого начала", p.tick(4, 3, 100, LENGTH, f, null) == 5015, "");

        t = new Tv(); t.step = 100; t.delay = 100_000; t.found.add(seg(10, 14, false)); t.run(13_000);
        check("плеер не послушался: второй раз не дёргаем", t.skips == 1 && t.jumps.size() == 1, t.jumps);

        for (double[] w : new double[][]{{0, 40}, {.5, 40}, {0, 38}}) {
            t = new Tv(); t.found.add(seg(w[0], w[1], false)); t.run(LENGTH * 2);
            check("реклама весь ролик: не крутим по кругу", t.jumps.isEmpty(), t.jumps);
        }
        t = new Tv(); s = seg(10.5, 13, false); t.draft = s; t.run(11_000); t.p.giveBack(s); t.run(300); t.draft = null; t.found.add(seg(10, 14, false)); t.run(LENGTH * 2);
        check("возвращённое не режем и после нового просмотра", t.skips == 1, t.jumps);
        t = new Tv(); t.found.add(seg(10, 14, false)); t.run(25_000); t.pos = 5_000; t.run(8_000);
        check("отмотал назад до рекламы: снова пропускаем", t.skips == 2, t.jumps);
        for (long step : new long[]{100, 200, 250, 300}) {
            t = new Tv(); t.step = step; t.found.add(seg(36, 40, false)); t.run((LENGTH - 4000) * 5 + 3000);
            check("реклама в конце пропускается каждый круг, шаг " + step, t.skips == 5, t.skips + " " + t.jumps);
        }
        t = new Tv(); t.draft = seg(20, 30, false); t.run(21_000); t.pos = 22_000; t.run(3_000);
        check("вернулся внутрь черновика сам: не выкидываем", t.skips == 1, t.jumps);
        t = new Tv(); t.found.add(seg(20, 30, false)); t.run(12_000); t.now += 5_000; t.pos = 24_000; t.run(2_000);
        check("перемотал вперёд на паузе внутрь рекламы", t.skips == 0, t.jumps);
        for (long step : new long[]{900, 1200, 2400, 6000}) {
            t = new Tv(); t.step = step; t.found.add(seg(25.3, 33.3, false)); t.run(39_000);
            check("редкий опрос, раз в " + step + " мс: перематываем точно", t.skips == 1 && t.inside < 300, t.inside + " " + t.jumps);
        }
        Player q = new Player(); f = Collections.singletonList(seg(2, 8, false));
        q.tick(1, 3, 1_000, 8_500, f, null); long there = q.tick(101, 3, 2_000, 8_500, f, null);
        check("короткий ролик, сюжета две с половиной секунды: пропускаем", there == 8_015, there);

        System.out.println((all - bad) + " из " + all);
        if (bad > 0) System.exit(1);
    }
}
