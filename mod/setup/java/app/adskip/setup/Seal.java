package app.adskip.setup;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.X509Certificate;
import java.util.Arrays;

/**
 * Пишет APK и подписывает его по схеме v2 (source.android.com/docs/security/features/apksigning/v2). Отпечатки считаются по ходу записи,
 * поэтому читать готовый APK второй раз не нужно.
 */
final class Seal extends OutputStream {
    /** Место под подпись. Всегда одно и то же, чтобы размер APK был известен до начала записи. */
    static final int ROOM = 8192;
    private static final int CHUNK = 1 << 20, SCHEME = 0x7109871a, PADDING = 0x42726577;

    private final OutputStream out;
    private final MessageDigest sha;
    private final byte[] chunk = new byte[CHUNK];
    private final ByteArrayOutputStream digests = new ByteArrayOutputStream();
    private int filled, chunks;
    private long written;

    Seal(OutputStream out) throws IOException {
        this.out = out;
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
    }

    long written() {
        return written;
    }

    @Override
    public void write(int b) throws IOException {
        write(new byte[] {(byte) b}, 0, 1);
    }

    @Override
    public void write(byte[] a, int from, int n) throws IOException {
        out.write(a, from, n);
        written += n;
        count(a, from, n);
    }

    private void count(byte[] a, int from, int n) {
        while (n > 0) {
            int k = Math.min(n, CHUNK - filled);
            System.arraycopy(a, from, chunk, filled, k);
            filled += k;
            from += k;
            n -= k;
            if (filled == CHUNK) close(chunk);
        }
    }

    private void close(byte[] chunk) {
        if (filled == 0) return;
        sha.update((byte) 0xa5);
        sha.update(u32(filled));
        sha.update(chunk, 0, filled);
        byte[] d = sha.digest();
        digests.write(d, 0, d.length);
        chunks++;
        filled = 0;
    }

    /**
     * Дописывает подпись, оглавление и конец. expected: каким должен выйти отпечаток всего содержимого, null: не сверять.
     * Ответ: этот отпечаток. Разделы APK считаются каждый со своего куска.
     */
    byte[] finish(byte[] list, int entries, PrivateKey key, X509Certificate card, byte[] expected) throws IOException {
        long contents = written;
        close(chunk);
        count(list, 0, list.length);
        close(chunk);
        // По правилам v2 конец APK в отпечатке такой, будто оглавление идёт сразу за содержимым.
        byte[] end = end(list.length, entries, contents);
        count(end, 0, end.length);
        close(chunk);
        sha.update((byte) 0x5a);
        sha.update(u32(chunks));
        byte[] digest = sha.digest(digests.toByteArray());
        if (expected != null && !Arrays.equals(expected, digest)) throw new IOException("собралось не то, что проверено при выпуске");
        out.write(block(digest, key, card));
        out.write(list);
        out.write(end(list.length, entries, contents + ROOM));
        return digest;
    }

    private static byte[] end(int size, int entries, long at) {
        return join(u32(0x06054b50), new byte[4], u16(entries), u16(entries), u32(size), u32((int) at), new byte[2]);
    }

    private static byte[] block(byte[] digest, PrivateKey key, X509Certificate card) throws IOException {
        try {
            boolean rsa = key.getAlgorithm().equals("RSA");
            byte[] kind = u32(rsa ? 0x0103 : 0x0201);
            byte[] data = join(sized(sized(join(kind, sized(digest)))), sized(sized(card.getEncoded())), sized());
            Signature s = Signature.getInstance(rsa ? "SHA256withRSA" : "SHA256withECDSA");
            s.initSign(key);
            s.update(data);
            byte[] signer = join(sized(data), sized(sized(join(kind, sized(s.sign())))), sized(card.getPublicKey().getEncoded()));
            byte[] pair = join(u32(SCHEME), sized(sized(signer)));
            // Размер, подпись, пустая запись до нужной длины, ещё раз размер и метка.
            int spare = ROOM - 8 - (8 + pair.length) - (8 + 4) - 8 - 16;
            if (spare < 0) throw new IOException("подпись не поместилась");
            byte[] size = u64(ROOM - 8);
            return join(size, u64(pair.length), pair, u64(4 + spare), u32(PADDING), new byte[spare], size, "APK Sig Block 42".getBytes(StandardCharsets.US_ASCII));
        } catch (GeneralSecurityException e) {
            throw new IOException("не подписалось", e);
        }
    }

    static byte[] u16(int n) {
        return new byte[] {(byte) n, (byte) (n >> 8)};
    }

    static byte[] u32(int n) {
        return new byte[] {(byte) n, (byte) (n >> 8), (byte) (n >> 16), (byte) (n >> 24)};
    }

    private static byte[] u64(int n) {
        return join(u32(n), new byte[4]);
    }

    /** Части подряд, перед ними их общая длина. */
    private static byte[] sized(byte[]... parts) {
        byte[] all = join(parts);
        return join(u32(all.length), all);
    }

    static byte[] join(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) n += p.length;
        byte[] out = new byte[n];
        n = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, n, p.length);
            n += p.length;
        }
        return out;
    }
}
