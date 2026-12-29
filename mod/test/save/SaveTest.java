package app.adskip;

import android.content.Context;
import android.os.Handler;
import android.text.SpannableString;
import android.text.style.RelativeSizeSpan;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;
import com.ss.android.ugc.aweme.base.model.UrlModel;
import com.ss.android.ugc.aweme.feed.model.*;
import com.ss.android.ugc.aweme.utils.ActivityStack;
import java.io.*;
import java.lang.reflect.Method;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** Сохранение без водяного знака: выбор файла, загрузка по плохой сети, вид файла, кнопка и вся работа от нажатия до галереи. */
public class SaveTest {
    static int good, bad;

    static void check(String name, boolean ok, Object got) {
        if (ok) good++;
        else {
            bad++;
            System.out.println("НЕТ " + name + ": " + got);
        }
    }

    // --- Сервер ----------------------------------------------------------

    interface Script {
        void serve(int n, String path, long from, OutputStream out) throws Exception;
    }

    /** Отвечает, как велит сценарий: в том числе обрывает связь и врёт. */
    static final class Server implements Closeable {
        final ServerSocket door;
        final List<String> asked = Collections.synchronizedList(new ArrayList<>());
        volatile Script script;

        Server() throws IOException {
            door = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            Thread t = new Thread(() -> {
                while (!door.isClosed()) try {
                    Socket s = door.accept();
                    Thread one = new Thread(() -> talk(s));
                    one.setDaemon(true);
                    one.start();
                } catch (IOException e) {
                    if (!door.isClosed()) System.out.println("сервер: " + e);
                }
            });
            t.setDaemon(true);
            t.start();
        }

        void talk(Socket s) {
            try (Socket own = s) {
                BufferedReader in = new BufferedReader(new InputStreamReader(own.getInputStream(), StandardCharsets.ISO_8859_1));
                String first = in.readLine();
                if (first == null) return;
                long from = 0;
                for (String l; (l = in.readLine()) != null && !l.isEmpty(); ) if (l.toLowerCase(Locale.ROOT).startsWith("range:")) from = Long.parseLong(l.replaceAll("\\D+(\\d+)-.*", "$1"));
                String path = first.split(" ")[1];
                int n;
                synchronized (asked) {
                    asked.add(path + (from > 0 ? "@" + from : ""));
                    n = asked.size();
                }
                script.serve(n, path, from, own.getOutputStream());
                own.getOutputStream().flush();
            } catch (Exception e) {
                // Клиент ушёл, не дослушав: так и бывает при отмене.
            }
        }

        String url(String path) {
            return "http://127.0.0.1:" + door.getLocalPort() + path;
        }

        void with(Script s) {
            asked.clear();
            script = s;
        }

        @Override
        public void close() throws IOException {
            door.close();
        }
    }

    static void head(OutputStream out, String status, String... lines) throws IOException {
        StringBuilder s = new StringBuilder("HTTP/1.1 " + status + "\r\nConnection: close\r\n");
        for (String l : lines) s.append(l).append("\r\n");
        out.write(s.append("\r\n").toString().getBytes(StandardCharsets.ISO_8859_1));
    }

    /** Честный ответ с байта from, но не больше limit байт. */
    static void give(OutputStream out, byte[] file, long from, int limit) throws IOException {
        int left = file.length - (int) from;
        if (from > 0) head(out, "206 Partial Content", "Content-Length: " + left, "Content-Range: bytes " + from + "-" + (file.length - 1) + "/" + file.length);
        else head(out, "200 OK", "Content-Length: " + left);
        out.write(file, (int) from, Math.min(left, limit));
    }

    static byte[] mp4(int size, int seed) {
        byte[] b = new byte[size];
        new Random(seed).nextBytes(b);
        byte[] h = {0, 0, 0, 24, 'f', 't', 'y', 'p', 'i', 's', 'o', 'm', 0, 0, 2, 0, 'i', 's', 'o', 'm', 'm', 'p', '4', '2'};
        System.arraycopy(h, 0, b, 0, h.length);
        return b;
    }

