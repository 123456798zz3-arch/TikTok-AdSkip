package app.adskip;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadInfo;
import java.lang.management.ThreadMXBean;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Очередь вместе с настоящими Film, Reader и Scan, поддельные только сеть, декодер и сами сети чтения. Здесь то, что
 * проверка с поддельным роликом не видит: декодер сломался посреди файла, файлы пришли не по порядку, ролик закрыли.
 */
public class QueueTest {
    private static final int FAST = 100, PHONE = 1, MB = 1 << 20;
    private static int good, bad;
    private static volatile boolean hidden;

    private static void check(String name, boolean ok, Object got) {
        if (ok) good++;
        else {
            bad++;
            System.out.println("НЕТ  " + name + ": " + got);
        }
    }

    interface Test {
        boolean ok();
    }

    private static boolean until(long ms, Test t) throws InterruptedException {
        for (long end = System.currentTimeMillis() + ms; System.currentTimeMillis() < end; Thread.sleep(5)) if (t.ok()) return true;
        return t.ok();
    }

    private static Watch queue() {
        hidden = false;
        Load.fail = null;
        TextReader.takes = 5;
        Load.log.clear();
        return new Watch(new Reader(new Reader.Files() {
            public java.nio.ByteBuffer model(String name) {
                return java.nio.ByteBuffer.allocateDirect(1);
            }

            public String[] letters() {
                return new String[1];
            }
        }, 2), () -> hidden);
    }

    private static Clip add(Watch w, String id, int seconds, Clip.Source... files) {
        return w.add(id, seconds, Arrays.asList(files), false, Collections.emptyList());
    }

    /** Ролик из одного исправного файла. */
    private static Clip plain(Watch w, String id, int seconds, int speed) {
        return add(w, id, seconds, Load.file(id, seconds, Load.NEVER, speed, MB));
    }

    private static void want(Watch w, Clip... list) {
        w.want(new ArrayList<>(Arrays.asList(list)), false);
    }

    /** Ролик играет, место воспроизведения в мс. */
    private static void play(Clip c, long at) {
        c.player.tick(System.currentTimeMillis(), Player.PLAYING, at, Math.round(c.length * 1000), Collections.emptyList(), null);
    }

    private static int pages(Clip c) {
        Scan s = c.scan;
        return s == null ? 0 : s.samples().size();
    }

    private static boolean rough(Clip c) {
        Scan s = c.scan;
        return c.over || s != null && s.rough();
    }

    /** Сколько мс процессора заняли потоки мода. */
    private static long busy() {
        ThreadMXBean m = ManagementFactory.getThreadMXBean();
        long sum = 0;
        for (long id : m.getAllThreadIds()) {
            ThreadInfo i = m.getThreadInfo(id);
            if (i != null && i.getThreadName().startsWith("adskip")) sum += m.getThreadCpuTime(id);
        }
        return sum / 1_000_000;
    }

    private static void breaks() throws Exception {
        Watch w = queue();
        Clip a = add(w, "сломан", 40, Load.file("A1", 40, 20, FAST, MB), Load.file("A2", 40, Load.NEVER, FAST, MB)), b = plain(w, "следующий", 30, FAST);
        want(w, a, b);
        check("декодер сломался посреди файла: берём другую версию", until(5000, () -> a.over && b.over) && a.failures == 0 && Load.log.contains("A2"), Load.log + " " + a.failures);
        long was = busy();
        Thread.sleep(500);
        check("после этого процессор свободен", busy() - was < 100, busy() - was);

        // Что нашли до поломки, остаётся и на время повторного просмотра, и после него.
        Bounds.Seg ad = new Bounds.Seg(3, 7, 9, false, true, "", new ArrayList<>());
        Clip half = add(w, "до поломки", 40, Load.file("H1", 40, 20, FAST, MB), Load.file("H2", 40, Load.NEVER, FAST, MB));
        half.found = new ArrayList<>(Collections.singletonList(ad));
        want(w, half);
        boolean[] lost = new boolean[1];
        check("найденное до поломки не пропадает", until(5000, () -> {
            lost[0] |= !half.segments().contains(ad);
            return half.over;
        }) && !lost[0] && half.source == 1 && half.failures == 0, lost[0] + " " + half.source + " " + half.failures);

        Clip c = add(w, "ни кадра", 20, Load.file("C1", 20, 0, FAST, MB), Load.file("C2", 20, Load.NEVER, FAST, MB));
        want(w, c);
        check("ни одного кадра: тоже другая версия", until(5000, () -> c.over) && c.failures == 0 && Load.log.contains("C2"), Load.log + " " + c.failures);

        Clip tail = add(w, "последняя секунда", 40, Load.file("T1", 40, 39, FAST, MB), Load.file("T2", 40, Load.NEVER, FAST, MB));
        want(w, tail);
        check("споткнулся на последней секунде: второй раз не качаем", until(5000, () -> tail.over) && tail.failures == 0 && !Load.log.contains("T2"), Load.log + " " + tail.failures);

        Clip only = add(w, "одна версия", 40, Load.file("D1", 40, 20, FAST, MB)), next = plain(w, "после неё", 30, FAST);
        want(w, only, next);
        check("другой версии нет: бросаем и смотрим следующий", until(5000, () -> only.over && next.over) && only.failures == 1 && next.failures == 0, only.failures);
        w.want(new ArrayList<>(), false);
    }

