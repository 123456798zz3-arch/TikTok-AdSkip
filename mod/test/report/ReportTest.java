package app.adskip;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;

/** Отчёт, учёт сбережённого времени и слова на карточке. Аргументы: файл .case и ключ ролика для настоящего разбора. */
public class ReportTest {
    static int good, bad;

    static void check(String name, boolean ok, Object got) {
        if (ok) good++;
        else {
            bad++;
            System.out.println("НЕТ " + name + ": " + got);
        }
    }

    static Clip clip(double length, Clip.Source... sources) {
        return new Clip("1", 7, length, Arrays.asList(sources), false, Collections.<String>emptyList());
    }

    static void same(String name, long[] got, long... want) {
        check(name, Arrays.equals(got, want), Arrays.toString(got));
    }

    public static void main(String[] a) throws Exception {
        // --- Счёт пропусков
        Clip c = clip(30);
        check("нетронутый ролик", !c.touched() && c.skips().equals("Пропусков не было."), c.skips());
        same("первый пропуск", c.skip(4000, 9000), 1, 5000);
        same("тот же по кругу", c.skip(4010, 9000), 0, 0);
        same("по кругу чуть раньше", c.skip(3900, 9000), 0, 100);
        same("хвост после черновика", c.skip(9100, 11000), 0, 1900);
        same("другая реклама", c.skip(20000, 24000), 1, 4000);
        check("пропуски словами", c.skips().equals("Пропущено: 3.9-11.0 с 20.0-24.0 с."), c.skips());
        same("вернул первую", c.restore(3900, 11000), 1, 7000);
        same("вернул ещё раз", c.restore(3900, 11000), 0, 0);
        check("вторая осталась, первую вернули", c.touched() && c.skips().equals("Пропущено: 20.0-24.0 с. Пропущено, но человек вернул: 3.9-11.0 с."), c.skips());
        same("вернул вторую", c.restore(20000, 24000), 1, 4000);
        check("вернули всё, и это видно", c.touched() && c.skips().equals("Пропущено, но человек вернул: 3.9-11.0 с 20.0-24.0 с."), c.skips());
        Random r = new Random(5);
        Clip k = clip(100);
        for (int i = 0; i < 2000; i++) {
            long from = r.nextInt(90_000), to = from + 1500 + r.nextInt(8000);
            long[] d = r.nextInt(4) == 0 ? k.restore(from, to) : k.skip(from, to);
            check("не меньше нуля", d[0] >= 0 && d[1] >= 0, Arrays.toString(d));
        }
        // Сколько прибавили, столько и убавится: счётчик не уплывает.
        for (int i = 0; i < 300; i++) {
            Clip m = clip(100);
            long[] all = new long[2];
            for (int n = 0; n < 12; n++) {
                long from = r.nextInt(90_000);
                long[] d = m.skip(from, from + 1500 + r.nextInt(8000));
                all[0] += d[0];
                all[1] += d[1];
            }
            long[] back = m.restore(0, 200_000);
            check("убавилось столько же", back[1] == all[1] && back[0] <= all[0] && back[0] > 0, Arrays.toString(all) + Arrays.toString(back));
        }
        // --- Слова на карточке
        String[][] time = {{"0", "0 с"}, {"59999", "59 с"}, {"60000", "1 мин 0 с"}, {"754000", "12 мин 34 с"}, {"3600000", "1 ч 0 мин"}, {"45240000", "12 ч 34 мин"}, {"90000000", "1 дн 1 ч"}};
        for (String[] t : time) check("время " + t[0], Stats.words(Long.parseLong(t[0])).equals(t[1]), Stats.words(Long.parseLong(t[0])));
        Object[][] word = {{0, "реклам пропущено"}, {1, "реклама пропущена"}, {2, "рекламы пропущено"}, {4, "рекламы пропущено"}, {5, "реклам пропущено"}, {11, "реклам пропущено"}, {12, "реклам пропущено"}, {21, "реклама пропущена"}, {111, "реклам пропущено"}, {122, "рекламы пропущено"}, {1001, "реклама пропущена"}};
        for (Object[] w : word) check("слово " + w[0], Stats.label((Integer) w[0]).equals(w[1]), Stats.label((Integer) w[0]));
        // --- Счётчик
        Stats.add(1, 5000);
        check("без хранилища", Stats.count() == 0 && Stats.time() == 0, Stats.count());
        android.content.Context phone = new android.content.Context();
        Stats.open(phone);
        int[] shown = new int[1];
        Stats.watch(() -> shown[0]++);
        Stats.add(1, 5000);
        Stats.add(0, 1900);
        Stats.add(1, 4000);
        check("прибавилось", Stats.count() == 2 && Stats.time() == 10_900 && shown[0] == 3, Stats.count() + " " + Stats.time() + " " + shown[0]);
        Stats.add(-1, -6900);
        check("вернул одну", Stats.count() == 1 && Stats.time() == 4000, Stats.count() + " " + Stats.time());
        Stats.add(0, 0);
        check("пустое не пишем", shown[0] == 4, shown[0]);
        Stats.add(-5, -90_000);
        check("меньше нуля не бывает", Stats.count() == 0 && Stats.time() == 0, Stats.count() + " " + Stats.time());
        Stats.watch(null);
        Stats.add(3, 7000);
        check("пережил перезапуск", phone.kept.toString().contains("3") && phone.kept.toString().contains("7000"), phone.kept);
        // --- Состояния ролика словами
        Clip s = clip(30);
        s.link = "https://www.tiktok.com/@a/video/1";
        s.refused = "длиннее 10 минут";
        check("не смотрели", Report.story(s).equals("Мод этот ролик не смотрел: длиннее 10 минут."), Report.story(s));
        s.refused = "";
        check("не скачан", Report.story(s).startsWith("Файл ролика ещё не скачался"), Report.story(s));
        s.over = true;
        s.failures = 1;
        check("сбой", Report.story(s).startsWith("Просмотреть ролик не удалось"), Report.story(s));
        s.failures = 0;
        s.took = 7900;
        check("пусто", Report.story(s).equals("Ролик просмотрен весь за 7.90 с. Рекламы мод в нём не нашёл. Пропусков не было."), Report.story(s));
        s.found = Collections.singletonList(new Bounds.Seg(12.4, 17.9, 5.1, false, false, "", Collections.<String>emptyList()));
        check("нашёл", Report.story(s).contains("Мод нашёл рекламу: 12.40-17.90 с (балл 5.10)."), Report.story(s));
        check("подпись", Report.caption(s, Report.MISSED, 83.4).equals("AdSkip: реклама не пропустилась, 1:23\nhttps://www.tiktok.com/@a/video/1"), Report.caption(s, Report.MISSED, 83.4));
        // --- Файл
        byte[] video = new byte[3_000_000];
        r.nextBytes(video);
        String text = Report.text(s, Report.PART, 14.2, "телефон", "в отчёте", Arrays.asList("12:00:00.000 строка"));
        for (byte[] v : new byte[][]{video, null}) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            Report.pack(out, v, text);
            Map<String, byte[]> files = new LinkedHashMap<>();
            try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(out.toByteArray()))) {
                for (ZipEntry e; (e = in.getNextEntry()) != null; ) files.put(e.getName(), in.readAllBytes());
            }
            check("текст цел", new String(files.get("report.txt"), StandardCharsets.UTF_8).equals("\uFEFF" + text), files.keySet());
            check("видео цело", v == null ? files.size() == 1 : Arrays.equals(v, files.get("video.mp4")), files.keySet());
        }
        check("в тексте всё есть", text.contains("Жалоба: реклама пропустилась не вся, ролик стоял на 14.20 с (0:14)") && text.contains("Подробностей этого просмотра уже нет") && text.endsWith("строка\n"), text);
        // --- Настоящий разбор. Записи роликов в репозиторий не входят, без них эта часть пропускается
        String[] tape = a.length > 1 ? a : new String[]{"mod/neo/like/pfriend.case", "pfriend"};
        if (a.length < 2 && !Files.exists(Paths.get(tape[0]))) System.out.println("записи " + tape[0] + " нет, отчёт по настоящему ролику не проверен");
        else try (DataInputStream in = Off.open(Paths.get(tape[0]))) {
            DataInputStream d = new DataInputStream(new ByteArrayInputStream(in.readAllBytes()));
            while (d.available() > 0) {
                Off.Case x = new Off.Case(d);
                if (!x.key.equals(tape[1])) continue;
                x.load();
                Scan scan = new Scan(new Words(), Verdict.ready(), new Run.Tape(x, 1), () -> Speech.NONE, false);
                check("разбор до начала", Report.details(scan).contains("нет\n"), "");
                int n = 0;
                while (scan.step(0)) if (n++ % 7 == 0) check("разбор на ходу", Report.details(scan).length() > 50, n);
                long since = System.nanoTime();
                String all = Report.details(scan);
                System.out.println("разбор " + all.length() / 1024 + " КБ за " + (System.nanoTime() - since) / 1_000_000 + " мс");
                Clip real = clip(x.d);
                real.link = "https://www.tiktok.com/@a/video/1";
                real.over = true;
                real.found = scan.found();
                real.report = all;
                Files.write(Paths.get("mod/log/report.txt"), Report.text(real, Report.MISSED, 12, "телефон", "в отчёте", Collections.<String>emptyList()).getBytes(StandardCharsets.UTF_8));
            }
        }
        System.out.println("верно " + good + ", неверно " + bad);
        System.exit(bad == 0 ? 0 : 1);
    }
}
