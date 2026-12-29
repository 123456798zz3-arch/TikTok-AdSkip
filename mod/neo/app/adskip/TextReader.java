package app.adskip;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Чтение текста на кадре: одна сеть находит строки, вторая читает каждую.
 * Повторяет reader.js из расширения для Chrome. От Android не зависит,
 * поэтому проверяется и на компьютере. Один экземпляр работает в одном потоке.
 */
final class TextReader {
    static final class Line {
        final String text;
        final float sure, x0, y0, x1, y1;

        Line(String text, float sure, Box box) {
            this.text = text;
            this.sure = sure;
            x0 = box.x0;
            y0 = box.y0;
            x1 = box.x1;
            y1 = box.y1;
        }
    }

    private static final class Box {
        float x0, y0, x1, y1;
        /** Перепады яркости внутри строки, 64 на 16. Буквы видны и на движущемся фоне. */
        byte[] mark;
        double size;
        String text;
        float sure;
    }

    /** Надписи, которые в этом ролике уже прочитаны. Общие для всех потоков чтения. */
    static final class Known {
        private static final int CLIPS = 3, LINES = 1500;
        private final LinkedHashMap<Integer, ArrayDeque<Box>> clips = new LinkedHashMap<Integer, ArrayDeque<Box>>(8, .75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Integer, ArrayDeque<Box>> old) {
                return size() > CLIPS;
            }
        };

        synchronized Box find(int clip, Box box) {
            ArrayDeque<Box> list = clips.get(clip);
            if (list != null) for (Box old : list) if (same(old, box)) return old;
            return null;
        }