    private static void order() throws Exception {
        Watch w = queue();
        Clip.Source late = Load.file("B1", 30, Load.NEVER, PHONE, MB);
        Load.slow.put(late, 1500);
        Clip a = plain(w, "короткий", 6, FAST), b = add(w, "второй", 30, late), c = plain(w, "третий", 90, PHONE);
        want(w, a, b, c);
        until(5000, () -> b.data != null || b.film != null);
        long since = System.currentTimeMillis();
        check("файл второго пришёл после третьего: начинаем сразу", until(5000, () -> b.film != null) && System.currentTimeMillis() - since < 500, System.currentTimeMillis() - since);
        w.want(new ArrayList<>(), false);

        Watch v = queue();
        Frames.busy = 1;
        Clip x = plain(v, "на экране", 30, PHONE), y = plain(v, "за ним", 60, PHONE);
        since = System.currentTimeMillis();
        want(v, x, y);
        check("видеоблок был занят один раз", until(8000, () -> x.film != null) && System.currentTimeMillis() - since < 2500, System.currentTimeMillis() - since);
        Frames.busy = 0;
        v.want(new ArrayList<>(), false);
    }

    /** Вернулись к ролику, который дочитан не до конца, а его файл уже закрыт. Следующие не должны из-за него стоять. */
    private static void back(boolean away) throws Exception {
        String how = away ? "после сворачивания: " : "после листания: ";
        Watch w = queue();
        TextReader.takes = 60;
        Clip a = plain(w, "A", 60, FAST), b = plain(w, "B", 30, FAST), c = plain(w, "C", 30, FAST);
        want(w, a);
        until(8000, () -> a.scan != null && a.scan.rough() && pages(a) >= 9);
        if (away) {
            hidden = true;
            Watch.idle = 600;
            Thread.sleep(1200);
            Watch.idle = 20_000;
            hidden = false;
        } else {
            want(w, plain(w, "O", 10, FAST));
            Thread.sleep(300);
            Watch.shift += 31_000;
            Thread.sleep(500);
        }
        check(how + "файл закрыт, прочитанное на месте", a.film == null && pages(a) >= 9, a.film + " " + pages(a));
        want(w, a, b, c);
        play(a, 0);
        check(how + "следующие разобраны", until(8000, () -> rough(b) && rough(c)), pages(b) + " " + pages(c));
        check(how + "и сам ролик дочитан", until(15_000, () -> a.over) && a.failures == 0, pages(a));
        w.want(new ArrayList<>(), false);
    }

    private static void memory() throws Exception {
        Watch w = queue();
        TextReader.takes = 60;
        List<Clip> all = new ArrayList<>();
        for (int i = 0; i < 14; i++) {
            Clip c = add(w, "v" + i, 60, Load.file("v" + i, 60, Load.NEVER, FAST, 4 * MB));
            all.add(c);
            want(w, c);
            until(4000, () -> pages(c) >= 2);
        }
        w.want(new ArrayList<>(), false);
        Watch.shift += 31_000;
        Thread.sleep(700);
        int kept = 0;
        long held = 0;
        java.lang.reflect.Field source = Scan.class.getDeclaredField("source"), data = Film.class.getDeclaredField("data");
        source.setAccessible(true);
        data.setAccessible(true);
        for (Clip c : all) if (c.scan != null) {
            kept++;
            byte[] file = (byte[]) data.get(source.get(c.scan));
            if (file != null) held += file.length;
        }
        check("прочитанное у последних роликов помним", kept >= 10, kept);
        check("а их файлы отпускаем", held == 0 && Frames.alive.get() == 0, held / MB + " МБ, декодеров " + Frames.alive.get());
    }

