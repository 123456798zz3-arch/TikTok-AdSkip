package app.adskip;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Поиск рекламы в одном ролике. Сначала монтаж: он виден сразу, без чтения текста, и почти всегда уже показывает, где
 * вставка и где её края. Текст читаем только там, где монтаж похож на вставку, и по всем приметам вместе решает Verdict.
 * Потом обходим остальной ролик: плашка поверх идущего сюжета монтажом не видна, её выдают слова, а решение то же.
 * Работает в одном потоке. Из других потоков можно читать только found(), draft(), complete(), rough() и failed().
 */
public class Scan implements Bounds.Io {
    /** Страница: надписи одного кадра. */
    public static final class Page {
        public final List<Bounds.Line> lines;

        public Page(List<Bounds.Line> lines) {
            this.lines = lines;
        }
    }

    /** Кадры ролика. Их номера идут по 30 в секунду, кадр k стоит на экране в середине своей тридцатой доли. */
    public interface Source {
        double duration();

        /** Ждёт, пока разобрано не меньше least первых кадров или весь ролик. Ответ: сколько разобрано. */
        int reach(int least) throws Bounds.Stop;

        /** Уменьшенная картинка разобранного кадра. */
        int[] at(int mark);

        /** Надписи кадра. null: кадра нет. Stop(true): кадр есть, а прочитать его не удалось. */
        Page read(int mark) throws Bounds.Stop;

        /** Этот кадр попросят следующим. Если он под рукой, его можно начать читать заранее. */
        default void soon(int mark) {}
    }

    /** Место, похожее на вставку. */
    static final class Place {
        final Montage.Find find;
        final double start, end;
        /** Балл по одному монтажу, балл без надписей и балл сейчас. */
        double bare = -99, early = -99, score = -99, edge;
        /** Всё нужное рядом прочитано. */
        boolean read;
        /** Рекламу здесь нашли слова или соседний вариант. Такое место читаем, даже если монтаж надежды не дал. */
        boolean asked;
        /** Края уточнили по нескольким страницам. Полное решение по словам ещё впереди. */
        boolean brief;
        Traits traits;
        /** Чем место отличается от остального ролика, и сколько кадров было разобрано, когда это считали. */
        double[] rate;
        int rated = -1;
        /** С какими местами уже сравнили и какие оказались той же вставкой. */
        final Map<Place, Double> twins = new java.util.IdentityHashMap<>();
        /** Плеер узнаёт вставку по объекту, поэтому он один на всё время. */
        Bounds.Seg seg;

        Place(Montage.Find find, double duration) {
            this.find = find;
            start = find.head ? 0 : find.from / 30.0;
            end = find.tail ? duration : find.to / 30.0;
        }

        boolean meets(Place o) {
            return Math.min(end, o.end) > Math.max(start, o.start);
        }

        /** Та же вставка с чуть другими краями. */
        boolean same(Place o) {
            return Math.min(end, o.end) - Math.max(start, o.start) >= .45 * (Math.max(end, o.end) - Math.min(start, o.start));
        }

        /** Большая ли это часть ролика: 0 до трети, 1 больше половины. */
        double big(double duration) {
            return Math.max(0, Math.min(1, ((end - start) / duration - .35) / .2));
        }

        double rank(Place top) {
            double more = .1 * (score - top.score);
            return edge + (find.told ? Math.max(-FAR, more) : more);
        }
    }

    /** Кусок монтажа с запасом назад: вставка длиннее не бывает. */
    private static final double BACK = 24, BLOCK = 60;
    /** Места с меньшим баллом рекламой не становились ни разу, что бы на них ни было написано. */
    double hope = Weights.HOPE;
    /** Пока прочитано не всё, баллу верим с запасом. */
    private static final double PART = 1.5, BLIND = 3.5;
    /** На столько меньший балл нужен плашке поверх замершего сюжета: он продолжится с того же кадра, и ошибка почти ничего не отнимет. */
    private static final double SAFE = 3;
    /**
     * На столько больший балл нужен месту, которое заняло бы большую часть ролика. Настоящая вставка редко длиннее четверти
     * ролика, а ошибка отняла бы здесь весь сюжет: так бывает, когда шутка идёт в меню игры.
     */
    private static final double WHOLE = 3;
    /** На столько секунд край рекламы у края ролика переносим до склейки. */
    private static final double CUT = 1;
    /** На столько больший балл нужен крайней сцене: кроме слов на ней, о рекламе ничего не говорит. */
    private static final double SCENE = 2;
    /** Без единого доказательства не хватит никакого балла. */
    private static final double NEVER = 1e9;
    /** Больше этого повтор вставки в другом месте ролика к баллу не добавит. */
    private static final double DOUBLE = 2;
    /** На сколько баллов вариант с более точными краями может уступать лучшему. Пока прочитано не всё, баллы скачут, и запас больше. */
    private static final double NEAR = 4, LOOSE = 2;
    /** У мест, которые нашли слова, своя шкала баллов. Их края берём и при меньшем балле, но только если они заметно точнее. */
    private static final double FAR = 1;
    private static final int WIDTH = Montage.W, THUMBS = 300, MISSES = 12, BROKEN = 40;
    /** Сколько отсеянных мест перечитываем вокруг найденных слов. */
    private static final int ASKED = 6;
    /** Сколько следующих страниц просить заранее: читают их два потока. */
    private static final int AHEAD = 2;
    /** Через сколько непрочитанных секунд надпись ещё считается той же самой, а не новым показом. */
    private static final double GAP = 7;
    /** За сколько до конца ролика читаем последнюю страницу. */
    static final double CLOSE = .12;
    /** Столько секунд впереди просмотра ролик на экране должен быть прочитан раньше, чем возьмёмся за следующие ролики. */
    static final double MARGIN = 14;

