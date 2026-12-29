package app.adskip;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/** Ролик ленты: откуда его взять, что в нём найдено и как он сейчас идёт в плеере. */
final class Clip {
    /** Одна версия файла и её адреса. */
    static final class Source {
        final List<String> urls;
        final int size;

        Source(List<String> urls, int size) {
            this.urls = urls;
            this.size = size;
        }
    }

    final String id;
    /** Порядковый номер для журнала. Настоящий номер ролика туда не пишем. */
    final int number;
    final List<Source> sources;
    /** Длина по данным ленты, в секундах. Ноль: неизвестна. */
    final double length;
    /** Автор сам отметил ролик как рекламный. */
    final boolean paid;
    /** Где лежат субтитры, которые TikTok сделал по звуку. */
    final List<String> voice;
    final Player player = new Player();
    /** Для отчёта: ссылка на ролик, почему его не смотрим и разбор последнего просмотра. */
    String link = "", refused = "";
    volatile String report = "";
    final long since = System.nanoTime();

    /** Просмотр окончен: найдено всё или ролик прочитать нельзя. */
    volatile boolean over;
    volatile List<Bounds.Seg> found = Collections.emptyList();
    volatile Scan scan;
    volatile Speech speech = Speech.NONE;
    volatile byte[] data;
    /** Для журнала: через сколько мс ролик попал на экран, начался просмотр, разобран монтаж и найдена первая вставка. */
    volatile long shown;
    long begun, rough, first, took;
    /** Файл или субтитры сейчас качаются. */
    boolean loading, asked;
    /** Сбоев сети, открытия и просмотра подряд. */
    int lost, tries, failures;
    /** Раньше этого времени ролик не трогаем: недавно не получилось. */
    volatile long later;
    /** Какая версия файла берётся сейчас. */
    volatile int source;
    /** Меняет только поток просмотра. */
    volatile Film film;
    /** Что уже пропущено: начало, конец и сколько засчитано, в мс. По кругу одна вставка считается один раз, а черновик и точный хвост за ним вместе. */
    private final List<long[]> skips = new ArrayList<>();
    /** Что человек вернул. */
    private final List<long[]> undone = new ArrayList<>();
    private static final long JOIN = 1000;

    Clip(String id, int number, double length, List<Source> sources, boolean paid, List<String> voice) {
        this.id = id;
        this.number = number;
        this.length = length;
        this.sources = sources;
        this.paid = paid;
        this.voice = voice;
    }

    /** Прошлый просмотр этого ролика не удался, берём его заново. Найденное, возвращённое и засчитанное остаётся. */
    void follow(Clip old) {
        failures = old.failures;
        found = old.segments();
        player.keep(old.player);
        List<long[]> done, back;
        synchronized (old) {
            done = new ArrayList<>(old.skips);
            back = new ArrayList<>(old.undone);
        }
        synchronized (this) {
            skips.addAll(done);
            undone.addAll(back);
        }
    }

    /** Найденные вставки. Если ролик смотрим заново, прошлые находки остаются, пока новые не уточнят их края. */
    List<Bounds.Seg> segments() {
        Scan now = scan;
        List<Bounds.Seg> old = found, fresh = now == null ? old : now.found();
        if (fresh == old || old.isEmpty()) return fresh;
        List<Bounds.Seg> all = new ArrayList<>(fresh);
        for (Bounds.Seg s : old) {
            boolean again = false;
            for (Bounds.Seg f : fresh) again |= f.start < s.end && f.end > s.start;
            if (!again) all.add(s);
        }
        return all;
    }

    Bounds.Seg draft() {
        Scan now = scan;
        return now == null ? null : now.draft();
    }

    /** Файла нет, и он нужен. */
    boolean lacks(long now) {
        return !over && data == null && now >= later;
    }

    /** Пропущен кусок. Ответ: сколько реклам и сколько мс прибавилось. */
    synchronized long[] skip(long from, long to) {
        long more = to - from, count = 1, before = 0;
        for (Iterator<long[]> i = skips.iterator(); i.hasNext(); ) {
            long[] s = i.next();
            if (s[0] > to + JOIN || s[1] < from - JOIN) continue;
            count = 0;
            before += s[2];
            more -= Math.max(0, Math.min(s[1], to) - Math.max(s[0], from));
            from = Math.min(from, s[0]);
            to = Math.max(to, s[1]);
            i.remove();
        }
        more = Math.max(0, more);
        skips.add(new long[]{from, to, before + more});
        return new long[]{count, more};
    }

    /** Человек вернул кусок: пропуском он больше не считается. Ответ: сколько реклам и мс убавилось. */
    synchronized long[] restore(long from, long to) {
        long count = 0, less = 0;
        for (Iterator<long[]> i = skips.iterator(); i.hasNext(); ) {
            long[] s = i.next();
            if (s[0] >= to || s[1] <= from) continue;
            count++;
            less += s[2];
            undone.add(s);
            i.remove();
        }
        return new long[]{count, less};
    }

    /** Мод здесь что-то пропускал, даже если человек это вернул. */
    synchronized boolean touched() {
        return !skips.isEmpty() || !undone.isEmpty();
    }

    /** Пропуски словами, для отчёта. */
    synchronized String skips() {
        if (!touched()) return "Пропусков не было.";
        return list("Пропущено:", skips) + (skips.isEmpty() || undone.isEmpty() ? "" : " ") + list("Пропущено, но человек вернул:", undone);
    }

    private static String list(String name, List<long[]> parts) {
        if (parts.isEmpty()) return "";
        StringBuilder out = new StringBuilder(name);
        for (long[] s : parts) out.append(' ').append(s[0] / 1000.0).append('-').append(s[1] / 1000.0).append(" с");
        return out.append('.').toString();
    }

    long age() {
        return (System.nanoTime() - since) / 1_000_000;
    }
}