        synchronized void add(int clip, Box box) {
            ArrayDeque<Box> list = clips.get(clip);
            if (list == null) clips.put(clip, list = new ArrayDeque<>());
            // Свежее впереди: соседние кадры похожи больше всего.
            list.addFirst(box);
            if (list.size() > LINES) list.removeLast();
        }
    }

    /** Доли соседних точек при уменьшении кадра. */
    private static final class Axis {
        final int[] from, count;
        final float[][] weight;

        Axis(double start, double size, int out, int max) {
            double step = size / out;
            from = new int[out];
            count = new int[out];
            weight = new float[out][];
            for (int i = 0; i < out; i++) {
                double a = start + i * step, b = Math.max(a + 1, a + step);
                int first = (int) Math.floor(a), n = (int) Math.ceil(b) - first;
                float[] w = new float[n];
                int used = 0;
                for (int k = 0; k < n; k++) {
                    double part = Math.min(first + k + 1, b) - Math.max(first + k, a);
                    if (part > 1e-6) {
                        w[k] = (float) (part / (b - a));
                        used = k + 1;
                    }
                }
                from[i] = first;
                count[i] = used;
                weight[i] = w;
            }
        }
    }

    private static final int WIDE = 64, HIGH = 16, PARTS = 8, FIND_WIDTH = 320, READ_HEIGHT = 48, READ_MAX = 720;
    private static final float[] MEAN = {.406f, .456f, .485f}, STD = {.225f, .224f, .229f};
    private final OrtEnvironment env;
    private final OrtSession find, read;
    private final String[] chars;
    private FloatBuffer direct;
    /** Рабочие массивы одни на все кадры. Новые на каждый кадр загружали бы уборку памяти всего TikTok. */
    private float[] colors = new float[0], input = new float[0];
    private boolean[] seen = new boolean[0];
    private int[] stack = new int[0];
    private final Known known;

    TextReader(OrtEnvironment env, OrtSession find, OrtSession read, String[] chars, Known known) {
        this.known = known;
        this.env = env;
        this.find = find;
        this.read = read;
        this.chars = chars;
    }

    /** Уменьшает часть кадра усреднением по площади. Результат: красный, зелёный, синий по порядку. */
    private float[] resample(byte[] data, int offset, int w, int h, double x, double y, double cw, double ch,
                                    int outW, int outH) {
        Axis xs = new Axis(x, cw, outW, w), ys = new Axis(y, ch, outH, h);
        if (colors.length < outW * outH * 3) colors = new float[outW * outH * 3];
        float[] out = colors;
        for (int j = 0, p = 0; j < outH; j++) {
            for (int i = 0; i < outW; i++, p += 3) {
                float r = 0, g = 0, b = 0;
                for (int q = 0; q < ys.count[j]; q++) {
                    int row = Math.min(h - 1, Math.max(0, ys.from[j] + q)) * w;
                    float fy = ys.weight[j][q];
                    for (int c = 0; c < xs.count[i]; c++) {
                        int k = offset + (row + Math.min(w - 1, Math.max(0, xs.from[i] + c))) * 4;
                        float f = fy * xs.weight[i][c];
                        r += (data[k] & 255) * f;
                        g += (data[k + 1] & 255) * f;
                        b += (data[k + 2] & 255) * f;
                    }
                }
                out[p] = r;
                out[p + 1] = g;
                out[p + 2] = b;
            }
        }
        return out;
    }

    /** Память вне кучи Java. Иначе библиотека сама заводит новую на каждый вызов. */
    private FloatBuffer hand(int size) {
        if (direct == null || direct.capacity() < size)
            direct = ByteBuffer.allocateDirect(size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        direct.clear();
        direct.put(input, 0, size).flip();
        return direct;
    }

    private void room(int size) {
        if (input.length < size) input = new float[size];
    }

    private static float[] flat(OnnxTensor tensor) {
        FloatBuffer buffer = tensor.getFloatBuffer();
        if (buffer.hasArray() && buffer.arrayOffset() == 0 && buffer.array().length == buffer.remaining()) return buffer.array();
        float[] data = new float[buffer.remaining()];
        buffer.get(data);
        return data;
    }

    private List<Box> lines(byte[] data, int offset, int fw, int fh) throws OrtException {
        // Горизонтальный кадр при той же ширине потерял бы мелкие буквы.
        int w = fw > fh ? 544 : FIND_WIDTH;
        int h = (int) Math.max(32, Math.floor((double) fh * w / fw / 32 + .5) * 32), n = w * h;
        float[] rgb = resample(data, offset, fw, fh, 0, 0, fw, fh, w, h);
        room(3 * n);
        for (int i = 0, p = 0; i < n; i++, p += 3) {
            input[i] = (rgb[p + 2] / 255 - MEAN[0]) / STD[0];
            input[n + i] = (rgb[p + 1] / 255 - MEAN[1]) / STD[1];
            input[2 * n + i] = (rgb[p] / 255 - MEAN[2]) / STD[2];
        }
        float[] p;
        try (OnnxTensor tensor = OnnxTensor.createTensor(env, hand(3 * n), new long[]{1, 3, h, w});
             OrtSession.Result result = find.run(Collections.singletonMap(find.getInputNames().iterator().next(), tensor))) {
            p = flat((OnnxTensor) result.get(0));
        }
        if (seen.length < n) {
            seen = new boolean[n];
            stack = new int[n];
        } else Arrays.fill(seen, false);
        List<Box> out = new ArrayList<>();
        for (int s = 0; s < n; s++) {
            if (seen[s] || p[s] <= .3f) continue;
            int top = 0, count = 0, x0 = w, x1 = 0, y0 = h, y1 = 0;
            double sum = 0;
            stack[top++] = s;
            seen[s] = true;
            while (top > 0) {
                int i = stack[--top], x = i % w, y = i / w;
                sum += p[i];
                count++;
                x0 = Math.min(x0, x);
                x1 = Math.max(x1, x);
                y0 = Math.min(y0, y);
                y1 = Math.max(y1, y);
                if (x > 0 && !seen[i - 1] && p[i - 1] > .3f) { seen[i - 1] = true; stack[top++] = i - 1; }
                if (x < w - 1 && !seen[i + 1] && p[i + 1] > .3f) { seen[i + 1] = true; stack[top++] = i + 1; }
                if (y > 0 && !seen[i - w] && p[i - w] > .3f) { seen[i - w] = true; stack[top++] = i - w; }
                if (y < h - 1 && !seen[i + w] && p[i + w] > .3f) { seen[i + w] = true; stack[top++] = i + w; }
            }
            int bw = x1 - x0 + 1, bh = y1 - y0 + 1;
            if (bw < 6 || bh < 3 || sum / count < .55) continue;
            double d = bw * bh * .8 / (bw + bh);
            Box box = new Box();
            box.x0 = (float) Math.max(0, (x0 - d) / w);
            box.y0 = (float) Math.max(0, (y0 - d) / h);
            box.x1 = (float) Math.min(1, (x1 + 1 + d) / w);
            box.y1 = (float) Math.min(1, (y1 + 1 + d) / h);
            out.add(box);
        }
        return out;
    }

    private void text(byte[] data, int offset, int fw, int fh, Box box) throws OrtException {
        int x = (int) Math.floor(box.x0 * fw), y = (int) Math.floor(box.y0 * fh);
        int w = Math.max(2, (int) Math.ceil(box.x1 * fw) - x), h = Math.max(2, (int) Math.ceil(box.y1 * fh) - y);
        int width = (int) Math.max(16, Math.min(READ_MAX, Math.floor((double) READ_HEIGHT * w / h + .5))), n = width * READ_HEIGHT;
        float[] rgb = resample(data, offset, fw, fh, x, y, w, h, width, READ_HEIGHT);
        room(3 * n);
        for (int i = 0, p = 0; i < n; i++, p += 3) {
            input[i] = rgb[p + 2] / 127.5f - 1;
            input[n + i] = rgb[p + 1] / 127.5f - 1;
            input[2 * n + i] = rgb[p] / 127.5f - 1;
        }
        try (OnnxTensor tensor = OnnxTensor.createTensor(env, hand(3 * n), new long[]{1, 3, READ_HEIGHT, width});
             OrtSession.Result result = read.run(Collections.singletonMap(read.getInputNames().iterator().next(), tensor))) {
            OnnxTensor answer = (OnnxTensor) result.get(0);
            long[] shape = answer.getInfo().getShape();
            int size = (int) shape[shape.length - 1], previous = 0, count = 0;
            float[] q = flat(answer);
            StringBuilder s = new StringBuilder();
            double sum = 0;
            for (int i = 0; i + size <= q.length; i += size) {
                int best = 0;
                for (int k = 1; k < size; k++) if (q[i + k] > q[i + best]) best = k;
                if (best != 0 && best != previous) {
                    s.append(chars[best]);
                    sum += q[i + best];
                    count++;
                }
                previous = best;
            }
            box.text = s.toString().trim();
            box.sure = count > 0 ? (float) (sum / count) : 0;
        }
    }

    /** Подпись строки. Ту же надпись на том же месте второй раз не читаем, даже если фон под ней другой. */
    private void print(byte[] data, int offset, int fw, int fh, Box box) {
        float[] rgb = resample(data, offset, fw, fh, box.x0 * fw, box.y0 * fh,
            Math.max(1, (box.x1 - box.x0) * fw), Math.max(1, (box.y1 - box.y0) * fh), WIDE, HIGH);
        float[] step = new float[WIDE * HIGH];
        double sum = 0, square = 0;
        for (int i = 0; i < step.length; i++) {
            if (i % WIDE == 0) continue;
            float d = .299f * (rgb[i * 3] - rgb[i * 3 - 3]) + .587f * (rgb[i * 3 + 1] - rgb[i * 3 - 2]) + .114f * (rgb[i * 3 + 2] - rgb[i * 3 - 1]);
            sum += step[i] = Math.max(-60, Math.min(60, d));
        }
        float mean = (float) (sum / step.length);
        for (int i = 0; i < step.length; i++) square += (step[i] -= mean) * step[i];
        double scale = 400 / (Math.sqrt(square) + 1e-3);
        long size = 0;
        box.mark = new byte[step.length];
        for (int i = 0; i < step.length; i++) {
            int v = Math.round((float) Math.max(-127, Math.min(127, step[i] * scale)));
            box.mark[i] = (byte) v;
            size += v * v;
        }
        box.size = Math.sqrt(size);
    }

    private static boolean same(Box a, Box b) {
        if (Math.abs(a.x0 - b.x0) >= .008 || Math.abs(a.x1 - b.x1) >= .008 ||
            Math.abs(a.y0 - b.y0) >= .006 || Math.abs(a.y1 - b.y1) >= .006) return false;
        long all = 0, top = 0;
        long[] both = new long[PARTS], one = new long[PARTS], two = new long[PARTS];
        for (int i = 0; i < a.mark.length; i++) {
            int k = i % WIDE * PARTS / WIDE, x = a.mark[i], y = b.mark[i];
            both[k] += x * y;
            one[k] += x * x;
            two[k] += y * y;
        }
        for (int k = 0; k < PARTS; k++) {
            all += both[k];
            top = Math.max(top, Math.max(one[k], two[k]));
        }
        if (all <= .6 * a.size * b.size) return false;
        // Вся строка похожа, а кусок другой: сменились цифры или одно слово. Почти пустые куски не в счёт.
        for (int k = 0; k < PARTS; k++)
            if (Math.max(one[k], two[k]) > .0625 * top && both[k] <= .35 * Math.sqrt((double) one[k] * two[k])) return false;
        return true;
    }

    /** Кадр в RGBA, начиная с offset. Номер ролика нужен, чтобы не путать надписи разных роликов. */
    List<Line> scan(byte[] data, int offset, int width, int height, int clip) throws OrtException {
        if (width < 1 || height < 1 || width > 1280 || height > 2048 || data.length - offset != width * height * 4)
            throw new IllegalArgumentException("Неверный размер кадра");
        List<Line> out = new ArrayList<>();
        for (Box box : lines(data, offset, width, height)) {
            print(data, offset, width, height, box);
            Box old = known.find(clip, box);
            if (old != null) {
                box.text = old.text;
                box.sure = old.sure;
            } else text(data, offset, width, height, box);
            known.add(clip, box);
            if (!box.text.isEmpty() && box.sure > .5f) out.add(new Line(box.text, box.sure, box));
        }
        return out;
    }
}