    private final Words words;
    private final Bounds bounds;
    private final Verdict verdict;
    /** Меняется, только если ролик закрыли и открыли снова. */
    private Source source;
    private final Supplier<Speech> voice;
    private final boolean paid;
    private final int frames;
    private final Montage.Style style;
    private final List<Bounds.Sample> samples = new ArrayList<>();
    private final List<Place> places = new ArrayList<>();
    /** Места, похожие на вставку уже по одному монтажу, длинные впереди. */
    private final List<Montage.Find> strong = new ArrayList<>();
    /** Они же и места, которые нашли слова. Вместе с выбранными это всё, что может оказаться другой вставкой того же ролика. */
    private final List<Place> likely = new ArrayList<>();
    private List<Place> chosen = Collections.emptyList();
    private final List<Bounds.Seg> denied = new ArrayList<>();
    private final List<Double> queue = new ArrayList<>();
    /** Разные надписи ролика, по одной каждого вида. */
    private final List<Bounds.Line> kinds = new ArrayList<>();
    /** Страницы со словами внутри мест, которые ещё читаются. Если место окажется не рекламой, слова проверим отдельно. */
    private final List<Bounds.Sample> waiting = new ArrayList<>();
    /** Одно из решений по словам прервал другой ролик. Реклама уже почти найдена, продолжить нужно при первой возможности. */
    private boolean cut;
    private final Map<Integer, byte[]> thumbs = new HashMap<>();
    private final Map<Double, Boolean> curious = new HashMap<>();
    private final Set<String> weighed = new HashSet<>();
    /** Страницы, с которых края найденной рекламы уже сверили, когда прочитали весь ролик. */
    private final Set<Bounds.Sample> checked = new HashSet<>();
    /** Надписи с рекламными словами, которые стоят дольше любой рекламы, и те, про которые известно, что это не так. */
    private final Set<Integer> own = new HashSet<>(), passing = new HashSet<>();
    private boolean settling;
    /** Страницы, с которых уже пробовали быстро уточнить края. */
    private final Set<Bounds.Sample> hurried = new HashSet<>();
    private volatile List<Bounds.Seg> found = Collections.emptyList();
    private volatile Bounds.Seg draft;
    private volatile boolean complete, rough;
    private volatile String failed = "";
    private Speech speech = Speech.NONE;
    /** Докуда разобран монтаж. */
    private int mounted;
    /** Докуда кадры уже готовы: проверка слов ждёт их и дальше монтажа. */
    private int ready;
    private int misses, broken, fresh;

    /** voice: речь ролика, может прийти позже. paid: автор сам отметил ролик как рекламный. */
    public Scan(Words words, Verdict verdict, Source source, Supplier<Speech> voice, boolean paid) {
        this.words = words;
        this.verdict = verdict;
        this.source = source;
        this.voice = voice;
        this.paid = paid;
        bounds = new Bounds(words);
        frames = Math.max(1, (int) (source.duration() * 30));
        style = new Montage.Style(frames);
    }

    /** Весь ролик просмотрен. */
    public boolean complete() {
        return complete;
    }

    /** Монтаж всего ролика разобран, и подозрительные места прочитаны. Дальше только обход. */
    public boolean rough() {
        return rough;
    }

    /** Тот же ролик открыли снова. Прочитанное остаётся, кадры даёт новый источник. */
    void resume(Source source) {
        this.source = source;
        failed = "";
        broken = 0;
        ready = 0;
        thumbs.clear();
    }

    /** Ролик закрыли, но помним. Картинки, если понадобятся, разберутся снова. */
    void rest() {
        thumbs.clear();
    }

    /** Ролик на экране: рядом с просмотром остались непрочитанные секунды. */
    boolean pressing(double from, double margin) {
        if (complete || !failed.isEmpty()) return false;
        double end = duration();
        int i = 0;
        for (double t = Math.min(.5, end / 2); t < end - .08 && t < from + margin; t++, i++)
            if (i % 2 == 0 && t >= from && !seen(t, .045) && !inside(found, t)) return true;
        return cut || !queue.isEmpty();
    }

    /** Почему просмотр бросили. Пустая строка: не бросили. */
    public String failed() {
        return failed;
    }

    /** Реклама, края которой ещё уточняются, или null. */
    public Bounds.Seg draft() {
        return draft;
    }

    @Override
    public List<Bounds.Seg> found() {
        return found;
    }

    public List<Bounds.Sample> samples() {
        return Collections.unmodifiableList(samples);
    }

    List<Place> places() {
        return places;
    }

    Speech speech() {
        return speech;
    }

    /** Докуда дошёл просмотр, для отчёта. */
    String progress() {
        return "Разобрано кадров " + mounted + " из " + frames + ", прочитано страниц " + samples.size() + (complete ? ", ролик просмотрен весь" : rough ? ", шёл обход остальных секунд" : ", читались подозрительные места")
            + (failed.isEmpty() ? "" : ", сбой " + failed);
    }

    private static int mark(double t) {
        return (int) Math.floor(t * 30 + .01);
    }

    // --- Кадры для Bounds ------------------------------------------------

