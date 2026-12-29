package app.adskip;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Отчёт о плохом пропуске: в одном файле лёгкая версия ролика и разбор, почему мод решил так, а не иначе. Собирается только
 * по нажатию, отправляет его сам человек. По разбору и ролику поиск можно повторить на компьютере.
 */
final class Report {
    static final String VERSION = "9 от 28.12.2026";
    static final String MISSED = "реклама не пропустилась", PART = "реклама пропустилась не вся", EXTRA = "пропустилось лишнее";
    /** Столько мест описываем подробно. Остальные ещё менее похожи на рекламу. */
    private static final int PLACES = 30;

    private Report() {}

    /** Секунды с двумя знаками: числа в отчёте читает ещё и программа, поэтому с точкой. */
    private static String n(double v) {
        long k = Math.round(v * 100);
        String s = k % 100 == 0 ? Long.toString(k / 100) : (k < 0 ? "-" : "") + Math.abs(k) / 100 + "." + (Math.abs(k) % 100 < 10 ? "0" : "") + Math.abs(k) % 100;
        return s;
    }

    private static String clock(double t) {
        long s = Math.max(0, (long) t);
        return s / 60 + ":" + (s % 60 < 10 ? "0" : "") + s % 60;
    }

    /** Разбор ролика: подозрительные места с приметами, все прочитанные надписи и речь. Зовёт только поток просмотра. */
    static String details(Scan s) {
        StringBuilder out = new StringBuilder(8192);
        out.append(s.progress()).append("\n\nМеста, похожие на вставку, от самого похожего\n");
        List<Scan.Place> places = new ArrayList<>(s.places());
        places.sort((a, b) -> Double.compare(b.score, a.score));
        for (Scan.Place p : places.subList(0, Math.min(PLACES, places.size()))) place(out, s, p);
        if (places.isEmpty()) out.append("нет\n");
        else if (places.size() > PLACES) out.append("и ещё ").append(places.size() - PLACES).append(" мест с меньшим баллом\n");
        out.append("\nНадписи: секунда, текст и рамка в процентах кадра\n");
        for (Bounds.Sample page : s.samples()) {
            out.append(n(page.t)).append(page.hits ? " *" : "");
            for (Bounds.Line l : page.lines) out.append(" | ").append(l.text).append(" @").append(Math.round(l.x0 * 100)).append(',').append(Math.round(l.y0 * 100)).append(',')
                .append(Math.round(l.x1 * 100)).append(',').append(Math.round(l.y1 * 100));
            out.append('\n');
        }
        Speech speech = s.speech();
        out.append("\nРечь\n");
        for (Speech.Cue c : speech.cues) out.append(n(c.start)).append('-').append(n(c.end)).append(' ').append(c.text.replace('\n', ' ')).append('\n');
        if (speech.cues.isEmpty()) out.append("субтитров нет\n");
        return out.toString();
    }

    private static void place(StringBuilder out, Scan s, Scan.Place p) {
        Montage.Find f = p.find;
        out.append(n(p.start)).append('-').append(n(p.end)).append(" балл ").append(n(p.score)).append(" из ").append(n(s.least(p))).append(", без надписей ").append(n(p.early)).append(", края ").append(n(p.edge))
            .append(p.seg != null && s.found().contains(p.seg) ? ", ПРИНЯТО" : "").append(p.read ? "" : ", прочитано не всё")
            .append(f.told ? ", нашли слова" : ", нашёл монтаж").append(", кадры ").append(f.from).append('-').append(f.to)
            .append(", плашка ").append(f.x0).append(',').append(f.y0).append(',').append(f.x1).append(',').append(f.y1);
        if (p.traits == null) {
            out.append('\n');
            return;
        }
        if (!p.traits.note.isEmpty()) out.append(", ").append(p.traits.note);
        out.append("\n  ");
        for (int i = 0; i < Traits.NAMES.length; i++) if (Math.abs(p.traits.x[i]) >= .005) out.append(Traits.NAMES[i]).append('=').append(n(p.traits.x[i])).append(' ');
        out.append("| края: ");
        for (int i = 0; i < Traits.EDGES.length; i++) if (Math.abs(p.traits.edge[i]) >= .005) out.append(Traits.EDGES[i]).append('=').append(n(p.traits.edge[i])).append(' ');
        out.append('\n');
    }

