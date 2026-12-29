package app.adskip;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Приметы одного места ролика: монтаж, надписи и голос вместе. По ним Verdict решает, реклама ли это. */
final class Traits {
    static final String[] NAMES = {"seen", "calm", "inside", "gap", "back", "alive", "both", "area", "tiny", "whole", "fill", "loose", "short", "long",
        "life", "scenes", "wide", "off", "crowd", "head", "tail", "late", "words", "brand", "mark", "name", "link", "talk", "fresh", "stuck", "voice", "promo", "pause", "mute", "paid", "usual", "alien", "told", "perfect", "ending", "sum", "exact", "paused", "empty", "leak", "step", "returned", "under", "again", "dim", "twin", "middle", "typical", "over", "froze", "barewords", "barepromo", "outer"};
    /** Приметы, по которым из нескольких вариантов одной вставки выбираем самые точные края. */
    static final String[] EDGES = {"told", "exact", "paused", "resumed", "chain", "live", "votes", "kin", "gap", "match", "calm", "inside", "loose", "fill", "empty", "leak", "length", "voted", "step", "returned", "idle", "border", "drift", "fore", "snap", "late", "joined", "outer"};

    private static final String AD = Words.skeleton("реклама"), RIGHTS = Words.skeleton("на правах рекламы");

    final double[] x = new double[NAMES.length], edge = new double[EDGES.length];
    /** Что именно нашли в надписях, для журнала проверки, и из чего состоит плашка, для обучения. */
    String note = "";
    /**
     * Плашка стоит поверх замершего сюжета, и он продолжается с того же кадра: от 0 до 1. Если из таких мест состоит весь
     * ролик, например из карточек с перепиской, это ничего не значит.
     */
    final double over;
    /**
     * Есть ли хоть одно настоящее доказательство: рекламные слова, рекламная речь или сюжет, который остановили и продолжили.
     * Без него много слабых примет вместе тоже дают балл, но это всегда просто спокойное место ролика.
     */
    final boolean proof;
    /** Рекламу выдаёт сама картинка: сюжет замер, постояла плашка, и он пошёл дальше. Слова и голос у края бывают и от соседней рекламы. */
    final boolean shown;
    java.util.Set<String> tokens = java.util.Collections.emptySet();

    private void set(String name, double v) {
        for (int i = 0; i < NAMES.length; i++) if (NAMES[i].equals(name)) {
            x[i] = v;
            return;
        }
        throw new IllegalArgumentException(name);
    }