    @Override
    public double duration() {
        return source.duration();
    }

    @Override
    public int width() {
        return WIDTH;
    }

    @Override
    public byte[] thumb(double t) throws Bounds.Stop {
        if (!(t < duration())) return null;
        int mark = Math.max(0, Math.min(frames - 1, mark(t)));
        byte[] image = thumbs.get(mark);
        if (image != null) return image;
        ready = Math.max(ready, Math.min(frames, source.reach(mark + 1)));
        if (thumbs.size() > THUMBS) thumbs.clear();
        thumbs.put(mark, image = Montage.unpack(source.at(mark)));
        return image;
    }

    @Override
    public List<Bounds.Line> lines(double t) throws Bounds.Stop {
        Bounds.Sample s = look(t);
        return s == null ? null : s.lines;
    }

    @Override
    public void soon(double t) {
        if (t > .05 && t < duration() - .05 && !seen(t, .045)) source.soon(Math.min(frames - 1, mark(t)));
    }

    /** Черновик показываем плееру, только если и он похож на рекламу по всем приметам. У найденной рекламы края уже есть. */
    @Override
    public void draft(Bounds.Seg s) {
        for (Bounds.Seg f : found) if (s != null && s.end > f.start && s.start < f.end) s = null;
        double top = -99;
        if (s != null) for (Montage.Find f : montage(0).at(s.start, s.end)) {
            f.sum = s.score;
            Place p = new Place(f, duration());
            weigh(p);
            top = Math.max(top, p.score - WHOLE * p.big(duration()));
        }
        draft = s != null && top >= Verdict.LEAST + PART / 2 ? s : null;
    }

    private boolean seen(double t, double gap) {
        for (Bounds.Sample s : samples) if (Math.abs(s.t - t) < gap) return true;
        return false;
    }

    /** Прочитанный кадр возле этой секунды. Если его ещё нет, читает и добавляет в список. */
    Bounds.Sample look(double t) throws Bounds.Stop {
        for (Bounds.Sample s : samples) if (Math.abs(s.t - t) < .045) return s;
        if (!(t < duration())) return null;
        // Картинка раньше текста: чтение долгое, и после него уступать другому ролику уже незачем.
        byte[] image = thumb(t);
        Page page = source.read(Math.max(0, Math.min(frames - 1, mark(t))));
        if (page == null) return null;
        List<Bounds.Line> lines = bounds.whole(page.lines);
        for (Bounds.Line l : lines) {
            l.kind = kind(l);
            l.own = own.contains(l.kind);
        }
        Bounds.Sample s = new Bounds.Sample(t, lines, image, telling(lines));
        int i = samples.size();
        while (i > 0 && samples.get(i - 1).t > t) i--;
        samples.add(i, s);
        fresh++;
        broken = 0;
        if (s.hits) settle(s);
        return s;
    }

    private boolean telling(List<Bounds.Line> lines) {
        for (Bounds.Line l : lines) if (!l.own && words.telling(l.text)) return true;
        return false;
    }

    /**
     * Рекламное слово бывает и в заголовке, который стоит весь ролик. Узнать его нужно сразу: иначе поиск краёв читает вокруг него
     * десятки страниц, а настоящая реклама тем временем проходит. Реклама не бывает длиннее LONGEST, поэтому хватает одной страницы на таком
     * расстоянии и одной посередине.
     */
    private void settle(Bounds.Sample s) {
        if (settling || inside(found, s.t)) return;
        settling = true;
        try {
            for (Bounds.Line l : s.lines) {
                if (l.own || passing.contains(l.kind) || !words.telling(l.text)) continue;
                double[] run = run(l.kind, s.t);
                if (run[2] < 3 || run[1] - run[0] < 2.5) continue;
                if (run[1] - run[0] <= Bounds.LONGEST) {
                    double t = beyond(run[0], run[1]);
                    if (t < 0) continue;
                    if (!shows(t, l.kind) || !shows(Math.floor((t > run[1] ? run[1] + t : run[0] + t) / 2) + .5, l.kind)) {
                        passing.add(l.kind);
                        continue;
                    }
                    run = run(l.kind, s.t);
                }
                if (run[1] - run[0] > Bounds.LONGEST && run[2] >= run[3] * .8) own(l.kind);
            }
        } catch (Bounds.Stop e) {
            // Эта страница уже прочитана, терять её нельзя. Дальнюю спросим, когда слова встретятся снова.
            if (e.broken) broken++;
        } finally {
            settling = false;
        }
    }

    private boolean shows(double t, int kind) throws Bounds.Stop {
        Bounds.Sample s = look(t);
        return s != null && has(s, kind);
    }

    /**
     * Сколько эта надпись видна подряд вокруг страницы t: первая и последняя секунда, страниц с ней и всего страниц между ними. Соседние
     * страницы с ней могут стоять и через GAP секунд, остальное между ними просто не прочитано. Найденная реклама не в счёт.
     */
    private double[] run(int kind, double t) {
        double[] run = {t, t, 0, 0};
        for (int i = samples.size() - 1; i >= 0; i--) {
            Bounds.Sample s = samples.get(i);
            if (s.t < run[0] && run[0] - s.t <= GAP && has(s, kind) && !inside(found, s.t)) run[0] = s.t;
        }
        for (Bounds.Sample s : samples) if (s.t > run[1] && s.t - run[1] <= GAP && has(s, kind) && !inside(found, s.t)) run[1] = s.t;
        for (Bounds.Sample s : samples) if (s.small != null && s.t >= run[0] && s.t <= run[1] && !inside(found, s.t)) {
            run[3]++;
            if (has(s, kind)) run[2]++;
        }
        return run;
    }