    private static void complaint() throws Exception {
        Watch w = queue();
        TextReader.takes = 100;
        Clip a = plain(w, "жалоба", 60, FAST), b = plain(w, "долгий", 90, PHONE);
        want(w, a, b);
        until(8000, () -> {
            play(a, 10_000);
            return rough(a) && b.scan != null && pages(a) >= 7;
        });
        Thread.sleep(200);
        long since = System.currentTimeMillis();
        w.explain(a, 4000);
        since = System.currentTimeMillis() - since;
        check("разбор для жалобы не ждёт следующего ролика", since < 1000 && a.report.contains("Разобрано кадров"), since + " мс, " + a.report.length() + " знаков");
        w.want(new ArrayList<>(), false);
    }

    private static void offline() throws Exception {
        Watch w = queue();
        Clip.Source file = Load.file("сеть", 20, Load.NEVER, FAST, MB);
        Load.fail = new java.net.UnknownHostException();
        for (int i = 0; i < 4; i++) {
            Clip c = w.known("сеть");
            if (c == null) c = add(w, "сеть", 20, file);
            Clip now = c;
            want(w, now);
            until(20_000, () -> {
                Watch.shift += 100;
                return now.over;
            });
            Watch.shift += 31_000;
        }
        Load.fail = null;
        check("после долгого обрыва сети ролик можно взять снова", w.known("сеть") == null, "");
        Clip c = add(w, "сеть", 20, file);
        want(w, c);
        check("и он просмотрен", until(5000, () -> c.over) && c.failures == 0, c.failures);
        w.want(new ArrayList<>(), false);
    }

    private static void again() throws Exception {
        Watch w = queue();
        TextReader.takes = 60;
        Bounds.Seg ad = new Bounds.Seg(8, 12, 9, false, true, "", new ArrayList<>()), other = new Bounds.Seg(20, 24, 9, false, true, "", new ArrayList<>());
        Clip.Source file = Load.file("повтор", 60, Load.NEVER, FAST, MB);
        Clip a = add(w, "повтор", 60, file);
        a.found = new ArrayList<>(Arrays.asList(ad, other));
        a.skip(8000, 12_000);
        a.skip(20_000, 24_000);
        a.restore(8000, 12_000);
        a.player.giveBack(ad);
        play(a, 12_000);
        want(w, a);
        until(4000, () -> pages(a) >= 3);
        // TikTok свернули, файл отпустили, а скачать его снова уже нельзя: адреса устарели.
        hidden = true;
        Watch.idle = 600;
        Thread.sleep(1200);
        Watch.idle = 20_000;
        Load.fail = new IOException("ответ 403");
        hidden = false;
        check("файл больше не отдают", until(5000, () -> a.over) && a.failures == 1, a.failures);
        Load.fail = null;
        Watch.shift += 31_000;
        check("ролик пробуем снова", w.known("повтор") == null, "");
        Clip b = add(w, "повтор", 60, file);
        check("найденное не забыто", b.segments().size() == 2, b.segments());
        check("пропущенное и возвращённое тоже", b.touched() && b.skips().contains("20.0-24.0") && b.skips().contains("человек вернул: 8.0-12.0"), b.skips());
        check("то, что человек вернул, не перематываем", jump(b, 7000) == -1, "");
        check("остальное перематываем", jump(b, 19_000) >= 24_000, "");
        w.want(new ArrayList<>(), false);
    }

    /** Куда прыгнет плеер, если играть три секунды с этого места. */
    private static long jump(Clip c, long from) {
        long now = System.currentTimeMillis() + 100_000 + from;
        for (long at = from; at < from + 3000; at += 100, now += 100) {
            long to = c.player.tick(now, Player.PLAYING, at, 60_000, c.segments(), null);
            if (to >= 0) return to;
        }
        return -1;
    }