    /**
     * f: место. samples: прочитанные кадры всего ролика, null: текст не нужен. others: другие похожие места, в них может
     * идти та же реклама.
     * plate: модель текста плашек. crowd: сколько ещё таких же мест в ролике на минуту. twin: насколько точно место повторяется
     * в ролике ещё раз. style: чем место выделяется из ролика.
     */
    Traits(Montage.Find f, List<Bounds.Sample> samples, List<double[]> others, Words words, Speech speech, Speech.Model plate, double duration, double crowd, double twin, double[] style, boolean paid) {
        double a = f.from / 30.0, b = f.tail ? duration : f.to / 30.0, length = b - a;
        double area = f.head ? f.area1 : f.tail ? f.area0 : Math.min(f.area0, f.area1), fill = Math.max(f.head ? 0 : f.fill0, f.tail ? 0 : f.fill1);
        double least = Math.min(f.before < 0 ? 1 : f.before, f.after < 0 ? 1 : f.after);
        if (least == 1) least = 0;
        boolean back = !f.head && !f.tail && f.gap < .15;
        set("seen", 1);
        set("calm", f.quiet);
        set("inside", Math.min(1, f.inside * 10));
        set("gap", f.head || f.tail ? .5 : Math.min(.5, f.gap));
        set("back", back ? Math.min(.5, least) * 2 : 0);
        set("alive", Math.min(.6, least));
        set("both", f.match);
        set("area", Math.min(.7, area));
        set("tiny", area < .05 ? 1 : 0);
        set("whole", area > .7 ? 1 : 0);
        set("fill", fill);
        set("loose", Math.min(.3, Math.max(f.head ? 0 : f.loose0, f.tail ? 0 : f.loose1)) * 3);
        // Вставку на краю обрывает сам ролик, и настоящей её длины не видно.
        set("short", length < 2.4 && !f.head && !f.tail ? 1 : 0);
        set("long", length > 8 ? Math.min(2, (length - 8) / 4) : 0);
        set("life", Math.min(.6, f.life));
        set("scenes", Math.min(3, f.scenes) / 3.0);
        set("wide", (f.x1 - f.x0) / 40.0);
        set("off", Math.abs((f.x0 + f.x1) / 80.0 - .5) * 2);
        set("crowd", Math.min(6, crowd) / 3);
        set("head", f.head ? 1 : 0);
        set("tail", f.tail ? 1 : 0);
        set("late", a / duration > .22 ? 1 : 0);
        if (samples != null) text(a, b, samples, others, words, plate);
        double promo = speech.promo(a, b);
        boolean spoken = !speech.cues.isEmpty();
        set("voice", spoken ? 1 : 0);
        // Дальше этого предела слова голоса уверенности не добавляют: так же говорят и в обзоре техники или игры.
        set("promo", spoken ? Math.max(-1.5, Math.min(.5, promo)) + 1.5 : 0);
        double around = (speech.talk(Math.max(0, a - 12), a - .3) + speech.talk(b + .3, Math.min(duration, b + 12))) / 2;
        if (f.head) around = speech.talk(b + .3, Math.min(duration, b + 14));
        if (f.tail) around = speech.talk(Math.max(0, a - 14), a - .3);
        set("pause", spoken && promo < 0 ? Math.max(0, around - speech.talk(a + .3, b - .3)) : 0);
        set("mute", spoken && promo < 0 && around > .4 && speech.talk(a + .4, b - .4) < .1 ? 1 : 0);
        set("paid", paid ? 1 : 0);
        set("told", f.told ? 1 : 0);
        // Одно из этих условий ничего не значит, а все вместе бывают только у вставки: сюжет шёл, замер, поверх постояла
        // живая плашка, и сюжет пошёл дальше с того же кадра.
        double held = up(f.inside, .06, .025) * up(area, .05, .1) * up(area, .72, .6) * up(length, 1.7, 2.4) * up(length, 14, 10);
        set("perfect", f.head || f.tail ? 0 : held * up(f.gap, .16, .06) * up(f.quiet, .75, .92) * up(least, .1, .25) * up(f.match, .5, .8) * up(f.life, .05, .12));
        set("ending", f.head || !f.tail ? 0 : held * up(f.quiet, .85, .95) * up(least, .1, .25) * up(f.life, .03, .08));
        set("usual", style[0]);
        set("alien", style[1]);
        set("sum", f.told ? Math.min(6, f.sum) / 2.5 : 0);
        set("exact", f.exact ? 1 : 0);
        set("outer", f.outer ? 1 : 0);
        set("paused", f.paused ? 1 : 0);
        set("step", f.head || f.tail ? .5 : Math.min(.5, f.step));
        set("returned", f.returned ? 1 : 0);
        double most = Math.max(f.under0, f.under1);
        set("under", up(most, .15, .6));
        set("again", f.head || f.tail ? 0 : up(Math.min(f.under0, f.under1), .15, .6));
        set("dim", most > .25 ? up(f.gain, .95, .5) : 0);
        set("twin", up(twin, .6, .85));
        set("middle", 1 - Math.min(1, Math.abs(a / duration - .45) / .2));
        set("typical", up(length, 2.2, 3.2) * up(length, 11, 8));
        // То же, что perfect, но сюжет мог стоять и сам: слайд, схема, меню.
        double still = up(f.inside, .06, .025) * up(area, .03, .07) * up(area, .72, .6) * up(length, 1.7, 2.4) * up(length, 14, 10);
        double stood = f.head || f.tail ? 0 : still * up(f.gap, .2, .08) * up(f.quiet, .7, .9) * up(f.match, .5, .8) * up(Math.min(f.under0, f.under1), .3, .6);
        set("over", stood);
        over = stood * (1 - Math.min(1, get("crowd"))) * (1 - style[0]);
        set("froze", still * up(f.quiet, .8, .93) * up(most, .3, .6));
        // Слова и голос похожи на рекламные и в обычном обзоре. Без оформления вставки верим им меньше.
        double bare = 1 - Math.max(Math.max(stood, get("perfect")), get("ending"));
        set("barewords", bare * get("words"));
        set("barepromo", bare * get("promo"));
        shown = get("perfect") > .3 || get("ending") > .3 || stood > .3;
        proof = shown || get("words") >= .6 || get("brand") > 0 || get("mark") > 0 || get("link") > 0 || get("promo") > 0 || paid;
        // У вставки на краю ролика замирание видно только с одной стороны, поэтому вес у таких голосов свой.
        boolean border = f.head || f.tail;
        double votes = Math.min(.5, f.votes) * 2;
        double[] e = {f.told ? 1 : 0, f.exact ? 1 : 0, f.paused ? 1 : 0, f.resumed ? 1 : 0, f.chain ? 1 : 0, f.live ? 1 : 0, border ? 0 : votes, f.kin, Math.min(.5, f.gap),
            f.match, f.quiet, Math.min(1, f.inside * 10), Math.min(.3, Math.max(f.head ? 0 : f.loose0, f.tail ? 0 : f.loose1)) * 3, fill, get("empty"), get("leak"), Math.min(14, length) / 10, f.votes > 0 ? 1 : 0, get("step"), get("returned"), f.idle, border ? votes : 0,
            f.drift, Math.max(0, f.fore), f.snap, f.late, f.head || f.tail ? 0 : up(f.step, .12, .03), f.outer ? 1 : 0};
        System.arraycopy(e, 0, edge, 0, e.length);
    }