    /** Готовый кадр, который не может быть в одной рекламе с этими. Из тех, что понадобятся и обходу. -1: такого пока нет. */
    private double beyond(double from, double to) throws Bounds.Stop {
        double t = .5 + 2 * Math.ceil((from + Bounds.LONGEST - .3) / 2);
        if (t < duration() - .08 && t * 30 + 1 < source.reach(0)) return t;
        t = .5 + 2 * Math.floor((to - Bounds.LONGEST - .7) / 2);
        return t > 0 ? t : -1;
    }

    private static boolean has(Bounds.Sample s, int kind) {
        for (Bounds.Line l : s.lines) if (l.kind == kind) return true;
        return false;
    }

    private void own(int kind) {
        own.add(kind);
        for (Bounds.Sample s : samples) if (has(s, kind)) {
            for (Bounds.Line l : s.lines) if (l.kind == kind) l.own = true;
            s.hits = telling(s.lines);
        }
        for (java.util.Iterator<Bounds.Sample> i = waiting.iterator(); i.hasNext(); ) if (!i.next().hits) i.remove();
        curious.clear();
    }

    /**
     * Номер надписи. Подпись автора и заголовок стоят весь ролик, но читаются каждый раз с новой опечаткой. Поэтому похожая
     * надпись на том же месте считается той же самой.
     */
    private int kind(Bounds.Line l) {
        String key = l.key();
        for (int i = 0; i < kinds.size(); i++) if (kinds.get(i).key().equals(key)) return i;
        if (key.length() >= 5) for (int i = 0; i < kinds.size(); i++) {
            Bounds.Line o = kinds.get(i);
            if (o.key().length() >= 5 && Math.abs(l.y0 + l.y1 - o.y0 - o.y1) < .04 && Math.abs(l.x0 + l.x1 - o.x0 - o.x1) < .12 && Words.typo(key, o.key())) return i;
        }
        kinds.add(l);
        return kinds.size() - 1;
    }

    // --- Порядок просмотра -----------------------------------------------

    private static boolean inside(List<Bounds.Seg> list, double t) {
        for (Bounds.Seg s : list) if (t >= s.start - .05 && t < s.end) return true;
        return false;
    }

    /**
     * Один шаг: новый кусок монтажа, одна страница текста или последняя проверка. from: место воспроизведения, а у роликов,
     * которые ещё не на экране, ноль. Ответ false: делать больше нечего, ролик просмотрен или брошен.
     */
    public boolean step(double from) {
        if (complete || !failed.isEmpty()) return false;
        if (!(duration() > 2)) return close();
        try {
            // После повторного открытия кадры разбираются заново. Монтажу нужны все, на которых он остановился.
            if (source.reach(0) < mounted && source.reach(mounted) < mounted) {
                fail("decoder");
                return false;
            }
            Speech said = voice.get();
            if (said != speech) {
                speech = said;
                weigh();
            }
            if (mount(from)) return failed.isEmpty();
            Double t = next(from);
            revisit();
            if (t == null) {
                if (mounted == frames) return finish();
                source.reach(goal(from));
                return true;
            }
            Bounds.Sample s = look(t);
            queue.remove(t);
            if (s == null) {
                samples.add(place(t), new Bounds.Sample(t, Collections.<Bounds.Line>emptyList(), null, false));
                if (++misses > MISSES) fail("frames");
                return failed.isEmpty();
            }
            misses = 0;
            near(s);
            accept(s);
            if (rough && queue.isEmpty()) plates();
        } catch (Bounds.Stop e) {
            // Незаконченное попросим снова. Если уступили другому ролику, это не сбой.
            if (e.broken && ++broken > BROKEN) fail("reader");
        }
        return failed.isEmpty();
    }

    private int place(double t) {
        int i = samples.size();
        while (i > 0 && samples.get(i - 1).t > t) i--;
        return i;
    }

    private boolean close() {
        complete = rough = true;
        thumbs.clear();
        return false;
    }

    private void fail(String reason) {
        failed = reason;
        thumbs.clear();
    }

    /** До какого кадра разбирать монтаж в следующий раз. У ролика на экране куски короче: реклама может быть уже рядом. */
    private int goal(double from) {
        double end = duration(), now = mounted / 30.0;
        double to = from > 0 ? Math.max(from + 12, mounted == 0 ? 12 : now + 20) : now + BLOCK;
        return to > end - 10 ? frames : (int) (to * 30);
    }

    /** Разбирает готовый кусок монтажа. false: нового куска пока нет, а почитать уже есть что. */
    private boolean mount(double from) throws Bounds.Stop {
        if (mounted >= frames) return false;
        int goal = goal(from), have = source.reach(0);
        if (have < goal) {
            if (page(from) != null) return false;
            have = source.reach(goal);
        }
        int to = Math.min(frames, have), a = (int) Math.max(0, mounted - BACK * 30);
        // Остаток короче десяти секунд берём вместе с этим куском.
        if (to > frames - 300 && to < frames) to = Math.min(frames, source.reach(frames));
        // Декодер остановился раньше конца ролика, новых кадров не будет.
        if (to <= mounted) {
            fail("decoder");
            return true;
        }
        Montage m = new Montage(source::at, a, to, a == 0, to == frames);
        for (Montage.Find f : m.find()) add(f);
        style.learn(source::at, Math.max(0, mounted - 60), to, frames);
        mounted = to;
        weigh();
        return true;
    }

