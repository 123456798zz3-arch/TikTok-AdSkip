package app.adskip.setup;

import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/** Оглавление APK. Он может лежать внутри другого файла, поэтому у него есть своё начало. */
final class Zip {
    static final int STORED = 0;

    static final class Entry {
        final String name;
        final int flags, method, crc, attributes;
        final long packed, size, header;

        private Entry(String name, byte[] a, int p) {
            this.name = name;
            flags = u16(a, p + 8);
            method = u16(a, p + 10);
            crc = (int) u32(a, p + 16);
            packed = u32(a, p + 20);
            size = u32(a, p + 24);
            attributes = (int) u32(a, p + 38);
            header = u32(a, p + 42);
        }
    }

    final List<Entry> entries = new ArrayList<>();
    private final Map<String, Entry> names = new HashMap<>();
    private final FileChannel file;
    private final long start;

    Zip(FileChannel file, long start, long length) throws IOException {
        this.file = file;
        this.start = start;
        byte[] tail = read(Math.max(0, length - 22 - 0xffff), (int) Math.min(length, 22 + 0xffff));
        int end = tail.length - 22;
        while (end >= 0 && u32(tail, end) != 0x06054b50) end--;
        if (end < 0) throw new IOException("это не APK");
        byte[] list = read(u32(tail, end + 16), (int) u32(tail, end + 12));
        int p = 0;
        for (int left = u16(tail, end + 10); left > 0; left--) {
            if (p + 46 > list.length || u32(list, p) != 0x02014b50) throw new IOException("оглавление APK повреждено");
            int name = u16(list, p + 28);
            Entry e = new Entry(new String(list, p + 46, name, StandardCharsets.UTF_8), list, p);
            entries.add(e);
            names.put(e.name, e);
            p += 46 + name + u16(list, p + 30) + u16(list, p + 32);
        }
    }

    static int u16(byte[] a, int p) {
        return a[p] & 255 | (a[p + 1] & 255) << 8;
    }

    static long u32(byte[] a, int p) {
        return u16(a, p) | (long) u16(a, p + 2) << 16;
    }

    /** null, если такой записи нет. */
    Entry find(String name) {
        return names.get(name);
    }

    private byte[] read(long at, int n) throws IOException {
        byte[] out = new byte[n];
        read(at, out, n);
        return out;
    }

    private void read(long at, byte[] to, int n) throws IOException {
        ByteBuffer b = ByteBuffer.wrap(to, 0, n);
        for (long p = start + at; b.hasRemaining(); ) {
            int k = file.read(b, p);
            if (k < 0) throw new EOFException("APK обрывается");
            p += k;
        }
    }

    /** Где начинаются сами данные: перед ними заголовок со своей длиной имени. */
    private long data(Entry e) throws IOException {
        byte[] head = read(e.header, 30);
        if (u32(head, 0) != 0x04034b50) throw new IOException("нет данных " + e.name);
        return e.header + 30 + u16(head, 26) + u16(head, 28);
    }

    /** Переносит запись как есть, без распаковки. */
    void copy(Entry e, OutputStream out, byte[] block) throws IOException {
        long at = data(e);
        for (long left = e.packed; left > 0; ) {
            int n = (int) Math.min(left, block.length);
            read(at, block, n);
            out.write(block, 0, n);
            at += n;
            left -= n;
        }
    }

    /** Распаковывает запись целиком и сверяет контрольную сумму. */
    byte[] unpack(Entry e) throws IOException {
        byte[] out = new byte[(int) e.size];
        if (e.method == STORED) read(data(e), out, out.length);
        else {
            // Лишний нулевой байт в конце просит сама библиотека распаковки.
            byte[] packed = new byte[(int) e.packed + 1];
            read(data(e), packed, packed.length - 1);
            Inflater z = new Inflater(true);
            try {
                z.setInput(packed);
                int n = 0;
                for (int k; n < out.length && (k = z.inflate(out, n, out.length - n)) > 0; ) n += k;
                if (n < out.length) throw new IOException("не распаковалось " + e.name);
            } catch (DataFormatException x) {
                throw new IOException("не распаковалось " + e.name, x);
            } finally {
                z.end();
            }
        }
        if (crc(out) != e.crc) throw new IOException("повреждено " + e.name);
        return out;
    }

    static int crc(byte[] a) {
        CRC32 c = new CRC32();
        c.update(a, 0, a.length);
        return (int) c.getValue();
    }
}