    double get(String name) {
        for (int i = 0; i < NAMES.length; i++) if (NAMES[i].equals(name)) return x[i];
        throw new IllegalArgumentException(name);
    }

    /** 0 до a, 1 после b, между ними ровно растёт. Если a больше b, наоборот. */
    private static double up(double v, double a, double b) {
        return Math.max(0, Math.min(1, (v - a) / (b - a)));
    }

    private static boolean within(List<double[]> list, double t) {
        for (double[] x : list) if (t > x[0] - .3 && t < x[1] + .3) return true;
        return false;
    }

    private void text(double a, double b, List<Bounds.Sample> samples, List<double[]> others, Words words, Speech.Model plate) {
        List<Bounds.Sample> in = new ArrayList<>(), out = new ArrayList<>();
        for (Bounds.Sample s : samples) {
            if (s.t > a + .1 && s.t < b - .05) in.add(s);
            // Край места бывает неточным, и плашка видна ещё полсекунды. Такой кадр не относится ни туда, ни сюда.
            else if ((s.t < a - .5 || s.t > b + .5) && !within(others, s.t)) out.add(s);
        }
        if (in.isEmpty()) return;
        Map<Integer, Integer> usual = new HashMap<>();
        for (Bounds.Sample s : out) {
            Set<Integer> here = new HashSet<>();
            for (Bounds.Line l : s.lines) here.add(l.kind);
            for (int k : here) usual.merge(k, 1, Integer::sum);
        }
        // Полоса субтитров: там надпись меняется всё время. Эти слова говорит сюжет, а не плашка.
        double[] band = band(out);
        Map<Integer, Bounds.Line> fresh = new java.util.LinkedHashMap<>();
        Map<Integer, Integer> seen = new HashMap<>();
        List<String> texts = new ArrayList<>();
        for (Bounds.Sample s : in) for (Bounds.Line l : s.lines) {
            if (l.key().length() < 2 || usual.getOrDefault(l.kind, 0) >= 2 || band != null && subtitle(l, in, band)) continue;
            texts.add(l.text);
            seen.merge(l.kind, 1, Integer::sum);
            Bounds.Line old = fresh.get(l.kind);
            if (old == null || old.y1 - old.y0 < l.y1 - l.y0) fresh.put(l.kind, l);
        }
        Words.Score score = words.score(texts);
        set("words", Math.min(5, score.sum) / 2.5);
        set("brand", score.kinds.contains("brand") ? 1 : 0);
        set("mark", mark(texts) ? 1 : 0);
        double name = 0;
        String known = "";
        for (Map.Entry<Integer, Bounds.Line> e : fresh.entrySet()) {
            Bounds.Line l = e.getValue();
            if (!words.strange(l.text)) continue;
            double value = Math.min(1, .35 * seen.get(e.getKey()) + (l.y1 - l.y0) * 6);
            if (value <= name) continue;
            name = value;
            known = l.text;
        }
        set("name", name);
        if (!fresh.isEmpty()) tokens = words.tokens(new ArrayList<>(fresh.values()));
        set("link", tokens.contains("#bot") || tokens.contains("#site") || tokens.contains("#at") ? 1 : 0);
        double talk = fresh.isEmpty() ? -3 : plate.score(tokens);
        set("talk", Math.max(-3, Math.min(4, talk)) + 3);
        set("fresh", Math.min(6, fresh.size()) / 6.0);
        if (band != null) set("stuck", stuck(in, out, band));
        // Края верны, если надписи плашки есть на всех страницах внутри и нет ни на одной рядом снаружи.
        int empty = 0, leak = 0, beside = 0;
        for (Bounds.Sample s : in) if (!has(s, fresh.keySet())) empty++;
        for (Bounds.Sample s : samples) if (s.t <= a - .1 && s.t > a - 1.7 || s.t >= b + .1 && s.t < b + 1.7) {
            beside++;
            if (has(s, fresh.keySet())) leak++;
        }
        set("empty", fresh.isEmpty() ? 0 : (double) empty / in.size());
        set("leak", beside == 0 ? 0 : (double) leak / beside);
        StringBuilder n = new StringBuilder();
        for (Words.Hit h : score.hits) n.append(h.kind).append(':').append(h.key).append(' ');
        if (name > 0) n.append(String.format(java.util.Locale.ROOT, "имя:%s %.1f ", known, name));
        n.append(String.format(java.util.Locale.ROOT, "плашка %.1f", talk));
        note = n.toString();
    }