    private Montage montage(int from) {
        int to = Math.max(1, Math.max(mounted, ready));
        return new Montage(source::at, from, to, from == 0, to == frames);
    }

    private Place add(Montage.Find f) {
        for (Place p : places) if (Math.abs(p.find.from - f.from) <= 1 && Math.abs(p.find.to - f.to) <= 1 && p.find.head == f.head && p.find.tail == f.tail && p.find.told == f.told) {
            p.find.votes = Math.max(p.find.votes, f.votes);
            return p;
        }
        Place p = new Place(f, duration());
        places.add(p);
        if (f.outer) return p;
        if (f.strong()) {
            int i = strong.size();
            while (i > 0 && strong.get(i - 1).length() < f.length()) i--;
            strong.add(i, f);
        }
        if (f.strong() || f.told) likely.add(p);
        return p;
    }

    /** Секунды с текстом, которые нужны месту: сначала внутри от середины, потом по бокам. */
    private List<Double> pages(Place p) {
        List<Double> in = new ArrayList<>(), out = new ArrayList<>();
        double middle = (p.start + p.end) / 2;
        for (double t = Math.floor(p.start) + .5; t < p.end - .05; t++) if (t > p.start + .1) in.add(t);
        // В короткой вставке целых страниц мало, добавляем промежуточные.
        if (in.size() < 3) for (double t = Math.ceil(p.start + .1); t < p.end - .05; t++) if (t > p.start + .1) in.add(t);
        in.sort((a, b) -> Double.compare(Math.abs(a - middle), Math.abs(b - middle)));
        for (double t = Math.floor(p.start - .5) - .5, n = 0; n < 2; t--) if (t < p.start - .5) {
            n++;
            if (t > .05) out.add(t);
        }
        for (double t = Math.ceil(p.end) + .5, n = 0; n < 2; t++) {
            n++;
            if (t < duration() - .08) out.add(t);
        }
        out.sort((a, b) -> Double.compare(Math.abs(a - middle), Math.abs(b - middle)));
        List<Double> all = new ArrayList<>(in.subList(0, Math.min(2, in.size())));
        all.addAll(out.subList(0, Math.min(2, out.size())));
        all.addAll(in.subList(Math.min(2, in.size()), in.size()));
        all.addAll(out.subList(Math.min(2, out.size()), out.size()));
        return all;
    }

    /** Место раньше других, если оно больше похоже на вставку. У ролика на экране ближайшая вставка нужна раньше дальней. */
    private static double order(Place p, double from) {
        double wait = from <= 0 ? 0 : p.end < from ? 60 : Math.max(0, p.start - from);
        return wait - 2 * Math.max(p.early, p.score);
    }

    /** Следующая страница подозрительного места. null: по монтажу читать больше нечего. */
    private Double page(double from) {
        List<Place> line = new ArrayList<>();
        for (Place p : places) if (open(p)) line.add(p);
        line.sort((a, b) -> Double.compare(order(a, from), order(b, from)));
        Double first = null;
        int ahead = 0;
        for (Place p : line) {
            boolean read = true;
            for (double t : pages(p)) {
                if (seen(t, .045)) continue;
                read = false;
                if (first == null) first = t;
                else if (t != first) {
                    soon(t);
                    if (++ahead == AHEAD) return first;
                }
            }
            p.read = read;
        }
        return first;
    }

    /** Какую секунду читать дальше. null: читать нечего. */
    private Double next(double from) {
        Double t = page(from);
        if (t != null) return t;
        if (mounted < frames && mounted < (from + 45) * 30) return null;
        rough = mounted == frames;
        // Из очереди страница уходит, когда прочитана: чтение могут и прервать.
        while (!queue.isEmpty()) {
            t = queue.get(0);
            if (t > .05 && t < duration() - .08 && !seen(t, .045) && !inside(found, t)) return t;
            queue.remove(0);
        }
        return sweep(from);
    }

    /**
     * Обход. Сначала секунды, где голос похож на рекламный, потом ближайшие к просмотру, потом середина и конец: вставки чаще
     * всего там. Сперва каждая вторая секунда, пропущенные только рядом с чем-то похожим на рекламу.
     */
    private Double sweep(double from) {
        List<double[]> line = new ArrayList<>();
        double end = duration(), close = end - CLOSE;
        // К последнему кадру в рекламе появляются все надписи, а целая секунда на него попадает редко.
        if (mounted == frames && !seen(close, .045) && !inside(found, close)) line.add(new double[]{4, close});
        int i = 0;
        for (double t = Math.min(.5, end / 2); t < end - .08; t++, i++) {
            if (seen(t, .045) || inside(found, t) || t * 30 >= mounted) continue;
            boolean even = i % 2 == 0;
            if (!even && !wanted(t)) continue;
            double order = t < from ? 5 : from > 0 && t < from + MARGIN ? 1 : Math.abs(t / end - .5) < .2 || t > end - 8 ? 2 : 3;
            if (spoken(t)) order = 0;
            line.add(new double[]{order * 2 + (even ? 0 : 1) + t / 1e4, t});
        }
        line.sort((a, b) -> Double.compare(a[0], b[0]));
        for (int k = 1; k <= AHEAD && k < line.size(); k++) soon(line.get(k)[1]);
        return line.isEmpty() ? null : line.get(0)[1];
    }