    static byte[] jpeg(int size, int seed) {
        byte[] b = mp4(size, seed);
        b[0] = (byte) 0xff;
        b[1] = (byte) 0xd8;
        b[2] = (byte) 0xff;
        return b;
    }

    // --- Загрузка --------------------------------------------------------

    static File part;
    static final BooleanSupplier YES = () -> true;

    static String fetch(byte[] want, BooleanSupplier needed, String... urls) {
        long[] most = {0};
        try {
            long n = new Fetch(Load::open, 5).file(Arrays.asList(urls), part, (at, all) -> {
                if (all >= 0 && at > all) throw new IllegalStateException("больше целого");
                most[0] = Math.max(most[0], at);
            }, needed);
            if (n < 0) return "отмена";
            byte[] got = Files.readAllBytes(part.toPath());
            return n == got.length && Arrays.equals(got, want) && most[0] == n ? "целый" : "испорчен " + n + " " + got.length;
        } catch (IOException e) {
            return e.getClass().getSimpleName();
        }
    }

    static void is(String name, Server s, String got, String want, String asked) {
        check(name, got.equals(want), got);
        if (asked != null) check(name + ", просьбы", String.join(" ", s.asked).equals(asked), s.asked);
    }

    static void fetching(Server s) throws Exception {
        byte[] f = mp4(500_000, 1), small = mp4(1000, 2);
        String a = s.url("/a"), b = s.url("/b");
        s.with((n, p, from, out) -> give(out, f, from, f.length));
        is("простая загрузка", s, fetch(f, YES, a, b), "целый", "/a");
        s.with((n, p, from, out) -> give(out, f, from, n == 1 ? 200_000 : f.length));
        is("обрыв и продолжение", s, fetch(f, YES, a, b), "целый", "/a /b@200000");
        s.with((n, p, from, out) -> give(out, f, 0, n == 1 ? 200_000 : f.length));
        is("сервер не умеет продолжать", s, fetch(f, YES, a, b), "целый", "/a /b@200000");
        s.with((n, p, from, out) -> {
            if (n != 2) give(out, f, from, n == 1 ? 200_000 : f.length);
            else {
                head(out, "206 Partial Content", "Content-Length: 10", "Content-Range: bytes 5-14/500000");
                out.write(new byte[10]);
            }
        });
        is("продолжение не с того места", s, fetch(f, YES, a), "целый", "/a /a@200000 /a");
        s.with((n, p, from, out) -> give(out, p.equals("/b") ? small : f, p.equals("/b") ? 0 : from, n == 1 ? 700 : f.length));
        is("по второму адресу другой файл", s, fetch(small, YES, a, b), "целый", "/a /b@700");
        s.with((n, p, from, out) -> {
            if (p.equals("/b")) {
                head(out, "206 Partial Content", "Content-Length: 300", "Content-Range: bytes 700-999/1000");
                out.write(small, 700, 300);
            } else give(out, f, from, n == 1 ? 700 : f.length);
        });
        is("продолжение от файла другой длины", s, fetch(f, YES, a, b), "целый", "/a /b@700 /a");
        s.with((n, p, from, out) -> {
            if (p.equals("/a")) head(out, "403 Forbidden", "Content-Length: 0");
            else give(out, f, from, n == 2 ? 100 : f.length);
        });
        is("первый адрес отказал", s, fetch(f, YES, a, b), "целый", "/a /b /b@100");
        s.with((n, p, from, out) -> head(out, p.equals("/a") ? "403 Forbidden" : "404 Not Found", "Content-Length: 0"));
        is("отказали все", s, fetch(f, YES, a, b), "Refused", "/a /b");
        s.with((n, p, from, out) -> {
            if (n < 4) head(out, "503 Service Unavailable", "Content-Length: 0");
            else give(out, f, from, f.length);
        });
        is("сервер занят, потом ответил", s, fetch(f, YES, a), "целый", "/a /a /a /a");
        s.with((n, p, from, out) -> head(out, "503 Service Unavailable", "Content-Length: 0"));
        is("сервер занят всегда", s, fetch(f, YES, a), "Lost", "/a /a /a /a");
        s.with((n, p, from, out) -> {
            head(out, "200 OK");
            out.write(f);
        });
        is("размер не назван", s, fetch(f, YES, a), "целый", "/a");
        s.with((n, p, from, out) -> head(out, "200 OK", "Content-Length: 0"));
        is("пустой ответ", s, fetch(new byte[0], YES, a), "целый", "/a");
        s.with((n, p, from, out) -> head(out, "200 OK"));
        is("пустой ответ без размера", s, fetch(f, YES, a), "Lost", null);
        s.with((n, p, from, out) -> give(out, f, from, 50_000));
        is("каждый раз только десятая часть", s, fetch(f, YES, a), "целый", null);
        check("десять просьб", s.asked.size() == 10, s.asked.size());
        s.with((n, p, from, out) -> give(out, f, 0, 1000 + n));
        is("топчется на месте", s, fetch(f, YES, a), "Lost", null);
        check("не бесконечно", s.asked.size() == 40, s.asked.size());
        s.with((n, p, from, out) -> {
            if (n == 1) give(out, f, 0, 1000);
            else if (n == 2) head(out, "416 Range Not Satisfiable", "Content-Length: 0");
            else give(out, f, from, f.length);
        });
        is("сервер забыл файл", s, fetch(f, YES, a), "целый", "/a /a@1000 /a");
        s.with((n, p, from, out) -> give(out, small, from, small.length));
        is("после большого файла маленький", s, fetch(small, YES, a), "целый", "/a");
        s.with((n, p, from, out) -> {
            give(out, f, from, 100_000);
            if (n == 1) {
                out.flush();
                Thread.sleep(1500);
            } else out.write(f, (int) from + 100_000, f.length - (int) from - 100_000);
        });
        is("сервер замолчал", s, fetch(f, YES, a), "целый", "/a /a@100000");
        long since = System.nanoTime();
        s.with((n, p, from, out) -> {
            head(out, "200 OK", "Content-Length: " + f.length);
            for (int i = 0; i < 100; i++) {
                out.write(f, i * 1000, 1000);
                out.flush();
                Thread.sleep(20);
            }
        });
        int[] left = {8};
        is("отмена посреди файла", s, fetch(f, () -> left[0]-- > 0, a), "отмена", "/a");
        s.with((n, p, from, out) -> head(out, "503 Service Unavailable", "Content-Length: 0"));
        int[] few = {2};
        is("отмена в ожидании", s, fetch(f, () -> few[0]-- > 0, a), "отмена", null);
        check("отмена быстрая", System.nanoTime() - since < 1_500_000_000L, (System.nanoTime() - since) / 1_000_000);
        ServerSocket shut = new ServerSocket(0);
        String nobody = "http://127.0.0.1:" + shut.getLocalPort() + "/x";
        shut.close();
        is("никто не отвечает", s, fetch(f, YES, nobody), "Lost", null);
        s.with((n, p, from, out) -> give(out, f, from, f.length));
        is("первый сервер лежит", s, fetch(f, YES, nobody, a), "целый", "/a");
        is("адресов нет", s, fetch(f, YES), "Lost", null);
        File file = part;
        part = file.getParentFile();
        is("писать некуда", s, fetch(f, YES, a), "Unwritten", null);
        part = file;
        check("место кончилось", Fetch.full(new IOException("x", new IOException("write failed: ENOSPC (No space left on device)"))) && !Fetch.full(new IOException("ответ 500")), "");
        // Случайная сеть: рвётся где угодно, врёт про продолжение, отказывает. Файл либо целый, либо честная ошибка.
        int whole = 0, honest = 0;
        for (int i = 0; i < 300; i++) {
            Random r = new Random(i);
            byte[] x = mp4(1000 + r.nextInt(200_000), i);
            s.with((n, p, from, out) -> {
                int luck;
                synchronized (r) {
                    luck = r.nextInt(100);
                }
                if (luck < 15) return;
                if (luck < 25) head(out, "500 Oops", "Content-Length: 0");
                else if (luck < 30) head(out, "206 Partial Content", "Content-Length: 5", "Content-Range: bytes 0-4/" + x.length);
                else if (luck < 40) give(out, x, 0, luck * x.length / 60);
                else give(out, x, from, luck < 75 ? (x.length - (int) from) * (luck - 40) / 35 : x.length);
            });
            String got = fetch(x, YES, a, b);
            if (got.equals("целый")) whole++;
            else if (got.equals("Lost")) honest++;
            else check("случайная сеть " + i, false, got);
        }
        check("случайная сеть", whole > 250 && whole + honest == 300, whole + " целых, " + honest + " ошибок");
    }

