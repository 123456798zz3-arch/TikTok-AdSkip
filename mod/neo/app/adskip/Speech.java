package app.adskip;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Что в ролике говорят. Слова и время берём из субтитров, которые TikTok сам сделал по звуку. Название бренда в них
 * часто перевирают, поэтому судим по обороту: «улучшай свои скины», «первые три дня бесплатно», «ссылка в профиле».
 */
final class Speech {
    static final class Cue {
        final double start, end;
        final String text;

        Cue(double start, double end, String text) {
            this.start = start;
            this.end = end;
            this.text = text;
        }
    }

    /** Адрес сайта вслух: «мультикаст точка джи джи», «такой-то точка ру». В обычном рассказе адреса не диктуют. */
    private static final Pattern SITE = Pattern.compile("(?<![a-zа-яёіїєґ0-9])(?:точка|дот|dot)[ ]+(?:джи[ -]*джи|гг|gg|ком|com|ру|ru|рф|орг|org|айо|io|ми|me|бет|bet|шоп|shop|стор|store|онлайн|online|су|su|юа|ua|кз|kz|тв|tv|фан|fun|пв|pw|net|pro|app)(?![a-zа-яёіїєґ0-9'])"
        + "|(?<![a-zа-яёіїєґ0-9-])[a-zа-яёіїєґ0-9-]{2,40}[.](?:gg|com|ru|рф|org|io|me|bet|shop|store|online|su|ua|kz|tv|fun|pw|net|pro|app)(?![a-zа-яёіїєґ0-9])");
    private static final double ADDRESS = 3;

    /** Веса слов и пар слов. Слово обрезано до пяти букв, чтобы падеж и лицо не мешали. */
    static final class Model {
        final Map<String, Float> weights = new HashMap<>();
        final double base;

        /** Первая строка: сдвиг. Дальше «слово вес». */
        Model(String table) {
            String[] rows = table.split("\n");
            base = Double.parseDouble(rows[0].trim());
            for (int i = 1; i < rows.length; i++) {
                int at = rows[i].lastIndexOf(' ');
                if (at > 0) weights.put(rows[i].substring(0, at), Float.parseFloat(rows[i].substring(at + 1).trim()));
            }
        }

        /** Насколько фраза похожа на рекламу. Больше нуля: скорее да. */
        double score(String text) {
            List<String> words = words(text);
            if (words.isEmpty()) return -5;
            Map<String, Float> seen = new HashMap<>();
            for (int i = 0; i < words.size(); i++) {
                add(seen, words.get(i));
                if (i > 0) add(seen, words.get(i - 1) + "_" + words.get(i));
            }
            double sum = base + (SITE.matcher(text.toLowerCase(Locale.ROOT)).find() ? ADDRESS : 0);
            for (float w : seen.values()) sum += w;
            return sum;
        }

        /** То же для готовых примет плашки. */
        double score(Iterable<String> tokens) {
            double sum = base;
            for (String t : tokens) {
                Float w = weights.get(t);
                if (w != null) sum += w;
            }
            return sum;
        }

        private void add(Map<String, Float> seen, String key) {
            Float w = weights.get(key);
            if (w != null) seen.put(key, w);
        }
    }

    private static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        StringBuilder word = new StringBuilder();
        String s = text.toLowerCase(Locale.ROOT) + " ";
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i) == '\u0451' ? '\u0435' : s.charAt(i);
            if (c >= 'a' && c <= 'z' || c >= '0' && c <= '9' || c >= '\u0430' && c <= '\u044f' || c == '\u0456' || c == '\u0457'
                    || c == '\u0454' || c == '\u0491') {
                word.append(c);
                continue;
            }
            if (word.length() > 1 || word.length() == 1 && Character.isDigit(word.charAt(0))) out.add(word.length() > 5 ? word.substring(0, 5) : word.toString());
            word.setLength(0);
        }
        return out;
    }

    /** Несколько соседних фраз вместе: реклама часто разбита на две-три. */
    static final class Window {
        final double start, end, score;

        Window(double start, double end, double score) {
            this.start = start;
            this.end = end;
            this.score = score;
        }
    }

    static final Speech NONE = new Speech(Collections.<Cue>emptyList(), null);

    final List<Cue> cues;
    final List<Window> windows = new ArrayList<>();

    Speech(List<Cue> cues, Model model) {
        this.cues = cues;
        for (int i = 0; i < cues.size() && model != null; i++) {
            StringBuilder text = new StringBuilder();
            for (int j = i; j < Math.min(i + 3, cues.size()); j++) {
                Cue c = cues.get(j);
                if (j > i && (c.start - cues.get(j - 1).end > 1.2 || c.end - cues.get(i).start > 8)) break;
                text.append(j > i ? " " : "").append(c.text);
                windows.add(new Window(cues.get(i).start, c.end, model.score(text.toString())));
            }
        }
    }

    /** Самая рекламная фраза, которая хотя бы на 60 % звучит внутри отрезка. -4: там ничего рекламного. */
    double promo(double start, double end) {
        double top = -4;
        for (Window w : windows) {
            double both = Math.min(end + .4, w.end) - Math.max(start - .4, w.start);
            if (both >= (w.end - w.start) * .6 && w.score > top) top = w.score;
        }
        return Math.min(4, top);
    }

    /** Какую долю отрезка занимает речь. */
    double talk(double start, double end) {
        double sum = 0;
        for (Cue c : cues) sum += Math.max(0, Math.min(end, c.end) - Math.max(start, c.start));
        return sum / Math.max(.1, end - start);
    }

    private static final Pattern TIME = Pattern.compile("(?:([0-9]+):)?([0-9]{1,2}):([0-9]{2})[.,]([0-9]{3})[ \\t]*-->[ \\t]*(?:([0-9]+):)?([0-9]{1,2}):([0-9]{2})[.,]([0-9]{3}).*");

    /** Разбирает файл WebVTT. */
    static List<Cue> parse(String file) {
        List<Cue> out = new ArrayList<>();
        double from = -1, to = 0;
        StringBuilder text = new StringBuilder();
        for (String line : (file + "\n\n").split("\r?\n", -1)) {
            Matcher m = TIME.matcher(line.trim());
            if (m.matches() || line.trim().isEmpty()) {
                if (from >= 0 && to > from && text.length() > 0) out.add(new Cue(from, to, text.toString()));
                from = -1;
                text.setLength(0);
                if (m.matches()) {
                    from = seconds(m, 1);
                    to = seconds(m, 5);
                }
            } else if (from >= 0) text.append(text.length() == 0 ? "" : " ").append(line.replaceAll("<[^>]*>", "").trim());
        }
        return out;
    }

    private static double seconds(Matcher m, int g) {
        return (m.group(g) == null ? 0 : Integer.parseInt(m.group(g)) * 3600) + Integer.parseInt(m.group(g + 1)) * 60
            + Integer.parseInt(m.group(g + 2)) + Integer.parseInt(m.group(g + 3)) / 1000.0;
    }
}
