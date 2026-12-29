package app.adskip;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Загрузка лёгкой версии ролика и его субтитров с тех же серверов, откуда их берёт плеер. */
final class Load {
    static final int LIMIT = 40 << 20;
    private static final int TEXT = 256 << 10;

    /** Файл больше, чем можно держать в памяти. Другие адреса пробовать незачем. */
    static final class TooBig extends IOException {
        TooBig() {
            super("файл велик");
        }
    }

    private Load() {}

    /** Пробует адреса по очереди. patient: сеть уже подводила, ждём ответа дольше. null: просьба отменена. */
    static byte[] get(Clip.Source source, boolean patient, BooleanSupplier needed) throws IOException {
        IOException last = null;
        for (String url : source.urls) {
            try {
                return get(url, source.size, patient, needed);
            } catch (TooBig e) {
                throw e;
            } catch (IOException e) {
                last = e;
            }
            if (!needed.getAsBoolean()) return null;
        }
        throw last == null ? new IOException("нет адреса") : last;
    }

    static HttpURLConnection open(String address, int wait, int silence) throws IOException {
        URL url = new URL(address.startsWith("http://") ? "https" + address.substring(4) : address);
        if (!url.getProtocol().equals("https")) throw new IOException("адрес не https");
        HttpURLConnection link = (HttpURLConnection) url.openConnection();
        link.setConnectTimeout(wait);
        link.setReadTimeout(silence);
        link.setUseCaches(false);
        return link;
    }

    private static byte[] get(String address, int size, boolean patient, BooleanSupplier needed) throws IOException {
        // Один молчащий сервер не должен держать очередь: адресов несколько.
        HttpURLConnection link = open(address, patient ? 8000 : 3000, patient ? 10_000 : 4000);
        try {
            int code = link.getResponseCode();
            if (code != 200) throw new IOException("ответ " + code);
            int length = link.getContentLength();
            if (length > LIMIT) throw new TooBig();
            byte[] data = new byte[length > 0 ? length : Math.min(LIMIT, Math.max(1 << 16, size))];
            int n = 0;
            try (InputStream in = link.getInputStream()) {
                while (true) {
                    if (n == data.length) {
                        if (length > 0) break;
                        if (n == LIMIT) throw new TooBig();
                        data = Arrays.copyOf(data, Math.min(LIMIT, n * 2));
                    }
                    int k = in.read(data, n, data.length - n);
                    if (k < 0) break;
                    n += k;
                    if (!needed.getAsBoolean()) return null;
                }
            }
            if (length > 0 && n < length) throw new IOException("файл оборвался");
            if (n < 12 || data[4] != 'f' || data[5] != 't' || data[6] != 'y' || data[7] != 'p') throw new IOException("это не mp4");
            return n == data.length ? data : Arrays.copyOf(data, n);
        } finally {
            link.disconnect();
        }
    }

    /** Файл субтитров. */
    static String text(List<String> urls) throws IOException {
        IOException last = null;
        for (String url : urls) {
            HttpURLConnection link = null;
            try {
                link = open(url, 4000, 5000);
                int code = link.getResponseCode();
                if (code != 200) throw new IOException("ответ " + code);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] part = new byte[8192];
                try (InputStream in = link.getInputStream()) {
                    for (int n; (n = in.read(part)) > 0; ) {
                        out.write(part, 0, n);
                        if (out.size() > TEXT) throw new IOException("субтитры велики");
                    }
                }
                String text = new String(out.toByteArray(), StandardCharsets.UTF_8);
                if (!text.startsWith("WEBVTT") && !text.startsWith("\uFEFFWEBVTT")) throw new IOException("это не субтитры");
                return text;
            } catch (IOException e) {
                last = e;
            } finally {
                if (link != null) link.disconnect();
            }
        }
        throw last == null ? new IOException("нет адреса") : last;
    }
}
