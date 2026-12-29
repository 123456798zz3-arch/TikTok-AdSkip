package app.adskip;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.InflaterInputStream;

/**
 * Чтение записей роликов: файл .case с надписями, рядом уменьшенные кадры с их временем. Записи из жалоб делает case.py, у них
 * кадры в .npy, а время в .t. Записи ленты сделал телефон, у них всё в одном сжатом файле .th.
 */
public class Off {
    static String str(DataInputStream in) throws IOException {
        char[] c = new char[in.readInt()];
        for (int i = 0; i < c.length; i++) c[i] = in.readChar();
        return new String(c);
    }

    static DataInputStream open(Path p) throws IOException {
        return new DataInputStream(new BufferedInputStream(Files.newInputStream(p), 1 << 20));
    }

    static final class Case {
        String key, base;
        double d;
        double[] t;
        int h;
        byte[] pixels;
        List<List<Bounds.Line>> lists = new ArrayList<>();
        int[] ids;

        Case(DataInputStream in) throws IOException {
            key = str(in);
            base = str(in);
            d = in.readDouble();
            h = in.readInt();
            int n = in.readInt();
            in.readInt();
            for (int i = in.readInt(); i > 0; i--) {
                List<Bounds.Line> list = new ArrayList<>();
                for (int k = in.readInt(); k > 0; k--)
                    list.add(new Bounds.Line(str(in), in.readFloat(), in.readFloat(), in.readFloat(), in.readFloat()));
                lists.add(list);
            }
            ids = new int[n];
            for (int i = 0; i < n; i++) ids[i] = in.readInt();
            // Дальше в файле идут три списка из старой проверки, поиску они не нужны.
            for (int i = in.readInt(); i > 0; i--) in.readDouble();
            for (int i = in.readInt(); i > 0; i--) in.readInt();
            for (int i = in.readInt(); i > 0; i--) in.readLong();
        }

        void load() throws IOException {
            Path packed = Paths.get(base + ".th");
            if (Files.exists(packed)) {
                unpack(packed);
                return;
            }
            t = new double[ids.length];
            ByteBuffer.wrap(Files.readAllBytes(Paths.get(base + ".t"))).order(ByteOrder.LITTLE_ENDIAN).asDoubleBuffer().get(t);
            pixels = Files.readAllBytes(Paths.get(base + ".npy"));
        }

        /** Для каждого кадра время и разница с прошлым кадром. */
        private void unpack(Path file) throws IOException {
            byte[] all;
            try (InputStream in = new InflaterInputStream(Files.newInputStream(file))) {
                all = in.readAllBytes();
            }
            int size = 40 * h * 3, n = all.length / (8 + size);
            ByteBuffer from = ByteBuffer.wrap(all);
            t = new double[n];
            pixels = new byte[n * size];
            for (int i = 0; i < n; i++) {
                int at = i * (8 + size);
                t[i] = from.getDouble(at);
                for (int k = 0; k < size; k++) pixels[i * size + k] = (byte) (all[at + 8 + k] + (i == 0 ? 0 : pixels[(i - 1) * size + k]));
            }
        }

        int index(double at) {
            int a = 0, b = t.length - 1;
            while (a < b) {
                int m = (a + b + 1) >> 1;
                if (t[m] <= at + 1e-4) a = m; else b = m - 1;
            }
            return a;
        }

        byte[] picture(int i) {
            int size = 40 * h * 3;
            return Arrays.copyOfRange(pixels, i * size, (i + 1) * size);
        }
    }
}