    // --- Выбор файла -----------------------------------------------------

    static UrlModel url(int w, int h, long size, String key, String... urls) {
        return new UrlModel() {
            @Override
            public int getWidth() {
                return w;
            }

            @Override
            public int getHeight() {
                return h;
            }

            @Override
            public long getSize() {
                return size;
            }

            @Override
            public List getUrlList() {
                return Arrays.asList(urls);
            }

            @Override
            public String getaK() {
                return key;
            }
        };
    }

    static Aweme video(BitRate... rates) {
        Aweme a = new Aweme();
        a.id = "7";
        a.video = new Video();
        a.video.rates = Arrays.asList((Object[]) rates);
        return a;
    }

    static BitRate rate(int codec, int w, int h, int size, String url) {
        BitRate r = new BitRate();
        r.codec = codec;
        r.size = size;
        r.addr = url(w, h, 0, null, url);
        return r;
    }

    static Aweme album(String[]... photos) {
        Aweme a = new Aweme();
        a.id = "8";
        a.type = 150;
        a.album = new PhotoModeImageInfo();
        a.album.imageList = new ArrayList<Object>();
        for (String[] p : photos) {
            PhotoModeImageUrlModel m = new PhotoModeImageUrlModel();
            m.displayImageNoWatermark = p == null ? null : url(0, 0, 0, null, p);
            a.album.imageList.add(m);
        }
        return a;
    }

