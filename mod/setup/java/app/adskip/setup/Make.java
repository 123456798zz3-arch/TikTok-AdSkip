package app.adskip.setup;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.LongConsumer;

/**
 * Собирает мод: файлы оригинала переносит как есть, изменённые получает из оригинала и разницы, наши добавляет. При выпуске то же самое
 * делает ПК, и отпечаток обязан совпасть, поэтому на телефоне получается ровно тот мод, который проверен.
 */
final class Make {
    /** Наши файлы лежат в mod.zip: разница в diff/, новое в add/. */
    static final String DIFF = "diff/", ADD = "add/";

    private final Seal out;
    private final ByteArrayOutputStream list = new ByteArrayOutputStream();
    private final byte[] block = new byte[1 << 18];
    private int entries;

    private Make(OutputStream out) throws IOException {
        this.out = new Seal(out);
    }

    /** Лишнее в оригинале: прежняя подпись, без TikTok она неверна, и библиотеки для 32-битных телефонов. */
    static boolean extra(String name) {
        return name.startsWith("lib/armeabi-v7a/") || name.equals("stamp-cert-sha256") || name.matches("META-INF/[^/]+\\.(RSA|SF|MF|EC|DSA)");
    }

    /** Код храним без сжатия, как это делает Google Play: иначе Android при установке распакует его во вторую копию. */
    static boolean code(String name) {
        return name.matches("classes\\d*\\.dex");
    }

    /** Ответ: отпечаток готового мода. progress: сколько байтов записано. */
    static byte[] run(Zip whole, Zip mod, PrivateKey key, X509Certificate card, byte[] expected, OutputStream to, LongConsumer progress) throws IOException {
        Make m = new Make(to);
        // Порядок из самого файла: чтение идёт подряд.
        List<Zip.Entry> order = new ArrayList<>(whole.entries);
        order.sort((a, b) -> Long.compare(a.header, b.header));
        for (Zip.Entry e : order) {
            if (extra(e.name)) continue;
            Zip.Entry diff = mod.find(DIFF + e.name);
            if (diff == null && !(code(e.name) && e.method != Zip.STORED)) m.copy(whole, e, e.name);
            else {
                byte[] data = whole.unpack(e);
                m.store(e, diff == null ? data : Delta.apply(data, mod.unpack(diff)));
            }
            progress.accept(m.out.written());
        }
        for (Zip.Entry e : mod.entries) if (e.name.startsWith(ADD)) {
            m.copy(mod, e, e.name.substring(ADD.length()));
            progress.accept(m.out.written());
        }
        return m.out.finish(m.list.toByteArray(), m.entries, key, card, expected);
    }

    private void copy(Zip from, Zip.Entry e, String name) throws IOException {
        head(name, e.flags, e.method, e.crc, e.packed, e.size, e.attributes);
        from.copy(e, out, block);
    }

    private void store(Zip.Entry e, byte[] data) throws IOException {
        head(e.name, e.flags, Zip.STORED, Zip.crc(data), data.length, data.length, e.attributes);
        out.write(data);
    }

    private void head(String text, int flags, int method, int crc, long packed, long size, int attributes) throws IOException {
        byte[] name = text.getBytes(StandardCharsets.UTF_8), stretch = new byte[0];
        long at = out.written();
        if (method == Zip.STORED) {
            // Несжатое Android читает прямо из APK, и начинаться оно должно с ровного адреса. Добираем до него особым полем 0xd935.
            int step = text.endsWith(".so") ? 16384 : 4, n = (int) (step - (at + 30 + name.length + 6) % step) % step;
            stretch = Seal.join(Seal.u16(0xd935), Seal.u16(2 + n), Seal.u16(step), new byte[n]);
        }
        // Общая часть обоих заголовков: версия, признаки, сжатие, время (одно на всех), контрольная сумма и размеры.
        byte[] same = Seal.join(Seal.u16(20), Seal.u16(flags & 0x800), Seal.u16(method), Seal.u16(0), Seal.u16(0x21), Seal.u32(crc), Seal.u32((int) packed), Seal.u32((int) size), Seal.u16(name.length));
        out.write(Seal.join(Seal.u32(0x04034b50), same, Seal.u16(stretch.length), name, stretch));
        byte[] line = Seal.join(Seal.u32(0x02014b50), Seal.u16(20), same, new byte[8], Seal.u32(attributes), Seal.u32((int) at), name);
        list.write(line, 0, line.length);
        entries++;
    }
}