    private boolean spoken(double t) {
        for (Speech.Window w : speech.windows) if (w.score > -.5 && t > w.start - 1 && t < w.end + 1) return true;
        return false;
    }

    /** Пропущенная секунда нужна, если рядом было что-то похожее на рекламу. Остальные дают только лишнее чтение. */
    private boolean wanted(double t) {
        for (Bounds.Sample s : samples) if (Math.abs(s.t - t) < 1.05) {
            Boolean known = curious.get(s.t);
            if (known == null) {
                known = s.hits;
                for (Bounds.Line l : s.lines) known |= !l.own && (words.line(l.text) != null || words.weak(l.text, Collections.<String>emptyList()) != null);
                curious.put(s.t, known);
            }
            if (known) return true;
        }
        return false;
    }

    /** Читать больше нечего. Последний раз смотрим на все места: теперь известно, какие надписи свои для ролика. */
    private boolean finish() {
        if (!plates()) return failed.isEmpty();
        if (!waiting.isEmpty() || !queue.isEmpty() || next(0) != null) return true;
        if (!again()) return failed.isEmpty();
        // Сверка могла открыть место, которое ещё не дочитано.
        if (next(0) != null) return true;
        weigh();
        return close();
    }

    // --- Решение ---------------------------------------------------------

    /** Балл места. Если по монтажу надежды нет, надписи его не спасут, и разбирать их незачем. */
    private void weigh(Place p) {
        List<double[]> others = new ArrayList<>();
        for (List<Place> list : Arrays.asList(likely, chosen))
            for (Place o : list) if (o.find.to < p.find.from - 15 || o.find.from > p.find.to + 15) others.add(new double[]{o.start, o.end});
        double twin = 0;
        List<Montage.Find> twins = new ArrayList<>();
        // Сравнивать кадры долго, поэтому только там, где это может что-то изменить.
        if (p.bare >= hope - DOUBLE) for (Place o : places) {
            if (o == p || o.bare < hope - DOUBLE || Math.abs(o.find.length() - p.find.length()) > .25 || o.meets(p)) continue;
            Double same = p.twins.get(o);
            if (same == null) {
                p.twins.put(o, same = montage(0).twin(p.find, o.find));
                o.twins.put(p, same);
            }
            twin = Math.max(twin, same);
            if (same > .7) twins.add(o.find);
        }
        double crowd = Montage.crowd(strong, p.find, twins, duration());
        if (p.rated != mounted) {
            p.rate = style.rate(p.find);
            p.rated = mounted;
        }
        p.traits = new Traits(p.find, null, others, words, speech, verdict.plate, duration(), crowd, twin, p.rate, paid);
        p.score = p.early = p.find.told ? 0 : verdict.early(p.traits);
        if (p.bare == -99) p.bare = p.early;
        if (p.early < hope && !p.asked) return;
        p.traits = new Traits(p.find, samples, others, words, speech, verdict.plate, duration(), crowd, twin, p.rate, paid);
        p.score = verdict.score(p.traits, p.find.told);
        p.edge = verdict.edge(p.traits);
    }

    /** Место отсеяли по одному монтажу, и слов на нём ещё не искали. */
    private boolean shut(Place p) {
        return !p.find.told && !p.asked && p.early < hope && p.end - p.start <= 22;
    }

    /** Возвращает к проверке лучшие из отсеянных мест. Крайних сцен в ролике немного, их проверяем все. */
    private void wake(List<Place> shut) {
        shut.sort((a, b) -> Double.compare(b.early, a.early));
        int n = 0;
        for (Place p : shut) if (p.find.outer || n++ < ASKED) ask(p);
    }

    private void ask(Place p) {
        if (p.asked || p.find.told || p.early >= hope) return;
        p.asked = true;
        weigh(p);
    }

    void weigh() {
        // Новым местам сначала нужен балл без сравнения с другими.
        for (Place p : new ArrayList<>(places)) if (p.bare == -99) weigh(p);
        for (Place p : places) weigh(p);
        fresh = 0;
        choose();
    }

    /** Новая страница меняет балл соседних мест, а раз в несколько страниц и остальных. */
    private void near(Bounds.Sample s) {
        if (fresh >= 8) {
            weigh();
            return;
        }
        boolean any = false;
        for (Place p : places) if (s.t > p.start - 2.6 && s.t < p.end + 2.6) {
            weigh(p);
            any = true;
        }
        if (any) choose();
    }

    /** Какой балл нужен месту сейчас. Чем меньше прочитано, тем больше запас. */
    double least(Place p) {
        int in = 0, out = 0;
        for (Bounds.Sample s : samples) {
            if (s.t > p.start + .1 && s.t < p.end - .05) in++;
            else if (s.t < p.start - .5 && s.t > p.start - 3 || s.t > p.end + .5 && s.t < p.end + 3) out++;
        }
        if (p.traits == null || !p.traits.proof) return NEVER;
        double big = p.big(duration()), least = Verdict.LEAST + WHOLE * big - SAFE * p.traits.over * (1 - big) + (p.find.outer ? SCENE : 0);
        if (in == 0) least += BLIND;
        else if (!p.read && (in < 2 || out < 2)) least += PART;
        // Уже показанное плееру не отбираем из-за мелочи.
        return p.seg != null && found.contains(p.seg) ? least - .3 : least;
    }