    static void picking() {
        BitRate dash = rate(1, 2160, 3840, 9_000_000, "dash"), hdr = rate(1, 1440, 2560, 9_000_000, "hdr"), next = rate(2, 1440, 2560, 5_000_000, "h266"), shut = rate(0, 1080, 1920, 5_000_000, "shut");
        dash.dash = true;
        hdr.hdr = 10;
        shut.addr = url(1080, 1920, 0, "ключ", "shut");
        Aweme a = video(rate(0, 576, 1024, 2_000_000, "540"), rate(1, 1080, 1920, 3_000_000, "1080low"), next, dash, hdr, shut, rate(1, 1080, 1920, 6_000_000, "1080"), rate(0, 720, 1280, 4_000_000, "720"));
        check("самый чёткий из открытых", Pick.files(a).toString().equals("[[[1080], [1080low], [720]]]"), Pick.files(a));
        a = video(rate(1, 720, 1280, 9_000_000, "hevc"), rate(0, 720, 1280, 3_000_000, "h264"), rate(0, 720, 1280, 5_000_000, "h264big"));
        check("при равной чёткости H.264", Pick.files(a).toString().equals("[[[h264big], [h264], [hevc]]]"), Pick.files(a));
        a = video(rate(0, 1920, 1080, 1, "wide"), rate(0, 720, 1280, 9, "tall"));
        check("чёткость по короткой стороне", Pick.files(a).get(0).get(0).get(0).equals("wide"), Pick.files(a));
        check("есть что сохранить", Pick.able(a), "");
        a.paid = true;
        check("платный ролик не трогаем", !Pick.able(a), "");
        a.paid = false;
        a.type = 101;
        check("эфир не трогаем", !Pick.able(a), "");
        check("только зашифрованный", !Pick.able(video(shut)), "");
        check("только H.266", !Pick.able(video(next)), "");
        check("нет ролика", !Pick.able(null) && !Pick.able(new Aweme()), "");
        Aweme empty = video();
        check("нет файлов", !Pick.able(empty), "");
        a = album(new String[]{"https://p/1.heic?x=1", "https://q/1.heic?x=1", "https://p/1.jpeg?x=.heic"}, null, new String[]{"https://p/2.image", "https://p/2.webp"}, new String[0]);
        check("фотографии", Pick.files(a).toString().equals("[[[https://p/1.jpeg?x=.heic], [https://p/1.heic?x=1, https://q/1.heic?x=1]], [[https://p/2.webp], [https://p/2.image]]]"), Pick.files(a));
        check("фотографии можно", Pick.able(a), "");
        check("журнал о фотографиях", Pick.about(a).equals("фото 2: jpeg heic heic"), Pick.about(a));
        check("журнал о ролике", Pick.about(video(rate(1, 1080, 1920, 6_144_000, "a"), rate(0, 720, 1280, 2048, "b"))).equals("ролик: 1080 HEVC 6000 КБ, 720 H.264 2 КБ"), Pick.about(video(rate(1, 1080, 1920, 6_144_000, "a"))));
        check("пустой альбом", !Pick.able(album()), "");
    }

