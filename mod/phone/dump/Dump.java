package app.adskip;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.WeakHashMap;

/** Только для проверочной сборки: запись просмотренного ролика в том виде, в каком его читает стенд на ПК. */
final class Dump {
    static volatile File dir;
    private static final Map<Scan, TreeMap<Double, List<Bounds.Line>>> PAGES = new WeakHashMap<>();

    static synchronized void page(Scan s, double t, List<Bounds.Line> lines) {
        PAGES.computeIfAbsent(s, k -> new TreeMap<>()).put(t, new ArrayList<>(lines));
    }

    private static void word(DataOutputStream o, String s) throws java.io.IOException {
        o.writeInt(s.length());
        o.writeChars(s);
    }

    static void save(Clip c) {
        Scan s = c.scan;
        Film f = c.film;
        if (dir == null || s == null || f == null || !s.complete()) return;
        try {
            double d = f.duration();
            // Через полсекунды везде, а возле краёв рекламы каждый кадр: на ПК поиск уточняет край теми же страницами, что телефон.
            java.util.TreeSet<Integer> marks = new java.util.TreeSet<>();
            for (double t = .5; t < d - .08; t += .5) marks.add((int) Math.floor(t * 30 + .01));
            for (Bounds.Seg g : c.segments()) for (double e : new double[]{g.start, g.end})
                for (int m = (int) ((e - 1.3) * 30); m <= (e + 1.3) * 30; m++) if (m >= 0 && m < (int) (d * 30)) marks.add(m);
            for (int m : marks) {
                for (int n = 0; ; n++) try {
                    Scan.Page q = f.read(m);
                    if (q != null) page(s, (m + .5) / 30, q.lines);
                    break;
                } catch (Bounds.Stop e) {
                    if (n == 300) throw e;
                    Thread.sleep(100);
                }
            }
            dir.mkdirs();
            int n = Math.max(1, (int) (d * 30)), high = f.at(0).length / Montage.W;
            String name = "like" + System.currentTimeMillis() / 1000 % 1000000 + "-" + Math.round(d * 100);
            File base = new File(dir, name);
            try (OutputStream o = new BufferedOutputStream(new FileOutputStream(base + ".npy"))) {
                for (int k = 0; k < n; k++) o.write(Montage.unpack(f.at(k)));
            }
            ByteBuffer times = ByteBuffer.allocate(n * 8).order(ByteOrder.LITTLE_ENDIAN);
            for (int k = 0; k < n; k++) times.putDouble(k / 30.0);
            try (OutputStream o = new FileOutputStream(base + ".t")) {
                o.write(times.array());
            }
            List<Map.Entry<Double, List<Bounds.Line>>> pages;
            synchronized (Dump.class) {
                pages = new ArrayList<>(PAGES.get(s).entrySet());
            }
            try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(base + ".case")))) {
                word(o, name);
                word(o, "mod/neo/like/" + name);
                o.writeDouble(d);
                o.writeInt(high);
                o.writeInt(n);
                o.writeInt(1);
                o.writeInt(pages.size());
                for (Map.Entry<Double, List<Bounds.Line>> p : pages) {
                    o.writeInt(p.getValue().size());
                    for (Bounds.Line l : p.getValue()) {
                        word(o, l.text);
                        o.writeFloat(l.x0);
                        o.writeFloat(l.y0);
                        o.writeFloat(l.x1);
                        o.writeFloat(l.y1);
                    }
                }
                for (int k = 0; k < n; k++) {
                    int best = 0;
                    for (int i = 1; i < pages.size(); i++) if (Math.abs(pages.get(i).getKey() - (k + .5) / 30) < Math.abs(pages.get(best).getKey() - (k + .5) / 30)) best = i;
                    o.writeInt(best);
                }
                o.writeInt(0);
                o.writeInt(0);
                o.writeInt(0);
            }
            StringBuilder v = new StringBuilder("WEBVTT\n\n");
            for (Speech.Cue q : c.speech.cues) v.append(clock(q.start)).append(" --> ").append(clock(q.end)).append('\n').append(q.text).append("\n\n");
            if (!c.speech.cues.isEmpty()) try (OutputStream o = new FileOutputStream(base + ".vtt")) {
                o.write(v.toString().getBytes("UTF-8"));
            }
            if (c.paid) new File(base + ".paid").createNewFile();
            StringBuilder r = new StringBuilder();
            for (Bounds.Seg g : c.segments()) r.append(String.format(Locale.ROOT, "%.2f-%.2f ", g.start, g.end));
            try (OutputStream o = new FileOutputStream(base + ".found")) {
                o.write(r.toString().getBytes("UTF-8"));
            }
            try (OutputStream o = new FileOutputStream(base + ".txt")) {
                o.write(Report.details(s).getBytes("UTF-8"));
            }
            Log.say("запись " + name + ": страниц " + pages.size() + ", кадров " + n);
        } catch (Bounds.Stop | InterruptedException | java.io.IOException | RuntimeException e) {
            Log.error("запись для стенда", e);
        }
    }

    private static String clock(double t) {
        return String.format(Locale.ROOT, "%02d:%06.3f", (int) (t / 60), t % 60);
    }
}