    /** Лучшие места без наложений. У одной вставки бывает несколько вариантов краёв: балл выбирает вставку, края выбирает edge. */
    void choose() {
        List<Place> good = new ArrayList<>(), kept = new ArrayList<>();
        for (Place p : places) if (p.end - p.start >= 1.2 && p.end - p.start <= 22 && p.score >= least(p)) good.add(p);
        // Крайние сцены в запасе: берём их, только если точнее ничего нет.
        good.sort((a, b) -> a.find.outer != b.find.outer ? a.find.outer ? 1 : -1 : Double.compare(b.score, a.score));
        for (Place p : good) {
            if (meets(kept, p) || rest(kept, p)) continue;
            if (p.find.outer) {
                kept.add(scene(p, kept));
                continue;
            }
            // Вставка найдена. Другие её края по монтажу могли и отсеяться, теперь сравниваем все.
            for (Place o : places) if (o.same(p)) ask(o);
            Place best = p;
            double near = Math.max(least(p), p.score) - NEAR - (rough ? 0 : LOOSE);
            // Что это реклама, уже решено. Поэтому от краёв по словам полного балла не ждём.
            for (Place o : places) if (!o.find.outer && o.same(p) && (o.score >= near || o.find.told && o.score >= (o.brief ? 0 : Math.min(least(o), Verdict.LEAST))) && o.rank(p) > best.rank(p) && !meets(kept, o)) best = o;
            kept.add(cut(best, kept));
        }
        List<Bounds.Seg> out = new ArrayList<>();
        for (Place p : kept) {
            if (p.seg == null) p.seg = new Bounds.Seg(p.start, p.end, p.score, p.find.quiet > .8, !p.find.told, "", Collections.singletonList(p.traits.note));
            out.add(p.seg);
        }
        chosen = kept;
        if (!out.equals(found)) found = Collections.unmodifiableList(out);
    }

    /**
     * Реклама у самого края ролика. Плашка встаёт со склейкой, а надписи на ней проявляются позже, и по ним начало выходит
     * поздним. Поэтому край переносим на ближайшую склейку, если до неё не больше секунды.
     */
    private Place cut(Place p, List<Place> kept) {
        boolean tail = p.end > duration() - .1, head = p.start < .1;
        Place best = p;
        for (Place o : places) {
            if (!o.find.outer || !(o.find.tail ? tail : head) || meets(kept, o)) continue;
            double more = o.find.tail ? p.start - o.start : o.end - p.end;
            if (more > 0 && more <= CUT && (best == p || o.end - o.start < best.end - best.start)) best = o;
        }
        if (best != p) ask(best);
        return best;
    }

    /** Самая короткая крайняя сцена, в которую попали все рекламные слова: реклама начинается с последней склейки перед ними. */
    private Place scene(Place p, List<Place> kept) {
        List<Place> all = new ArrayList<>();
        double most = 0;
        for (Place o : places) if (o.find.outer && o.find.tail == p.find.tail && !meets(kept, o)) {
            ask(o);
            all.add(o);
            most = Math.max(most, o.traits.get("words"));
        }
        for (Place o : all) if (o.end - o.start < p.end - p.start && o.traits.get("words") >= most * .95) p = o;
        return p;
    }

    /**
     * Край рекламы бывает неточным, и её надпись видна ещё полсекунды. Если рекламные слова соседнего места стоят только там, а по картинке
     * оно на вставку не похоже, это хвост уже найденной рекламы, а не вторая.
     */
    private boolean rest(List<Place> kept, Place p) {
        if (p.traits.shown) return false;
        for (Place k : kept) {
            if (p.start - k.end > .5 || k.start - p.end > .5) continue;
            boolean near = false, own = false;
            for (Bounds.Sample s : samples) if (s.hits && s.t > p.start && s.t < p.end) {
                if (s.t < k.end + .6 && s.t > k.start - .6) near = true;
                else own = true;
            }
            if (near && !own) return true;
        }
        return false;
    }

    private static boolean meets(List<Place> list, Place p) {
        for (Place k : list) if (k.meets(p)) return true;
        return false;
    }

    // --- Плашка поверх идущего сюжета: её находят слова ---------------------

    /** Слова на странице. Если место уже видно по монтажу, решает оно. */
    private void accept(Bounds.Sample s) {
        double t = s.t;
        // Реклама здесь уже найдена по монтажу. Край по появлению и уходу надписей бывает точнее, поэтому один раз смотрим и его.
        if (!s.hits || inside(denied, t) || inside(found, t) && told(t)) return;
        // От этих мест отказались по одному монтажу, а на странице внутри них рекламные слова.
        List<Place> shut = new ArrayList<>();
        for (Place p : places) if (shut(p) && t > p.start && t < p.end) shut.add(p);
        wake(shut);
        if (covered(t)) {
            hurry(s);
            waiting.add(s);
            return;
        }
        Bounds.Seg seg;
        try {
            seg = bounds.decide(this, samples, s);
        } catch (Bounds.Stop e) {
            waiting.add(s);
            cut = true;
            if (e.broken && ++broken > BROKEN) fail("reader");
            return;
        } finally {
            draft = null;
        }
        if (seg == Bounds.REFUSED) {
            List<Bounds.Sample> list = bounds.group(samples, s);
            // Слова оказались надписью самого ролика, запоминать нечего.
            if (list.isEmpty()) return;
            denied.add(new Bounds.Seg(list.get(0).t, list.get(list.size() - 1).t + .1, 0, false, false, "", Collections.<String>emptyList()));
        } else if (seg != null) tell(seg, true);
        else {
            // Слов пока мало. Уточняем соседние кадры раньше остальных.
            if (!seen(t + .5, .3)) queue.add(t + .5);
            if (!seen(t - .5, .3)) queue.add(t - .5);
        }
    }

