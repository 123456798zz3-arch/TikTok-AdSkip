package app.adskip;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.LongBuffer;
import java.util.Arrays;

/**
 * Уменьшенная картинка прямо из памяти декодера, без копии всего кадра. Складывает по восемь точек сразу: байты числа long
 * расходятся по четырём полям в 16 бит. Участвуют все точки, поэтому картинка та же, что давала прежняя копия.
 */
final class Tiny {
    static final int WIDE = 40;
    private static final long EACH = 0x00ff00ff00ff00ffL;
    private long[] line = new long[0], even = new long[0], odd = new long[0];
    private int[] luma = new int[0], blue = new int[0], red = new int[0];

    /** Средние по клеткам одной плоскости, умноженные на 256. */
    private void cells(ByteBuffer plane, int stride, int step, int left, int top, int w, int h, int high, int[] out) {
        int bytes = (w - 1) * step + 1, n = (bytes + 7) / 8;
        if (line.length < n) {
            line = new long[n];
            even = new long[n];
            odd = new long[n];
        }
        ByteBuffer from = plane.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        from.clear();
        // Строки, чьё начало не кратно восьми, и самый конец памяти читаем побайтно.
        LongBuffer quick = stride % 8 == 0 && left * step % 8 == 0 ? from.asLongBuffer() : null;
        for (int j = 0, o = 0; j < high; j++) {
            int y0 = j * h / high, y1 = Math.max(y0 + 1, (j + 1) * h / high);
            Arrays.fill(even, 0, n, 0);
            Arrays.fill(odd, 0, n, 0);
            for (int y = y0; y < y1; y++) {
                int at = (top + y) * stride + left * step;
                if (quick != null && at / 8 + n <= quick.capacity()) {
                    quick.position(at / 8);
                    quick.get(line, 0, n);
                } else {
                    Arrays.fill(line, 0, n, 0);
                    for (int i = 0; i < bytes; i++) line[i >> 3] |= (from.get(at + i) & 255L) << (i & 7) * 8;
                }
                for (int i = 0; i < n; i++) even[i] += line[i] & EACH;
                if (step == 1) for (int i = 0; i < n; i++) odd[i] += line[i] >>> 8 & EACH;
            }
            for (int i = 0; i < WIDE; i++, o++) {
                int x0 = i * w / WIDE, x1 = Math.max(x0 + 1, (i + 1) * w / WIDE), sum = 0;
                for (int k = x0 * step, end = x1 * step; k < end; k += step) sum += (int) ((k & 1) == 0 ? even[k >> 3] >>> (k & 6) * 8 : odd[k >> 3] >>> (k & 6) * 8) & 0xffff;
                int all = (y1 - y0) * (x1 - x0);
                out[o] = (int) ((sum * 256L + all / 2) / all);
            }
        }
    }

    private static int clip(int v) {
        return v < 0 ? 0 : v > 255 ? 255 : v;
    }

    static int high(int width, int height) {
        return Math.max(12, Math.min(90, Math.round((float) WIDE * height / width)));
    }

    /** Точка лежит в одном числе: красный, зелёный и синий по десять бит. Буферы и шаги берутся из Image.Plane, left и top из getCropRect. */
    int[] make(ByteBuffer y, int yStride, int yStep, ByteBuffer u, ByteBuffer v, int uvStride, int uvStep, int left, int top, int width, int height) {
        int high = high(width, height), n = WIDE * high, cw = (width + 1) / 2, ch = (height + 1) / 2;
        if (luma.length != n) {
            luma = new int[n];
            blue = new int[n];
            red = new int[n];
        }
        cells(y, yStride, yStep, left, top, width, height, high, luma);
        cells(u, uvStride, uvStep, left / 2, top / 2, cw, ch, high, blue);
        cells(v, uvStride, uvStep, left / 2, top / 2, cw, ch, high, red);
        int[] out = new int[n];
        for (int i = 0; i < n; i++) {
            float c = 1.164f * (luma[i] / 256f - 16), b = blue[i] / 256f - 128, r = red[i] / 256f - 128;
            out[i] = clip(Math.round(c + 1.793f * r)) << 20 | clip(Math.round(c - .213f * b - .533f * r)) << 10 | clip(Math.round(c + 2.112f * b));
        }
        return out;
    }
}
