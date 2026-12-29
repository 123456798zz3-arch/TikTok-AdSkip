package app.adskip;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Очередь просмотра: кто за кем, память, сбои, пустая лента. */
public class WatchTest {
    static int bad, all;

    static void check(String name, boolean ok, Object got) {
        all++;
        if (!ok) bad++;
        if (!ok) System.out.println("НЕТ  " + name + ": " + got);
    }

    static final List<Clip.Source> ONE = Collections.singletonList(new Clip.Source(new ArrayList<>(), 1 << 20));
    static final List<Clip.Source> TWO = Arrays.asList(ONE.get(0), new Clip.Source(new ArrayList<>(), 1 << 20));
    static final List<String> NONE = Collections.emptyList();
    static Watch w;

    static Clip add(String id, List<Clip.Source> s) {
        Clip c = w.known(id);
        return c == null ? w.add(id, 30, s, false, NONE) : c;
    }

    static void want(Clip... list) {
        w.want(new ArrayList<>(Arrays.asList(list)), false);
    }

    interface Test {
        boolean ok();
    }

    static boolean until(long ms, Test t) throws InterruptedException {
        for (long end = System.currentTimeMillis() + ms; System.currentTimeMillis() < end; Thread.sleep(3)) if (t.ok()) return true;
        return t.ok();
    }

    static boolean over(Clip c, long ms) throws InterruptedException {
        return until(ms, () -> c.over);
    }

    static Watch make(Reader r, boolean[] hidden) {
        return new Watch(r, () -> hidden[0]);
    }

    /** Каким по счёту событием прочитана первая страница ролика. */
    private static int page(Clip c) {
        for (int i = 0; i < Film.order.size(); i++) if (Film.order.get(i).startsWith(c.number + "@")) return i;
        return -1;
    }

