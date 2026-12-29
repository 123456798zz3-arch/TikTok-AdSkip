package app.adskip;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/** Поддельная сеть. Файл описывает сам себя: длина в секундах, секунда поломки, скорость декодера. */
class Load {
    static final int LIMIT = 40 << 20;
    static final byte NEVER = -1;

    static class TooBig extends IOException {}

    /** Сколько мс качается любой файл и отдельные файлы. */
    static final int TAKES = 60;
    static final Map<Clip.Source, Integer> slow = new IdentityHashMap<>();
    static volatile IOException fail;
    /** Какие файлы скачаны, по порядку. */
    static final List<String> log = Collections.synchronizedList(new ArrayList<>());
    private static final Map<Clip.Source, byte[]> files = new IdentityHashMap<>();

    /** Файл на столько секунд. breaks: где сломается декодер, или NEVER. speed: кадров за 4 мс. */
    static Clip.Source file(String name, int seconds, int breaks, int speed, int size) {
        Clip.Source s = new Clip.Source(new ArrayList<>(Collections.singletonList(name)), size);
        files.put(s, new byte[]{(byte) seconds, (byte) breaks, (byte) speed});
        return s;
    }

    static byte[] get(Clip.Source s, boolean patient, BooleanSupplier needed) throws IOException {
        try {
            for (long end = System.currentTimeMillis() + slow.getOrDefault(s, TAKES); System.currentTimeMillis() < end; ) {
                Thread.sleep(5);
                if (!needed.getAsBoolean()) return null;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (fail != null) throw fail;
        byte[] what = files.get(s), out = new byte[Math.max(16, s.size)];
        System.arraycopy(what, 0, out, 0, what.length);
        log.add(s.urls.get(0));
        return needed.getAsBoolean() ? out : null;
    }

    static String text(List<String> urls) throws IOException {
        throw new IOException("ответ 403");
    }
}
