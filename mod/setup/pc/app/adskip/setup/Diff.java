package app.adskip.setup;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/**
 * Разница двух файлов. Сам файл TikTok в неё не попадает, только отличия, без оригинала из неё ничего не собрать.
 * Способ bsdiff (Colin Percival): похожие куски ищутся по отсортированным хвостам старого файла, хранятся разности их байтов, почти все нулевые.
 * Обратно собирает Delta.
 */
final class Diff {
    private Diff() {}

    static byte[] make(byte[] old, byte[] now) throws IOException {
        int[] order = suffixes(old), pos = new int[1];
        ByteArrayOutputStream steps = new ByteArrayOutputStream(), diff = new ByteArrayOutputStream(now.length), extra = new ByteArrayOutputStream();
        DataOutputStream step = new DataOutputStream(steps);
        int scan = 0, len = 0, lastScan = 0, lastPos = 0, shift = 0;
        while (scan < now.length) {
            int score = 0, from = scan += len;
            for (; scan < now.length; scan++) {
                len = search(order, old, now, scan, pos);
                for (; from < scan + len; from++) if (from + shift < old.length && from + shift >= 0 && old[from + shift] == now[from]) score++;
                if (len == score && len != 0 || len > score + 8) break;
                if (scan + shift < old.length && scan + shift >= 0 && old[scan + shift] == now[scan]) score--;
            }
            if (len == score && scan != now.length) continue;
            // Прошлый кусок тянем вперёд, найденный назад, пока совпадает больше половины байтов.
            int ahead = 0, best = 0, good = 0;
            for (int i = 0; lastScan + i < scan && lastPos + i < old.length; ) {
                if (old[lastPos + i] == now[lastScan + i]) good++;
                i++;
                if (good * 2 - i > best * 2 - ahead) { best = good; ahead = i; }
            }
            int behind = 0;
            if (scan < now.length) {
                good = best = 0;
                for (int i = 1; scan >= lastScan + i && pos[0] >= i; i++) {
                    if (old[pos[0] - i] == now[scan - i]) good++;
                    if (good * 2 - i > best * 2 - behind) { best = good; behind = i; }
                }
            }
            if (lastScan + ahead > scan - behind) {
                int over = lastScan + ahead - (scan - behind), cut = 0;
                good = best = 0;
                for (int i = 0; i < over; i++) {
                    if (now[lastScan + ahead - over + i] == old[lastPos + ahead - over + i]) good++;
                    if (now[scan - behind + i] == old[pos[0] - behind + i]) good--;
                    if (good > best) { best = good; cut = i + 1; }
                }
                ahead += cut - over;
                behind -= cut;
            }
            for (int i = 0; i < ahead; i++) diff.write(now[lastScan + i] - old[lastPos + i]);
            int fresh = scan - behind - (lastScan + ahead);
            extra.write(now, lastScan + ahead, fresh);
            step.writeInt(ahead);
            step.writeInt(fresh);
            step.writeInt(pos[0] - behind - (lastPos + ahead));
            lastScan = scan - behind;
            lastPos = pos[0] - behind;
            shift = pos[0] - scan;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(out);
        d.writeInt(now.length);
        for (ByteArrayOutputStream s : List.of(steps, diff, extra)) {
            byte[] packed = pack(s.toByteArray());
            d.writeInt(packed.length);
            d.write(packed);
        }
        return out.toByteArray();
    }

    private static byte[] pack(byte[] a) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        Deflater best = new Deflater(9, true);
        try (DeflaterOutputStream z = new DeflaterOutputStream(out, best)) { z.write(a); }
        best.end();
        return out.toByteArray();
    }

    /** Самое длинное совпадение now[at…] с любым местом old. */
    private static int search(int[] order, byte[] old, byte[] now, int at, int[] pos) {
        int lo = 0, hi = old.length;
        while (hi - lo >= 2) {
            int mid = lo + hi >>> 1, i = order[mid], n = Math.min(old.length - i, now.length - at), m = Arrays.mismatch(old, i, i + n, now, at, at + n);
            if (m >= 0 && (old[i + m] & 255) < (now[at + m] & 255) || m < 0 && old.length - i < now.length - at) lo = mid;
            else hi = mid;
        }
        int x = common(old, order[lo], now, at), y = common(old, order[hi], now, at);
        pos[0] = order[x > y ? lo : hi];
        return Math.max(x, y);
    }

    private static int common(byte[] old, int i, byte[] now, int at) {
        int n = Math.min(old.length - i, now.length - at), m = Arrays.mismatch(old, i, i + n, now, at, at + n);
        return m < 0 ? n : m;
    }

    /** Начала всех хвостов файла по порядку, пустой хвост первым. Каждый проход удваивает длину, по которой они уже отсортированы. */
    static int[] suffixes(byte[] a) {
        int n = a.length, groups = 256;
        int[] order = new int[n + 1], rank = new int[n + 1], next = new int[n + 1], count = new int[Math.max(n + 2, 258)];
        for (byte b : a) count[(b & 255) + 1]++;
        rank[n] = 0;
        for (int i = 0; i < n; i++) rank[i] = (a[i] & 255) + 1;
        sort(rank, null, order, count, n + 1, 257);
        groups = regroup(order, rank, next, 0, n);
        int[] t = rank; rank = next; next = t;
        for (int step = 1; groups <= n; step *= 2) {
            // Второй ключ: ранг хвоста, который начинается на step дальше. Порядок по нему уже известен из order.
            int p = 0;
            for (int i = n - step + 1; i <= n; i++) if (i >= 0) next[p++] = i;
            for (int i = 0; i <= n; i++) if (order[i] >= step) next[p++] = order[i] - step;
            sort(rank, next, order, count, n + 1, groups);
            groups = regroup(order, rank, next, step, n);
            t = rank; rank = next; next = t;
        }
        return order;
    }

    /** Раскладка подсчётом по рангу. from: в каком порядке брать хвосты, null: подряд. */
    private static void sort(int[] rank, int[] from, int[] order, int[] count, int n, int groups) {
        Arrays.fill(count, 0, groups + 1, 0);
        for (int i = 0; i < n; i++) count[rank[i] + 1]++;
        for (int i = 1; i <= groups; i++) count[i] += count[i - 1];
        for (int i = 0; i < n; i++) { int s = from == null ? i : from[i]; order[count[rank[s]]++] = s; }
    }

    /** Новые ранги в next, ответ: сколько их разных. */
    private static int regroup(int[] order, int[] rank, int[] next, int step, int n) {
        int g = 0;
        next[order[0]] = 0;
        for (int i = 1; i <= n; i++) {
            int x = order[i - 1], y = order[i];
            if (rank[x] != rank[y] || step > 0 && (x + step > n ? -1 : rank[x + step]) != (y + step > n ? -1 : rank[y + step])) g++;
            next[y] = g;
        }
        return g + 1;
    }
}