    static void kinds() {
        String[][] all = {{"\u00ff\u00d8\u00ff\u00e0....", "jpg"}, {"\u0089PNG\r\n\u001a\n....", "png"}, {"RIFF....WEBPVP8 ", "webp"}, {"GIF89a..........", "gif"},
            {"\0\0\0\u0018ftypisom\0\0\2\0isommp42", "mp4"}, {"\0\0\0\u001cftypmp42\0\0\0\0isommp42hvc1", "mp4"}, {"\0\0\0\u0018ftypheic\0\0\0\0mif1heic", "heic"}, {"\0\0\0\u0018ftypmif1\0\0\0\0mif1heic", "heic"},
            {"\0\0\0\u0018ftypmif1\0\0\0\0mif1vvic", "нет"}, {"\0\0\0\u0018ftypvvic\0\0\0\0mif1vvic", "нет"}, {"\0\0\0\u0018ftypavif\0\0\0\0mif1avif", "нет"}, {"<!DOCTYPE html><html>", "нет"}, {"{\"error\":1}", "нет"}, {"", "нет"}, {"\0\0\0\u0018ftyp", "нет"},
            {"\0\0\0\u0010ftypisom\0\0\2\0vvic", "mp4"}};
        for (String[] k : all) {
            Kind got = Kind.of(k[0]);
            check("вид файла " + k[1], (got == null ? "нет" : got.end).equals(k[1]), got == null ? "нет" : got.end);
        }
    }

    // --- Кнопка ----------------------------------------------------------

    /** Методы X.0wlM из TikTok 48.3.3. */
    interface Button {
        void LJ();
        int LJFF();
        int LJI();
        Object LJII();
        int LJIIIIZZ();
        float LJIIJ();
        int LJIIJJI();
        void LJIJJLI(Object a, android.content.Context b);
        Integer LJJ();
        boolean LJJIFFI();
        String LJJII();
        void LJJIII(Object a);
        Integer LJJIIJ();
        boolean LJJIIJZLJL();
        void LJJIIZ(android.view.View a, Object b);
        Object LJJIJ();
        void LJJIJIIJI(android.view.View a, Object b);
        void LJJIJL(Object a, android.content.Context b);
        Integer LJJIJLIJ();
        void LJJIL(Object a, android.content.Context b);
        void LJJIZ(android.widget.TextView a);
        int LJJJ();
        void LJJJJ(android.view.View a, Object b);
        void LJJJJIZL(Object a, android.view.View b, int c);
        void LJJJJL(Object a);
        boolean LJJJJLL();
        boolean LJJJLZIJ();
        int LJJJZ(Object a);
        int LJJLIIIJJI();
        boolean LJJLIIIJLJLI();
        boolean enable();
        String key();
        String label();
    }

    /** Лист TikTok в той части, где лежат начала групп. */
    public static class Sheet {
        public final List<Object> LJI;

        Sheet(Object... starts) {
            LJI = starts == null ? null : Collections.unmodifiableList(Arrays.asList(starts));
        }
    }

    static String groups(Object... starts) throws Exception {
        Sheet s = new Sheet(starts);
        Share.shift(Sheet.class.getField("LJI"), s);
        return String.valueOf(s.LJI);
    }