    /**
     * Реклама уже найдена, но края у неё пока только по картинке, а до полной сверки ещё десяток страниц. Зритель может быть рядом,
     * поэтому сразу уточняем их коротким путём.
     */
    private void hurry(Bounds.Sample s) {
        for (Bounds.Seg f : found) if (s.t > f.start && s.t < f.end && hurried.add(s)) try {
            Bounds.Seg seg = bounds.quick(this, samples, f.start, f.end);
            if (seg != null) tell(seg, false);
            return;
        } catch (Bounds.Stop e) {
            hurried.remove(s);
            cut = true;
            if (e.broken && ++broken > BROKEN) fail("reader");
            return;
        }
    }

    /** Слова уже нашли здесь место со своими краями. */
    private boolean told(double t) {
        for (Place p : likely) if (p.find.told && !p.brief && t > p.start && t < p.end) return true;
        return false;
    }

    /**
     * Края по надписям могли определить, когда была прочитана только часть ролика, и постоянные надписи автора тогда ещё не
     * отличались от рекламных. Теперь прочитано всё, поэтому каждую найденную рекламу сверяем ещё раз. Прочитанные страницы
     * второй раз не читаются. false: проверка прервана.
     */
    private boolean again() {
        for (Bounds.Seg f : new ArrayList<>(found)) {
            Bounds.Sample seed = null;
            for (Bounds.Sample s : samples) if (s.hits && s.t > f.start && s.t < f.end && (seed == null || Math.abs(s.t - (f.start + f.end) / 2) < Math.abs(seed.t - (f.start + f.end) / 2))) seed = s;
            if (seed == null || !checked.add(seed)) continue;
            try {
                Bounds.Seg seg = bounds.decide(this, samples, seed);
                if (seg != null && seg != Bounds.REFUSED) tell(seg, true);
            } catch (Bounds.Stop e) {
                checked.remove(seed);
                if (e.broken && ++broken > BROKEN) fail("reader");
                return false;
            } finally {
                draft = null;
            }
        }
        return true;
    }

    /** Проверяет отложенные страницы: место вокруг них дочитано или решение прервали. */
    private void revisit() {
        cut = false;
        for (Bounds.Sample s : new ArrayList<>(waiting)) if (!covered(s.t) || inside(found, s.t) && !hurried.contains(s) && !told(s.t)) {
            waiting.remove(s);
            accept(s);
        }
    }

    /** Здесь уже есть подозрительное место, и оно ещё читается. */
    boolean covered(double t) {
        for (Place p : places) if (open(p) && t > p.start - .3 && t < p.end + .3) return true;
        return false;
    }

    /** Место похоже на вставку, и рядом с ним прочитано ещё не всё. */
    private boolean open(Place p) {
        return !p.read && (p.asked || p.early >= hope) && p.score >= hope - 1;
    }

    /** Место, которое нашли слова. Его края проверяем и по монтажу. last: это полное решение, после него слова здесь больше не проверяем. */
    private void tell(Bounds.Seg s, boolean last) {
        // Есть полное решение, и края по нескольким страницам здесь больше не нужны.
        if (last) for (Place p : new ArrayList<>(places)) if (p.brief && Math.min(p.end, s.end) - Math.max(p.start, s.start) >= .45 * (Math.max(p.end, s.end) - Math.min(p.start, s.start))) {
            places.remove(p);
            likely.remove(p);
        }
        double top = -99;
        for (Montage.Find f : montage(0).at(s.start, s.end)) {
            if (f.told) {
                f.sum = s.score;
                f.exact = s.exact;
                f.paused = s.paused;
            }
            int before = places.size();
            Place p = add(f);
            if (!last && places.size() > before) p.brief = f.told;
            weigh(p);
            top = Math.max(top, p.score);
        }
        // Слова могли попасть внутрь места, которое по монтажу отсеяли. Вместе со словами надежда есть и у него.
        List<Place> same = new ArrayList<>();
        for (Place p : places) if (shut(p) && Math.min(p.end, s.end) - Math.max(p.start, s.start) >= .7 * (s.end - s.start)) same.add(p);
        wake(same);
        choose();
        // Эти слова уже взвешены. Второй раз с них не начинаем.
        if (last && top < Verdict.LEAST) denied.add(s);
    }

    /** Реклама с незнакомым названием или кнопкой: слов из списков может не быть совсем. false: проверка прервана. */
    private boolean plates() {
        for (Bounds.Plate p : bounds.plates(samples, duration(), found)) {
            double middle = (p.run.get(0).t + p.run.get(p.run.size() - 1).t) / 2;
            if (inside(found, middle) || !weighed.add(Math.round(middle) + " " + new java.util.TreeSet<>(p.hits.keySet()))) continue;
            try {
                Bounds.Seg seg = bounds.decide(this, samples, p);
                if (seg != null && seg != Bounds.REFUSED) tell(seg, true);
            } catch (Bounds.Stop e) {
                weighed.clear();
                if (e.broken && ++broken > BROKEN) fail("reader");
                return false;
            } finally {
                draft = null;
            }
        }
        return true;
    }
}