    private static boolean has(Bounds.Sample s, Set<Integer> kinds) {
        for (Bounds.Line l : s.lines) if (kinds.contains(l.kind)) return true;
        return false;
    }

    /** Закон велит подписывать рекламу словом «реклама» или меткой erid. */
    static boolean mark(List<String> texts) {
        for (String s : texts) {
            String k = Words.skeleton(s);
            if (k.startsWith(AD) && k.length() <= 34 || k.contains("erid") && k.length() > 8 || k.startsWith("sponsored") || k.contains("paidpartnership")
                    || k.contains(RIGHTS)) return true;
        }
        return false;
    }

    private static boolean inside(double[] band, Bounds.Line l) {
        double y = (l.y0 + l.y1) / 2;
        return y > band[0] && y < band[1] && Math.abs((l.x0 + l.x1) / 2 - .5) < .2;
    }

    /** Надпись стоит в полосе субтитров, такого же размера, как они, и на соседних кадрах уже другая. */
    private static boolean subtitle(Bounds.Line l, List<Bounds.Sample> in, double[] band) {
        if (!inside(band, l) || l.y1 - l.y0 > band[2] * 1.5 || l.y1 - l.y0 < band[2] * .6) return false;
        int same = 0;
        String k = l.key();
        for (Bounds.Sample s : in) for (Bounds.Line o : s.lines) if (inside(band, o) && (o.key().equals(k) || k.length() >= 5 && Words.alike(o.key(), k))) {
            same++;
            break;
        }
        return same < 2 || same < in.size() * .4;
    }

    /** Полоса, где почти на каждом кадре стоит новая надпись: верх, низ и обычная высота строки. null: субтитров нет. */
    private static double[] band(List<Bounds.Sample> out) {
        if (out.size() < 6) return null;
        int[] count = new int[25];
        for (int i = 1; i < out.size(); i++) {
            Set<String> before = new HashSet<>();
            for (Bounds.Line l : out.get(i - 1).lines) before.add(l.key());
            boolean[] here = new boolean[25];
            for (Bounds.Line l : out.get(i).lines) if (Math.abs((l.x0 + l.x1) / 2 - .5) < .2 && !before.contains(l.key()))
                here[Math.max(0, Math.min(24, (int) ((l.y0 + l.y1) * 12.5)))] = true;
            for (int k = 0; k < 25; k++) if (here[k]) count[k]++;
        }
        int top = 0;
        for (int k = 1; k < 24; k++) if (count[k - 1] + count[k] + count[k + 1] > count[Math.max(0, top - 1)] + count[top] + count[top + 1]) top = Math.max(1, k);
        int sum = count[Math.max(0, top - 1)] + count[top] + count[Math.min(24, top + 1)];
        if (sum < (out.size() - 1) * .4) return null;
        double[] band = {(top - 1) / 25.0 - .005, (top + 2) / 25.0 + .005, 0};
        List<Float> high = new ArrayList<>();
        for (Bounds.Sample s : out) for (Bounds.Line l : s.lines) if (inside(band, l)) high.add(l.y1 - l.y0);
        java.util.Collections.sort(high);
        band[2] = high.isEmpty() ? .04 : high.get(high.size() / 2);
        return band;
    }

    /** Субтитры сюжета шли и вдруг остановились или пропали. 1: точно. */
    private static double stuck(List<Bounds.Sample> in, List<Bounds.Sample> out, double[] band) {
        double was = change(out, band), now = change(in, band);
        return Math.max(0, Math.min(1, was - now));
    }

    private static double change(List<Bounds.Sample> list, double[] band) {
        int n = 0, count = 0;
        for (int i = 1; i < list.size(); i++) {
            if (list.get(i).t - list.get(i - 1).t > 1.6) continue;
            count++;
            Set<String> before = new HashSet<>();
            for (Bounds.Line l : list.get(i - 1).lines) if (inside(band, l)) before.add(l.key());
            for (Bounds.Line l : list.get(i).lines) if (inside(band, l) && !before.contains(l.key())) {
                n++;
                break;
            }
        }
        return count == 0 ? 0 : (double) n / count;
    }

    @Override
    public String toString() {
        return Arrays.toString(x);
    }
}
