package app.adskip;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Вид файла по его первым байтам: адресу и словам сервера верить нельзя. */
final class Kind {
    static final Kind MP4 = new Kind("mp4", "video/mp4"), JPEG = new Kind("jpg", "image/jpeg"), PNG = new Kind("png", "image/png"), WEBP = new Kind("webp", "image/webp"),
        HEIC = new Kind("heic", "image/heic"), GIF = new Kind("gif", "image/gif");
    /** Конец имени файла и его тип для галереи. */
    final String end, mime;

    private Kind(String end, String mime) {
        this.end = end;
        this.mime = mime;
    }

    boolean video() {
        return this == MP4;
    }

    static Kind of(File file) throws IOException {
        byte[] head = new byte[64];
        int n = 0;
        try (InputStream in = new FileInputStream(file)) {
            for (int k; n < head.length && (k = in.read(head, n, head.length - n)) > 0; ) n += k;
        }
        return of(new String(head, 0, n, StandardCharsets.ISO_8859_1));
    }

    /** null: галерея такое не покажет. */
    static Kind of(String head) {
        if (head.startsWith("\u00ff\u00d8\u00ff")) return JPEG;
        if (head.startsWith("\u0089PNG\r\n")) return PNG;
        if (head.startsWith("GIF8")) return GIF;
        if (head.startsWith("RIFF") && head.startsWith("WEBP", 8)) return WEBP;
        if (!head.startsWith("ftyp", 4) || head.length() < 16) return null;
        // Первым словом идёт длина этой части файла, дальше список того, чем его можно открыть.
        int size = head.charAt(2) << 8 | head.charAt(3);
        String brands = head.substring(8, Math.max(16, Math.min(head.length(), size)));
        // Картинки в своём сжатии TikTok кладёт в такой же контейнер. Кроме него их никто не откроет.
        if (brands.contains("vvi") || brands.contains("avif") || brands.contains("avis")) return null;
        return brands.startsWith("hei") || brands.startsWith("hev") || brands.startsWith("mif1") || brands.startsWith("msf1") ? HEIC : MP4;
    }
}