    static void button() throws Exception {
        check("группы меню", groups(0, 3, 9).equals("[0, 4, 10]") && groups().equals("[]") && groups((Object[]) null).equals("null"), groups(0, 3, 9));
        Aweme a = video(rate(0, 720, 1280, 5, "x"));
        Object self = new Object();
        Set<String> own = new HashSet<>(Arrays.asList("LJII", "LJJIJ", "LJJJZ", "LJJIZ", "LJJIIZ", "LJJIJIIJI", "LJJIJL", "LJIJJLI"));
        int n = 0;
        for (Method m : Button.class.getDeclaredMethods()) {
            n++;
            if (own.contains(m.getName())) continue;
            Object got = Share.answer(self, m, new Object[m.getParameterCount()], a);
            Class<?> r = m.getReturnType();
            boolean fits = r == int.class ? got instanceof Integer : r == boolean.class ? got instanceof Boolean : r == float.class ? got instanceof Float : got == null || r.isInstance(got);
            check("ответ " + m.getName(), fits, got);
        }
        check("методов", n == 33, n);
        check("имя", Share.answer(self, Button.class.getMethod("key"), null, a).equals("save_no_watermark"), "");
        check("нажимается и закрывает лист", Boolean.TRUE.equals(Share.answer(self, Button.class.getMethod("enable"), null, a)) && Boolean.TRUE.equals(Share.answer(self, Button.class.getMethod("LJJIFFI"), null, a)), "");
        check("равна только себе", Boolean.TRUE.equals(Share.answer(self, Object.class.getMethod("equals", Object.class), new Object[]{self}, a)) && Boolean.FALSE.equals(Share.answer(self, Object.class.getMethod("equals", Object.class), new Object[]{a}, a)), "");
        Method name = Button.class.getMethod("LJJIZ", TextView.class);
        TextView v = new TextView();
        v.size = new ViewGroup.LayoutParams(-1);
        ViewGroup box = new ViewGroup();
        box.size = new ViewGroup.LayoutParams(180);
        v.parent = box;
        Share.answer(self, name, new Object[]{v}, a);
        SpannableString s = (SpannableString) v.text;
        float size = ((RelativeSizeSpan) s.span).size;
        check("подпись помещается", s.toString().equals("Без водяного\nзнака") && 12 * 17 * size <= 180 && size > .8f, size);
        box.size = new ViewGroup.LayoutParams(400);
        Share.answer(self, name, new Object[]{v}, a);
        check("места много", ((SpannableString) v.text).span == null, "");
        box.size = null;
        Share.answer(self, name, new Object[]{v}, a);
        check("ширина не задана", ((SpannableString) v.text).span != null, "");
        v.gravity = 0x800033;
        Share.answer(self, name, new Object[]{v}, a);
        check("в меню строкой", v.text.equals("Скачать без водяного знака"), v.text);
    }

    // --- От нажатия до галереи -------------------------------------------

    static void main(Runnable r) throws Exception {
        Handler.MAIN.submit(r).get();
    }

    static void press(Aweme a) throws Exception {
        main(() -> Save.start(a));
    }

    static void wait(String name, BooleanSupplier ok) throws Exception {
        for (int i = 0; i < 1500 && !ok.getAsBoolean(); i++) Thread.sleep(10);
        check(name, ok.getAsBoolean(), Note.done + " " + Log.errors);
        // Просьба снимается с учёта последней.
        Thread.sleep(30);
        main(() -> {});
    }

    static void clear() {
        for (List<?> l : Arrays.asList(Note.done, Note.going, Log.errors, Log.said, Gallery.names, Gallery.files)) l.clear();
        Toast.last = null;
        Note.hidden = 0;
        Gallery.fail = null;
    }

    static int left() {
        String[] all = new File(Context.cache, "adskip-save").list();
        return all == null ? 0 : all.length;
    }