    /** Случайная работа: листание, сворачивание, сбои сети, декодера и чтения, жалобы. После каждого круга всё должно досматриваться. */
    private static void random(int seed, int rounds) throws Exception {
        Random r = new Random(seed);
        Watch w = queue();
        TextReader.takes = 3;
        Watch.idle = 400;
        Map<String, List<Clip.Source>> files = new HashMap<>();
        Map<String, Integer> length = new HashMap<>();
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 30; i++) {
            int seconds = 5 + r.nextInt(100), versions = 1 + r.nextInt(3);
            List<Clip.Source> list = new ArrayList<>();
            // Последняя версия файла всегда исправна.
            for (int k = 1; k <= versions; k++) list.add(Load.file(i + "." + k, seconds, k == versions || r.nextInt(3) > 0 ? Load.NEVER : r.nextInt(seconds), FAST, 1 << 16));
            ids.add("v" + i);
            files.put("v" + i, list);
            length.put("v" + i, seconds);
        }
        int stuck = 0;
        for (int round = 0; round < rounds && stuck == 0; round++) {
            for (int step = 0; step < 40; step++) {
                String id = ids.get(r.nextInt(ids.size()));
                switch (r.nextInt(12)) {
                    case 0:
                        hidden = true;
                        Thread.sleep(r.nextInt(600));
                        hidden = false;
                        break;
                    case 1:
                        Load.fail = r.nextBoolean() ? new IOException("ответ 403") : new java.net.UnknownHostException();
                        break;
                    case 2:
                    case 3:
                        Load.fail = null;
                        break;
                    case 4:
                        Frames.busy = r.nextInt(3);
                        break;
                    case 5:
                        TextReader.fail = new IllegalStateException("чтение");
                        break;
                    case 6:
                        TextReader.fail = null;
                        break;
                    case 7:
                        if (w.clip(id) != null) w.explain(w.clip(id), 300);
                        break;
                    case 8:
                        if (w.clip(id) != null) w.playing(w.clip(id));
                        break;
                    case 9:
                        Watch.shift += r.nextInt(40_000);
                        break;
                    default:
                        w.want(pick(w, ids, files, length, r, 1 + r.nextInt(4)), r.nextInt(5) == 0);
                }
                List<Clip> now = w.wanted();
                if (!now.isEmpty()) play(now.get(0), r.nextInt(5000));
                Thread.sleep(r.nextInt(40));
            }
            Load.fail = null;
            TextReader.fail = null;
            Frames.busy = 0;
            hidden = false;
            Watch.shift += 31_000;
            List<Clip> last = pick(w, ids, files, length, r, 4);
            w.want(last, false);
            if (!until(12_000, () -> last.stream().allMatch(c -> c.over))) stuck++;
            w.want(new ArrayList<>(), false);
            Thread.sleep(30);
        }
        Watch.shift += 40_000;
        Thread.sleep(900);
        long was = busy();
        Thread.sleep(500);
        check("случайная работа, семя " + seed + ": всё досмотрено", stuck == 0, Log.all.subList(Math.max(0, Log.all.size() - 12), Log.all.size()));
        check("случайная работа, семя " + seed + ": в покое ничего не открыто и не занято", Frames.alive.get() == 0 && busy() - was < 50 && !w.off(), Frames.alive.get() + " " + (busy() - was) + " " + w.off());
        Watch.idle = 20_000;
    }

    private static List<Clip> pick(Watch w, List<String> ids, Map<String, List<Clip.Source>> files, Map<String, Integer> length, Random r, int n) {
        List<Clip> out = new ArrayList<>();
        for (int k = 0, p = r.nextInt(ids.size()); k < n; k++) {
            String id = ids.get((p + k) % ids.size());
            Clip c = w.known(id);
            out.add(c == null ? w.add(id, length.get(id), files.get(id), false, Collections.emptyList()) : c);
        }
        return out;
    }

    /** Без параметра идёт всё подряд. cases: только отдельные случаи, число: только случайная работа с этим семенем. Так части идут рядом. */
    public static void main(String[] args) throws Exception {
        Verdict.ready();
        String part = args.length == 0 ? "" : args[0];
        if (part.isEmpty() || part.equals("cases")) {
            breaks();
            order();
            back(false);
            back(true);
            memory();
            complaint();
            offline();
            again();
        }
        for (int seed = 1; seed <= 3; seed++) if (part.isEmpty() || part.equals(String.valueOf(seed))) random(seed, 6);
        System.out.println(good + " из " + (good + bad));
        System.exit(bad > 0 ? 1 : 0);
    }
}