    public static void main(String[] x) throws Exception {
        boolean[] hidden = {false};
        Reader reader = new Reader();
        w = make(reader, hidden);
        List<Clip> every = new ArrayList<>();
        for (int i = 0; i < 40; i++) {
            Clip[] l = new Clip[3];
            for (int k = 0; k < 3; k++) every.add(l[k] = add("v" + i + "." + k, ONE));
            want(l);
            Thread.sleep(70);
        }
        want();
        Thread.sleep(300);
        long n = every.stream().filter(c -> c.data != null).count();
        check("быстрое листание не копит файлы", n <= 1, n);
        Watch.shift += 31_000;
        Thread.sleep(500);
        n = every.stream().filter(c -> c.data != null).count();
        check("через полминуты не остаётся ничего", n == 0 && Film.alive == 0, n + " " + Film.alive);
        check("качаем не больше двух сразу", Load.most == 2, Load.most);

        // Следующий ролик должен быть разобран раньше, чем дочитан до конца текущий.
        Film.page = 25;
        Film.order.clear();
        Clip a = add("экран", ONE), b = add("следующий", ONE), d = add("третий", ONE);
        want(a, b, d);
        until(3000, () -> b.scan != null && b.scan.rough() && d.scan != null && d.scan.rough());
        check("следующие ролики готовы раньше, чем дочитан текущий", !a.over && b.scan.rough() && d.scan.rough(), a.over + " " + Film.order);
        // Файл следующего может скачаться чуть раньше, тогда открывают сначала его. Но читать начинают с ролика на экране.
        int mine = page(a), his = page(b);
        check("сначала текущий ролик", mine >= 0 && mine < his, Film.order);
        check("декодирует один", Film.both == 1, Film.both);
        a.player.tick(1000, Player.PLAYING, 9000, 30000, Collections.emptyList(), null);
        a.player.tick(1100, Player.PLAYING, 9100, 30000, Collections.emptyList(), null);
        int was0 = Film.order.size();
        Thread.sleep(200);
        List<String> next = new ArrayList<>(Film.order.subList(was0, Film.order.size()));
        check("читаем рядом с просмотром", next.stream().filter(s -> s.startsWith(a.number + "@")).allMatch(s -> Integer.parseInt(s.split("@")[1]) >= 8), next);
        check("все три просмотрены", over(a, 5000) && over(b, 5000) && over(d, 5000), a.over + " " + b.over + " " + d.over);

        // Новый ролик на экране перебивает работу над прежними.
        Film.rate = 2;
        Clip e = add("долгий", ONE), f = add("долгий2", ONE), g = add("новый", ONE);
        want(e, f);
        until(3000, () -> f.scan != null);
        long since = System.currentTimeMillis();
        want(g);
        until(3000, () -> g.scan != null);
        check("новый ролик на экране начат сразу", System.currentTimeMillis() - since < 400, System.currentTimeMillis() - since);
        Film.rate = 60;
        int was = Load.count;
        want(e, f);
        check("к прежнему ролику вернулись без новой загрузки", over(e, 4000) && Load.count - was <= 1, Load.count - was);
        over(f, 4000);
        Film.page = 4;

        Film.slowStart = true;
        Clip c = add("пусто", ONE);
        want(c);
        while (c.data == null) Thread.sleep(2);
        Thread.sleep(80);
        want();
        Thread.sleep(700);
        Film.slowStart = false;
        check("лента опустела, пока ролик открывался", !w.off(), Log.errors);
        want(c);
        check("тот же ролик досматривается потом", over(c, 4000) && c.source == 0 && c.failures == 0, c.source);

        Film.busy = 2;
        was = Load.count;
        c = add("занято", TWO);
        want(c);
        check("декодер занят на время: второй раз не качаем", over(c, 6000) && Load.count - was == 1 && c.source == 0 && c.failures == 0, (Load.count - was) + " " + c.source);
        Film.unfit = true;
        was = Load.count;
        c = add("чужой формат", TWO);
        want(c);
        check("файл не для этого телефона: пробуем вторую версию и бросаем", over(c, 3000) && Load.count - was == 2 && c.failures == 1, (Load.count - was) + " " + c.failures);
        check("сразу снова не просим", w.known("чужой формат") == c, "");
        Watch.shift += 31_000;
        Film.unfit = false;
        check("через полминуты можно попробовать снова", w.known("чужой формат") == null, "");
        c = add("чужой формат", TWO);
        want(c);
        check("и теперь получилось", over(c, 3000) && c.failures == 0, c.failures);

        Film.explode = true;
        for (int i = 0; i < 5; i++) {
            c = add("память", ONE);
            want(c);
            over(c, 3000);
            Watch.shift += 31_000;
        }
        check("нехватка памяти в одном ролике: три попытки", c.over && c.failures == 3 && !w.off(), c.failures + " " + Log.errors);
        Film.explode = false;
        Load.memory = true;
        c = add("память2", ONE);
        want(c);
        check("нехватка памяти при загрузке", over(c, 3000) && c.failures == 1 && !w.off(), Log.errors);
        Load.memory = false;

        Load.fail = new Load.TooBig();
        was = Load.count;
        for (int i = 0; i < 6; i++) {
            c = add("велик", TWO);
            want(c);
            over(c, 3000);
        }
        check("слишком большой файл не просим снова и снова", Load.count - was <= 2, Load.count - was);

        Load.fail = new java.net.UnknownHostException();
        c = add("сеть", TWO);
        want(c);
        Thread.sleep(2500);
        Load.fail = null;
        check("сеть пропала и вернулась, ролик на экране просмотрен", over(c, 9000) && c.source < 2 && c.failures == 0, c.source);

        Bounds.Seg s = new Bounds.Seg(8, 12, 9, false, true, "", new ArrayList<>());
        c = add("снова", ONE);
        c.found = new ArrayList<>(Arrays.asList(s));
        want(c);
        while (c.scan == null && !c.over) Thread.sleep(1);
        check("находки не пропадают при новом просмотре", c.segments().contains(s), c.segments());
        over(c, 4000);
        check("и после него", c.segments().contains(s), c.segments());

        w.alias("обёртка", c);
        w.alias("", c);
        w.alias(null, c);
        check("ролик из чата узнаётся по номеру сообщения", w.clip("обёртка") == c && w.clip("") == null, w.clip("обёртка"));
        Clip other = add("чужой", ONE);
        w.alias("чужой", c);
        check("чужой номер не перехватываем", w.clip("чужой") == other, w.clip("чужой"));

        Clip p = add("первый", ONE), q = add("второй", ONE);
        want(p, q);
        w.playing(q);
        check("играющий ролик становится первым", w.wanted().get(0) == q && w.wanted().get(1) == p, w.wanted());
        over(p, 4000);
        over(q, 4000);

        Load.text = "WEBVTT\n\n00:00:03.000 --> 00:00:06.000\nпереходи по ссылке в профиле и забирай бонус\n\n";
        c = w.add("голос", 30, ONE, false, Collections.singletonList("https://x"));
        want(c);
        Clip said = c;
        check("субтитры получены", until(3000, () -> said.speech != Speech.NONE) && Load.texts == 1, Load.texts);
        over(c, 4000);
        Load.text = "";
        c = w.add("голос2", 30, ONE, false, Collections.singletonList("https://x"));
        want(c);
        check("без субтитров ролик всё равно просмотрен", over(c, 4000) && c.failures == 0 && Load.texts == 2, Load.texts);

        hidden[0] = true;
        c = add("фон", ONE);
        was = Load.count;
        want(c);
        Thread.sleep(700);
        check("в фоне не работаем", Load.count == was && !c.over, Load.count - was);
        hidden[0] = false;
        check("после возвращения работаем", over(c, 4000), "");
        Watch.idle = 1000;
        Thread.sleep(1700);
        check("в простое сети закрыты", !reader.open, "");
        was = Load.count;
        c = add("после простоя", ONE);
        want(c);
        check("после простоя файл качается один раз", over(c, 4000) && Load.count - was == 1 && c.scan == null, Load.count - was);
        hidden[0] = true;
        Thread.sleep(1700);
        hidden[0] = false;
        c = add("после фона", ONE);
        was = Load.count;
        want(c);
        check("после фона тоже", over(c, 4000) && Load.count - was == 1, Load.count - was);

        reader.close();
        reader.trouble = new IOException("нет памяти");
        reader.troubles = 1;
        c = add("сети не открылись", ONE);
        want(c);
        check("сети не открылись один раз: мод продолжает работать", over(c, 6000) && !w.off() && c.failures == 0, w.off() + " " + c.failures);
        check("очередь жива", !w.off(), Log.errors);

        // Разбор для отчёта: готов сразу после просмотра, на ходу пишется по просьбе, у старых роликов стирается.
        check("после просмотра разбор есть", c.report.contains("просмотрен весь"), c.report);
        Clip old = c;
        Film.page = 40;
        c = add("жалоба на ходу", ONE);
        want(c);
        Clip going = c;
        until(3000, () -> going.scan != null && going.scan.rough());
        long asked = System.currentTimeMillis();
        w.explain(c, 4000);
        asked = System.currentTimeMillis() - asked;
        check("разбор на ходу", asked < 1500 && !c.report.isEmpty() && !c.over && !c.report.contains("просмотрен весь"), asked + " " + c.over + " " + c.report);
        check("просмотр после этого закончен", over(c, 6000) && c.report.contains("просмотрен весь"), c.report);
        Film.page = 2;
        asked = System.currentTimeMillis();
        w.explain(c, 4000);
        check("у просмотренного ролика не ждём", System.currentTimeMillis() - asked < 50, System.currentTimeMillis() - asked);
        // Поток просмотра занят или спит: ждём не дольше, чем просили.
        hidden[0] = true;
        Clip idle = add("жалоба без ответа", ONE);
        idle.scan = new Scan(new Words(), Verdict.ready(), new Film(null, 30, 0, null, 999, () -> false, () -> false, true), () -> Speech.NONE, false);
        asked = System.currentTimeMillis();
        w.explain(idle, 400);
        asked = System.currentTimeMillis() - asked;
        check("ответ приходит и когда приложение свёрнуто", asked < 450, asked);
        idle.film = null;
        idle.scan = null;
        hidden[0] = false;
        for (int i = 0; i < 14; i++) {
            Clip z = add("потом " + i, ONE);
            want(z);
            over(z, 5000);
        }
        want();
        Thread.sleep(500);
        check("старые разборы стёрты, память не растёт", old.report.isEmpty() && w.known("потом 13").report.length() > 0, old.report.length());

        // Библиотека не подходит телефону: тогда работать нечем.
        Reader broken = new Reader();
        broken.trouble = new UnsatisfiedLinkError("нет библиотеки");
        broken.troubles = 100;
        w = make(broken, new boolean[1]);
        c = add("без библиотеки", ONE);
        want(c);
        check("без библиотеки мод отключается сам", until(12_000, () -> w.off()), broken.opens);
        check("ошибок без причины нет", Log.errors.stream().allMatch(t -> t.contains("OutOfMemory") || t.contains("занят") || t.contains("нет памяти") || t.contains("Unsatisfied") || t.contains("Unfit")), Log.errors);
        System.out.println((all - bad) + " из " + all);
        System.exit(bad > 0 ? 1 : 0);
    }
}