    static void saving(Server s) throws Exception {
        File folder = new File(Context.cache, "adskip-save");
        check("папка", folder.mkdirs(), folder);
        Files.write(new File(folder, "part-old.tmp").toPath(), new byte[10]);
        byte[] f = mp4(3_000_000, 9);
        Aweme a = video(rate(0, 720, 1280, 5, s.url("/v")));
        s.with((n, p, from, out) -> give(out, f, from, f.length));
        press(a);
        wait("ролик сохранён", () -> Note.done.contains("Сохранено в галерею [Открыть]"));
        check("ролик целый", Gallery.files.size() == 1 && Arrays.equals(Gallery.files.get(0), f), Gallery.files.size());
        check("имя файла", Gallery.names.get(0).matches("TikTok_\\d{4}-\\d\\d-\\d\\d_\\d\\d-\\d\\d-\\d\\d\\.mp4 video/mp4"), Gallery.names);
        check("сразу видно, что началось", Note.going.get(0).equals("Скачиваю…"), Note.going);
        check("временных файлов нет, старый убран", left() == 0, left());
        check("в журнале нет адреса", Log.said.size() == 2 && !String.join(" ", Log.said).contains("http") && Log.errors.isEmpty(), Log.said + " " + Log.errors);
        main(Note.action);
        check("открывает его", ActivityStack.top.opened.data.name.endsWith(".mp4") && ActivityStack.top.opened.type.equals("video/mp4"), "");
        // Два нажатия подряд, второй ролик ждёт первого
        clear();
        CountDownLatch go = new CountDownLatch(1);
        s.with((n, p, from, out) -> {
            head(out, "200 OK", "Content-Length: " + f.length);
            out.write(f, 0, 1_000_000);
            out.flush();
            if (p.equals("/v")) go.await();
            Thread.sleep(300);
            out.write(f, 1_000_000, f.length - 1_000_000);
        });
        press(a);
        press(a);
        Aweme b = video(rate(0, 720, 1280, 5, s.url("/w")));
        b.id = "9";
        press(b);
        go.countDown();
        wait("оба сохранены", () -> Note.done.size() == 2);
        check("одно и то же дважды не качает", Gallery.files.size() == 2 && String.join(" ", s.asked).equals("/v /w"), s.asked);
        check("про очередь сказано", Note.going.stream().anyMatch(t -> t.equals("Скачиваю… 100 %, ждёт ещё 1") || t.matches("Скачиваю… \\d+ %, ждёт ещё 1")), Note.going);
        // Отмена и новое нажатие
        clear();
        s.with((n, p, from, out) -> {
            head(out, "200 OK", "Content-Length: " + f.length);
            for (int i = 0; i < 3_000_000; i += 100_000) {
                out.write(f, i, 100_000);
                out.flush();
                Thread.sleep(n == 1 ? 40 : 1);
            }
        });
        press(a);
        Thread.sleep(200);
        main(Note.cancel);
        press(a);
        wait("после отмены сохраняется снова", () -> Note.done.size() == 1);
        check("отменённого в галерее нет", Gallery.files.size() == 1 && Note.hidden == 1 && Log.said.contains("сохранение отменено"), Gallery.files.size() + " " + Log.said);
        check("после отмены чисто", left() == 0, left());
        // Лучшая версия недоступна, берём следующую
        clear();
        Aweme two = video(rate(1, 1080, 1920, 5, s.url("/best")), rate(0, 720, 1280, 5, s.url("/next")));
        s.with((n, p, from, out) -> {
            if (p.equals("/best")) head(out, "404 Not Found", "Content-Length: 0");
            else give(out, f, from, f.length);
        });
        press(two);
        wait("запасная версия", () -> Note.done.contains("Сохранено в галерею [Открыть]"));
        // Вместо ролика страница входа в чужой Wi-Fi
        clear();
        byte[] page = "<html>Войдите в сеть Wi-Fi, чтобы продолжить</html>".getBytes(StandardCharsets.UTF_8);
        s.with((n, p, from, out) -> give(out, page, from, page.length));
        press(two);
        wait("чужая страница вместо ролика", () -> Note.done.contains("Не получилось сохранить [Повторить]"));
        check("в галерею не попала", Gallery.files.isEmpty(), Gallery.names);
        clear();
        s.with((n, p, from, out) -> head(out, "403 Forbidden", "Content-Length: 0"));
        press(two);
        wait("ссылка устарела", () -> Note.done.contains("Ссылка устарела, обнови ленту"));
        clear();
        s.with((n, p, from, out) -> give(out, f, from, f.length));
        Gallery.fail = new IOException("write failed: ENOSPC (No space left on device)");
        press(a);
        wait("нет места", () -> Note.done.contains("На телефоне не хватает места"));
        check("после ошибки чисто", left() == 0, left());
        // Фотографии: на третьей пропала связь, повтор продолжает с неё
        clear();
        boolean[] on = {false};
        s.with((n, p, from, out) -> {
            if (p.equals("/3.jpeg") && !on[0]) return;
            byte[] one = jpeg(40_000, p.charAt(1));
            give(out, one, from, one.length);
        });
        Aweme album = album(new String[]{s.url("/1.jpeg")}, new String[]{s.url("/2.jpeg")}, new String[]{s.url("/3.jpeg")}, new String[]{s.url("/4.jpeg")});
        press(album);
        wait("связь пропала на третьей", () -> Note.done.contains("Сохранено 2 из 4, дальше нет связи [Повторить]"));
        on[0] = true;
        main(Note.action);
        wait("повтор докачал", () -> Note.done.contains("Сохранено фото: 4 [Открыть]"));
        check("каждая по разу", Gallery.names.size() == 4 && Gallery.names.get(3).endsWith("_4.jpg image/jpeg"), Gallery.names);
        // WebP переписываем в JPEG, а если он не открылся, берём HEIC
        clear();
        byte[] webp = "RIFF....WEBPVP8 и сама картинка".getBytes(StandardCharsets.UTF_8), broken = webp.clone(), heic = "\0\0\0\u0018ftypheic\0\0\0\0mif1heic и сама картинка".getBytes(StandardCharsets.UTF_8);
        broken[broken.length - 1] = 13;
        s.with((n, p, from, out) -> {
            byte[] one = p.equals("/1.webp") ? webp : p.equals("/2.webp") ? broken : heic;
            give(out, one, from, one.length);
        });
        press(album(new String[]{s.url("/1.heic"), s.url("/1.webp")}, new String[]{s.url("/2.webp"), s.url("/2.heic")}));
        wait("фотографии в JPEG", () -> Note.done.contains("Сохранено фото: 2 [Открыть]"));
        check("вид и источник", Gallery.names.get(0).endsWith("_1.jpg image/jpeg") && Gallery.names.get(1).endsWith("_2.jpg image/jpeg") && Gallery.files.get(0).length == webp.length && Gallery.files.get(1).length == heic.length && String.join(" ", s.asked).equals("/1.webp /2.webp /2.heic"), Gallery.names + " " + s.asked);
        // TikTok свёрнут
        clear();
        ActivityStack.away = true;
        s.with((n, p, from, out) -> give(out, f, from, f.length));
        press(a);
        wait("свёрнут: говорит Android", () -> "Сохранено в галерею".equals(Toast.last));
        check("свёрнут: на экран не лезет", Note.done.isEmpty() && Note.going.isEmpty(), Note.going);
        ActivityStack.away = false;
        // Старый Android без разрешения
        clear();
        Gallery.locked = true;
        press(a);
        check("просит разрешение", ActivityStack.top.asked != null && Note.done.contains("Разреши доступ к памяти и нажми ещё раз"), Note.done);
        Gallery.locked = false;
        press(a);
        wait("после разрешения сохраняет", () -> Note.done.contains("Сохранено в галерею [Открыть]"));
        // Репост: внутри чужой ролик
        clear();
        Aweme repost = new Aweme();
        repost.id = "10";
        repost.inside = a;
        check("репост можно", Pick.able(repost), "");
        press(repost);
        wait("ролик из репоста", () -> Gallery.files.size() == 1);
    }

    public static void main(String[] args) throws Exception {
        Path temp = Files.createTempDirectory(Paths.get("mod/log/test"), "save");
        part = temp.resolve("part").toFile();
        Context.cache = temp.toFile();
        picking();
        kinds();
        button();
        try (Server s = new Server()) {
            fetching(s);
            saving(s);
        }
        System.out.println(good + " из " + (good + bad));
        System.exit(bad == 0 ? 0 : 1);
    }
}