    /** Что мод сделал с роликом, обычными словами. */
    static String story(Clip c) {
        if (!c.refused.isEmpty()) return "Мод этот ролик не смотрел: " + c.refused + ".";
        StringBuilder out = new StringBuilder();
        List<Bounds.Seg> found = c.segments();
        if (c.over && c.failures > 0) out.append("Просмотреть ролик не удалось, причина в журнале ниже.");
        else if (c.over) out.append("Ролик просмотрен весь за ").append(n(c.took / 1000.0)).append(" с.");
        else if (c.scan != null) out.append("Просмотр ролика ещё шёл, прошло ").append(n(c.age() / 1000.0)).append(" с.");
        else out.append("Файл ролика ещё не скачался, прошло ").append(n(c.age() / 1000.0)).append(" с.");
        if (found.isEmpty()) out.append(" Рекламы мод в нём не нашёл.");
        else {
            out.append(" Мод нашёл рекламу:");
            for (Bounds.Seg s : found) out.append(' ').append(n(s.start)).append('-').append(n(s.end)).append(" с (балл ").append(n(s.score)).append(')');
            out.append('.');
        }
        out.append(' ').append(c.skips());
        return out.toString();
    }

    /** Весь текст отчёта. at: где стоял ролик. facts: телефон и сеть. */
    static String text(Clip c, String what, double at, String facts, String video, List<String> log) {
        StringBuilder out = new StringBuilder(16384);
        out.append("Отчёт мода TikTok AdSkip ").append(VERSION).append("\n\nЖалоба: ").append(what).append(", ролик стоял на ").append(n(at)).append(" с (").append(clock(at)).append(")\nСсылка: ").append(c.link)
            .append("\nЧто сделал мод: ").append(story(c)).append("\n\nДлина ").append(n(c.length)).append(" с, номер в журнале ").append(c.number).append(", отметка автора о рекламе: ").append(c.paid ? "есть" : "нет")
            .append(", субтитры: ").append(c.voice.isEmpty() ? "нет" : c.speech.cues.isEmpty() ? "есть, не скачаны" : "есть").append("\nВидео: ").append(video)
            .append("\nВремя от появления в очереди, мс: на экране ").append(c.shown).append(", начат ").append(c.begun).append(", монтаж ").append(c.rough).append(", первая вставка ").append(c.first).append(", всё ").append(c.took)
            .append('\n').append(facts).append("\n\n--- Разбор ---\n").append(c.report.isEmpty() ? "Подробностей этого просмотра уже нет.\n" : c.report).append("\n--- Журнал ---\n");
        for (String line : log) out.append(line).append('\n');
        return out.toString();
    }

    /** Подпись к файлу в чате. */
    static String caption(Clip c, String what, double at) {
        return "AdSkip: " + what + ", " + clock(at) + "\n" + c.link;
    }

    /** video может быть null. Ролик уже сжат, второй раз не сжимаем. */
    static void pack(OutputStream to, byte[] video, String text) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(to)) {
            zip.setLevel(Deflater.BEST_COMPRESSION);
            zip.putNextEntry(new ZipEntry("report.txt"));
            // С меткой кодировки русский текст верно откроет и блокнот телефона.
            zip.write(("\uFEFF" + text).getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
            if (video == null) return;
            zip.setLevel(Deflater.NO_COMPRESSION);
            zip.putNextEntry(new ZipEntry("video.mp4"));
            zip.write(video);
            zip.closeEntry();
        }
    }
}
