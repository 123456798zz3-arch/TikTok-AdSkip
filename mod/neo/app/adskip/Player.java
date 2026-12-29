package app.adskip;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Когда перематывать один ролик. Знает только время и найденные вставки, поэтому проверяется без телефона.
 * Плеер зовёт tick несколько раз в секунду из своего потока. Время в миллисекундах.
 */
final class Player {
    /** Ничего не делать. */
    static final long STAY = -1;
    static final int PLAYING = 3;
    private static final long NEAR = 350, LANDING = 1500;
    /**
     * На время перемотки картинка замирает, и пусть это будет последний кадр сюжета, а не первый рекламный. Команда доходит до
     * экрана не сразу: на Samsung A17 плеер выпускает готовые кадры ещё 50–80 мс. Остальное запас на плашку, которая вырастает
     * из точки: первые её кадры на уменьшенной картинке не видны.
     */
    private static final long EARLY = 120;

    /** Что сделано за этот вызов, для уведомления и журнала. */
    Bounds.Seg skipped;
    /** Вставка начнётся раньше следующего вызова: через wait мс надо позвать due. */
    Bounds.Seg soon;
    long wait;

    private long last = -1, when, period = 100;
    private double speed = 1;
    private long target = -1, since;
    private Bounds.Seg back;
    /**
     * kept: возвращено человеком, не трогаем совсем. watched: человек сам перемотал внутрь, не трогаем до следующей перемотки.
     * Оба сравниваются по времени, потому что повторный просмотр создаёт новые объекты.
     * seen: уже перематывали в этот показ. Здесь важен сам объект: точный ответ должен домотать хвост после черновика.
     */
    private final Set<Bounds.Seg> kept = new HashSet<>(), seen = new HashSet<>(), watched = new HashSet<>();

    synchronized double position() {
        return Math.max(0, last) / 1000.0;
    }

    synchronized long period() {
        return period;
    }

    /** Ролик взяли заново: что человек вернул, остаётся на месте. */
    void keep(Player old) {
        Set<Bounds.Seg> more = old.kept();
        synchronized (this) {
            kept.addAll(more);
        }
    }

    private synchronized Set<Bounds.Seg> kept() {
        return new HashSet<>(kept);
    }

    /** Человек нажал «Вернуть». */
    synchronized void giveBack(Bounds.Seg s) {
        back = s;
    }

    /** Куда перемотать или STAY. */
    synchronized long tick(long now, int state, long pos, long length, List<Bounds.Seg> found, Bounds.Seg draft) {
        skipped = soon = null;
        if (pos < 0 || length < 2000) return STAY;
        if (back != null) {
            long to = Math.max(0, Math.round(back.start * 1000));
            kept.add(back);
            back = null;
            return go(now, to);
        }
        long before = last, passed = now - when;
        last = pos;
        when = now;
        if (target >= length - 300 && pos < 1500) {
            // Перемотали в самый конец, и ролик уже начался заново.
            target = -1;
            seen.clear();
            watched.clear();
            before = pos;
        } else if (target >= 0) {
            boolean there = Math.abs(pos - target) < NEAR || pos > target && pos - target < passed * 3 + LANDING;
            if (!there && now - since < LANDING) return STAY;
            target = -1;
            before = pos;
        }
        if (before >= 0) {
            // TikTok может спрашивать и раз в несколько секунд. Если ролик прошёл ровно столько, сколько прошло времени, это не перемотка.
            boolean smooth = state == PLAYING && passed < 10_000 && Math.abs(pos - before - passed * speed) < passed * .35 + 300;
            boolean rewound = pos < before - 400, ahead = !smooth && pos > before + Math.min(passed, 1000) * 3 + LANDING;
            if (rewound && pos < 1500) {
                seen.clear();
                watched.clear();
            } else if (rewound || ahead) {
                watched.clear();
                for (Bounds.Seg s : found) if (inside(s, pos)) watched.add(s);
                if (draft != null && inside(draft, pos)) watched.add(draft);
                // Сразу после нашей перемотки такой скачок может быть её же отголоском.
                if (now - since > LANDING * 2) seen.removeIf(s -> !inside(s, pos));
            } else if (state == PLAYING && passed > 0 && (smooth || passed < 1000)) {
                period = passed > period * 2 ? passed : (period * 7 + passed) / 8;
                // Человек мог включить ускорение.
                speed = speed * .5 + Math.max(.5, Math.min(3, (double) (pos - before) / passed)) * .5;
            }
        }
        if (state != PLAYING || tooMuch(found, draft, length)) return STAY;
        for (Bounds.Seg s : found) if (near(s, pos)) return skip(now, s, length);
        return draft != null && near(draft, pos) ? skip(now, draft, length) : STAY;
    }

    /** true: пора перематывать. Если вставка вот-вот начнётся, запоминает её в soon. */
    private boolean near(Bounds.Seg s, long pos) {
        if (seen.contains(s) || meets(kept, s) || meets(watched, s)) return false;
        double left = s.start * 1000 - EARLY - pos;
        if (left <= 0) return pos < s.end * 1000 - NEAR;
        if (left < period * speed * 1.5) {
            soon = s;
            wait = Math.round(left / speed);
        }
        return false;
    }

    /** Назначенный миг настал. Ответ как у tick. */
    synchronized long due(long now, long pos, long length, Bounds.Seg s) {
        skipped = null;
        if (pos < s.start * 1000 - 200 || pos >= s.end * 1000 - NEAR || length < 2000 || target >= 0) return STAY;
        if (back != null || seen.contains(s) || meets(kept, s) || meets(watched, s)) return STAY;
        last = pos;
        when = now;
        return skip(now, s, length);
    }

    private long skip(long now, Bounds.Seg s, long length) {
        skipped = s;
        // Одна попытка за показ: если плеер не послушался, второй раз не дёргаем.
        seen.add(s);
        long to = Math.round(s.end * 1000) + 15;
        // Реклама закрывает ролик. Мотаем ровно в конец: он доигран и начинается заново, а последние кадры рекламы не мелькают.
        return go(now, to > length - 200 ? length : to);
    }

    private long go(long now, long to) {
        target = to;
        since = now;
        return to;
    }

    private static boolean inside(Bounds.Seg s, long pos) {
        return pos >= s.start * 1000 - 60 && pos < s.end * 1000;
    }

    /** Реклама почти весь ролик: после вырезания смотреть нечего, а перемотка шла бы по кругу. Сюжета нужна хотя бы секунда. */
    private static boolean tooMuch(List<Bounds.Seg> found, Bounds.Seg draft, long length) {
        double sum = draft == null || meets(new HashSet<>(found), draft) ? 0 : draft.end - draft.start;
        for (Bounds.Seg s : found) sum += s.end - s.start;
        double all = length / 1000.0;
        return all - sum < Math.max(1, all / 10);
    }

    private static boolean meets(Set<Bounds.Seg> list, Bounds.Seg b) {
        for (Bounds.Seg a : list) if (meets(a, b)) return true;
        return false;
    }

    private static boolean meets(Bounds.Seg a, Bounds.Seg b) {
        return a.start < b.end && b.start < a.end;
    }
}
