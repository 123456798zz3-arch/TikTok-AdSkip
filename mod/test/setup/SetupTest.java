package app.adskip.setup;

import com.android.apksig.ApkVerifier;
import java.io.*;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.ReadableByteChannel;
import java.nio.channels.WritableByteChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.*;

/** Установщик на ПК: разница, докачка с нарочно плохого сервера, сборка и подпись. Ключи лежат в папке из первого параметра. */
public final class SetupTest {
    private static int good, all;
    private static Path dir;

    private static void is(String what, boolean ok) {
        all++;
        if (ok) good++;
        else System.out.println("НЕТ  " + what);
    }

    interface Run {
        void run() throws Exception;
    }

    /** Должно упасть именно так. */
    private static void fails(String what, Class<? extends Throwable> kind, Run r) {
        try {
            r.run();
            is(what + ": не упало", false);
        } catch (Throwable e) {
            is(what + ": упало иначе, " + e, kind.isInstance(e));
        }
    }

    public static void main(String[] a) throws Exception {
        dir = Path.of(a[0]);
        delta();
        fetch();
        make();
        key();
        System.out.println(good + " из " + all);
        if (good != all) System.exit(1);
    }

    private static void delta() throws Exception {
        Random r = new Random(5);
        for (int n = 0; n < 60; n++) {
            byte[] old = new byte[n == 0 ? 0 : n == 1 ? 1 : r.nextInt(60_000)];
            r.nextBytes(old);
            // Похоже на код: много повторов, а не чистый шум.
            for (int i = 64; i < old.length; i++) if (r.nextInt(4) > 0) old[i] = old[i - 64];
            byte[] now = old.clone();
            for (int k = r.nextInt(8); k > 0; k--) {
                int at = now.length == 0 ? 0 : r.nextInt(now.length), cut = Math.min(r.nextInt(500), now.length - at);
                byte[] fresh = new byte[r.nextInt(500)];
                r.nextBytes(fresh);
                now = Seal.join(Arrays.copyOf(now, at), fresh, Arrays.copyOfRange(now, at + cut, now.length));
            }
            for (int i = r.nextInt(50); i < now.length; i += 1 + r.nextInt(300)) now[i]++;
            if (n == 2) now = new byte[0];
            byte[] d = Diff.make(old, now);
            is("разница " + n, Arrays.equals(now, Delta.apply(old, d)));
            if (n > 5) fails("обрезанная разница " + n, IOException.class, () -> Delta.apply(old, Arrays.copyOf(d, d.length - 40)));
        }
    }

    /** Сервер, который портится по заказу. Отвечает на один запрос и закрывает соединение. */
    private static final class Bad extends Thread implements AutoCloseable {
        final ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        final byte[] file;
        /** Сколько ответов подряд оборвать на середине, сколько раз промолчать, сколько раз сказать code. */
        volatile int cuts, silent, errors, code = 500, asked;
        volatile boolean whole, wrong;
        volatile long size, sent;

        Bad(byte[] file) throws IOException {
            this.file = file;
            size = file.length;
            setDaemon(true);
            start();
        }

        String link(String path) {
            return "http://127.0.0.1:" + server.getLocalPort() + path;
        }

        @Override
        public void run() {
            while (!server.isClosed()) try (Socket s = server.accept()) {
                BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
                String first = in.readLine(), range = "";
                for (String l; (l = in.readLine()) != null && !l.isEmpty(); ) if (l.startsWith("Range: bytes=")) range = l.substring(13);
                answer(first, range, s.getOutputStream());
            } catch (IOException e) {
                if (!server.isClosed()) System.out.println("сервер: " + e);
            }
        }

        private void head(OutputStream out, String status, String... more) throws IOException {
            out.write(("HTTP/1.1 " + status + "\r\nConnection: close\r\n" + String.join("\r\n", more) + (more.length > 0 ? "\r\n\r\n" : "\r\n")).getBytes(StandardCharsets.US_ASCII));
        }

        private void answer(String first, String range, OutputStream out) throws IOException {
            if (first.startsWith("GET /go ")) {
                head(out, "302 Found", "Location: /tiktok.apk?again=1", "Content-Length: 0");
                return;
            }
            asked++;
            if (silent > 0) {
                silent--;
                // Соединение есть, а ответа нет: ждём, пока закроют с той стороны.
                try { Thread.sleep(3000); } catch (InterruptedException e) { throw new IOException(e); }
                return;
            }
            if (errors > 0) {
                errors--;
                head(out, code + " Error", "Content-Length: 0");
                return;
            }
            if (whole) {
                head(out, "200 OK", "Content-Length: 0");
                return;
            }
            int from = Integer.parseInt(range.split("-")[0]), to = Integer.parseInt(range.split("-")[1]) + 1;
            int stop = cuts > 0 ? from + (to - from) * 2 / 3 : to;
            if (cuts > 0) cuts--;
            byte[] data = Arrays.copyOfRange(file, from, stop);
            if (wrong) data[0] ^= 1;
            sent += data.length;
            head(out, "206 Partial Content", "Content-Range: bytes " + from + "-" + (to - 1) + "/" + size, "Content-Length: " + (to - from));
            out.write(data);
        }

        @Override
        public void close() throws IOException {
            server.close();
        }
    }

    /** Рецепт на два куска файла с дырой между ними. */
    private static Recipe recipe(byte[] file, String... links) throws Exception {
        StringBuilder s = new StringBuilder("target x\nversion 1\npage http://127.0.0.1/\nhome http://127.0.0.1/\nbuild 1\nwhole " + file.length + "\n");
        for (String l : links) s.append("link ").append(l).append('\n');
        int[][] need = {{0, 40_000}, {70_000, file.length}};
        for (int[] n : need) for (int at = n[0]; at < n[1]; at += 7000) {
            byte[] c = Arrays.copyOfRange(file, at, Math.min(at + 7000, n[1]));
            s.append("chunk ").append(at).append(' ').append(c.length).append(' ').append(Recipe.hex(MessageDigest.getInstance("SHA-256").digest(c))).append('\n');
        }
        return Recipe.read(new ByteArrayInputStream(s.toString().getBytes(StandardCharsets.UTF_8)));
    }

    private static boolean same(byte[] file, Path got) throws IOException {
        byte[] b = Files.readAllBytes(got);
        return Arrays.equals(Arrays.copyOf(b, 40_000), Arrays.copyOf(file, 40_000)) && Arrays.equals(Arrays.copyOfRange(b, 70_000, b.length), Arrays.copyOfRange(file, 70_000, file.length))
            && Arrays.equals(Arrays.copyOfRange(b, 40_000, 70_000), new byte[30_000]);
    }

    /** Диск, на котором кончилось место. */
    private static final class Full extends FileChannel {
        @Override public int write(ByteBuffer b, long at) throws IOException { throw new IOException("write failed: ENOSPC (No space left on device)"); }
        @Override public int read(ByteBuffer b, long at) { return -1; }
        @Override public int read(ByteBuffer b) { throw new UnsupportedOperationException(); }
        @Override public long read(ByteBuffer[] b, int from, int n) { throw new UnsupportedOperationException(); }
        @Override public int write(ByteBuffer b) { throw new UnsupportedOperationException(); }
        @Override public long write(ByteBuffer[] b, int from, int n) { throw new UnsupportedOperationException(); }
        @Override public long position() { throw new UnsupportedOperationException(); }
        @Override public FileChannel position(long at) { throw new UnsupportedOperationException(); }
        @Override public long size() { throw new UnsupportedOperationException(); }
        @Override public FileChannel truncate(long n) { throw new UnsupportedOperationException(); }
        @Override public void force(boolean all) { throw new UnsupportedOperationException(); }
        @Override public long transferTo(long at, long n, WritableByteChannel to) { throw new UnsupportedOperationException(); }
        @Override public long transferFrom(ReadableByteChannel from, long at, long n) { throw new UnsupportedOperationException(); }
        @Override public MappedByteBuffer map(MapMode mode, long at, long n) { throw new UnsupportedOperationException(); }
        @Override public FileLock lock(long at, long n, boolean shared) { throw new UnsupportedOperationException(); }
        @Override public FileLock tryLock(long at, long n, boolean shared) { throw new UnsupportedOperationException(); }
        @Override protected void implCloseChannel() { }
    }

    private static FileChannel open(Path p, long size) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(p.toFile(), "rw")) { f.setLength(size); }
        return FileChannel.open(p, StandardOpenOption.READ, StandardOpenOption.WRITE);
    }

    private static void fetch() throws Exception {
        Fetch.pause = 5;
        byte[] file = new byte[120_000];
        new Random(7).nextBytes(file);
        Path p = dir.resolve("part.bin");
        AtomicLong at = new AtomicLong();
        try (Bad s = new Bad(file)) {
            Recipe r = recipe(file, s.link("/go"), s.link("/tiktok.apk"));
            Files.deleteIfExists(p);
            try (FileChannel f = open(p, file.length)) {
                new Fetch(r, f, at::set, () -> true).run();
                is("скачалось через переадресацию", same(file, p) && at.get() == r.need());
                is("лишнее не качали: " + s.sent, s.sent == r.need() && s.asked == 2);
                s.asked = 0;
                new Fetch(r, f, at::set, () -> true).run();
                is("второй раз ничего не качаем", s.asked == 0 && at.get() == r.need());
                // Испорчены два куска: качаются только они.
                f.write(ByteBuffer.wrap(new byte[] {1, 2, 3}), 8000);
                f.write(ByteBuffer.wrap(new byte[] {1, 2, 3}), 90_000);
                s.sent = 0;
                new Fetch(r, f, at::set, () -> true).run();
                is("испорченные куски докачались, только они", same(file, p) && s.sent == 14_000);
            }
            for (int cuts : new int[] {1, 3, 8}) {
                Files.deleteIfExists(p);
                s.cuts = cuts;
                s.sent = 0;
                try (FileChannel f = open(p, file.length)) {
                    new Fetch(r, f, at::set, () -> true).run();
                    is("обрывов " + cuts, same(file, p));
                    is("после обрыва продолжаем, а не начинаем заново: " + s.sent, s.sent < r.need() + cuts * 7000L);
                }
            }
            Files.deleteIfExists(p);
            s.errors = 5;
            try (FileChannel f = open(p, file.length)) {
                new Fetch(r, f, at::set, () -> true).run();
                is("сервер перегружен, потом отпустило", same(file, p));
            }
            s.errors = 1000;
            s.asked = 0;
            Files.deleteIfExists(p);
            try (FileChannel f = open(p, file.length)) { fails("сервер лежит", IOException.class, () -> new Fetch(r, f, at::set, () -> true).run()); }
            is("попыток немного: " + s.asked, s.asked == 9);
            s.code = 404;
            s.asked = 0;
            try (FileChannel f = open(p, file.length)) { fails("файла больше нет", IOException.class, () -> new Fetch(r, f, at::set, () -> true).run()); }
            is("на отказ не настаиваем: " + s.asked, s.asked == 3);
            s.errors = 0;
            s.whole = true;
            is("вместо файла пришла страница: нужен новый установщик", gone(s, r, p, 0));
            s.whole = false;
            s.wrong = true;
            try (FileChannel f = open(p, file.length)) { fails("файл подменён", Fetch.Wrong.class, () -> new Fetch(r, f, at::set, () -> true).run()); }
            is("подменённое не записано", Arrays.equals(Arrays.copyOf(Files.readAllBytes(p), 7000), new byte[7000]));
            s.wrong = false;
            s.size = 999;
            try (FileChannel f = open(p, file.length)) { fails("файл другого размера", Fetch.Wrong.class, () -> new Fetch(r, f, at::set, () -> true).run()); }
            s.size = file.length;
            Files.deleteIfExists(p);
            try (FileChannel f = open(p, file.length)) {
                Fetch[] one = new Fetch[1];
                one[0] = new Fetch(r, f, n -> one[0].stop = n > 20_000, () -> true);
                fails("человек остановил", Fetch.Stopped.class, () -> one[0].run());
                s.sent = 0;
                new Fetch(r, f, at::set, () -> true).run();
                is("после остановки докачали остаток: " + s.sent, same(file, p) && s.sent <= r.need() - 14_000);
            }
            s.asked = 0;
            fails("на телефоне кончилось место", Fetch.Disk.class, () -> new Fetch(r, new Full(), at::set, () -> true).run());
            fails("место кончилось при чтении своего файла", Fetch.Disk.class, () -> new Fetch(r, new Full(), at::set, () -> true).take(new ByteArrayInputStream(file)));
            is("без места не ждём и не качаем снова: " + s.asked, s.asked == 1);
            // На первом адресе файл поменяли, на втором он прежний.
            byte[] fresh = new byte[130_000];
            try (Bad other = new Bad(fresh)) {
                Recipe two = recipe(file, other.link("/tiktok.apk"), s.link("/tiktok.apk"));
                Files.deleteIfExists(p);
                try (FileChannel f = open(p, file.length)) {
                    new Fetch(two, f, at::set, () -> true).run();
                    is("на первом адресе другой файл, взяли второй: " + other.asked, same(file, p) && other.asked == 1);
                }
            }
            Recipe dead = recipe(file, "http://127.0.0.1:1/", s.link("/tiktok.apk"));
            Files.deleteIfExists(p);
            s.asked = 0;
            s.cuts = 2;
            try (FileChannel f = open(p, file.length)) {
                new Fetch(dead, f, at::set, () -> true).run();
                is("первый адрес мёртв, взяли второй и к первому не вернулись: " + s.asked, same(file, p) && s.asked <= 4);
            }
            // Сайт принимает соединение и молчит. Второй ответ нормальный.
            Files.deleteIfExists(p);
            Fetch.patience = 300;
            s.silent = 1;
            long t = System.nanoTime();
            try (FileChannel f = open(p, file.length)) {
                new Fetch(r, f, at::set, () -> true).run();
                is("молчащий сайт не держит: мс " + (System.nanoTime() - t) / 1_000_000, same(file, p) && System.nanoTime() - t < 5_000_000_000L);
            }
            Fetch.patience = 30_000;
            // Интернет пропал дольше, чем терпим неудачи, и вернулся.
            Files.deleteIfExists(p);
            s.errors = 30;
            int[] left = {40};
            try (FileChannel f = open(p, file.length)) {
                Fetch[] one = new Fetch[1];
                boolean[] waited = new boolean[1];
                one[0] = new Fetch(r, f, at::set, () -> {
                    if (one[0].idle) waited[0] = true;
                    if (left[0] > 0) left[0]--;
                    if (left[0] == 0) s.errors = 0;
                    return left[0] == 0;
                });
                one[0].run();
                is("без интернета ждали, а не сдались", same(file, p) && waited[0] && !one[0].idle);
            }
            is("нет файла: нужен новый установщик", gone(s, r, p, 404) && gone(s, r, p, 410) && !gone(s, r, p, 403) && !gone(s, r, p, 451));
            Files.deleteIfExists(p);
            try (FileChannel f = open(p, file.length)) {
                new Fetch(r, f, at::set, () -> true).take(new ByteArrayInputStream(file));
                is("свой файл подошёл", same(file, p) && at.get() == r.need());
                fails("свой файл короче", Fetch.Wrong.class, () -> new Fetch(r, f, at::set, () -> true).take(new ByteArrayInputStream(file, 0, 100_000)));
                byte[] other = file.clone();
                other[100_000]++;
                fails("свой файл другой", Fetch.Wrong.class, () -> new Fetch(r, f, at::set, () -> true).take(new ByteArrayInputStream(other)));
                other[100_000]--;
                other[50_000]++;
                new Fetch(r, f, at::set, () -> true).take(new ByteArrayInputStream(other));
                is("ненужное место не сверяем", same(file, p));
            }
        }
    }

    /** Понял ли установщик по отказу сервера, что файла больше нет. code 0: сервер отвечает 200, но не куском. */
    private static boolean gone(Bad s, Recipe r, Path p, int code) throws IOException {
        s.errors = code == 0 ? 0 : 1000;
        s.code = code;
        Files.deleteIfExists(p);
        try (FileChannel f = open(p, r.whole)) {
            new Fetch(r, f, n -> { }, () -> true).run();
            throw new IllegalStateException("отказа не было");
        } catch (Fetch.Refused e) {
            return e.gone();
        } finally {
            s.errors = 0;
        }
    }

    private static byte[] zip(Map<String, byte[]> files, Set<String> stored) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(b)) {
            for (var e : files.entrySet()) {
                ZipEntry x = new ZipEntry(e.getKey());
                if (stored.contains(e.getKey())) {
                    x.setMethod(ZipEntry.STORED);
                    x.setSize(e.getValue().length);
                    x.setCrc(Zip.crc(e.getValue()) & 0xffffffffL);
                }
                z.putNextEntry(x);
                z.write(e.getValue());
                z.closeEntry();
            }
        }
        return b.toByteArray();
    }

    private static void make() throws Exception {
        Random r = new Random(9);
        Map<String, byte[]> old = new LinkedHashMap<>(), ours = new LinkedHashMap<>(), want = new TreeMap<>();
        for (String n : List.of("AndroidManifest.xml", "classes.dex", "classes2.dex", "res/a.png", "res/пример.txt", "resources.arsc", "lib/arm64-v8a/libx.so", "lib/armeabi-v7a/libx.so",
            "META-INF/MANIFEST.MF", "META-INF/BNDLTOOL.SF", "META-INF/BNDLTOOL.RSA", "META-INF/services/x", "stamp-cert-sha256", "empty")) {
            byte[] d = new byte[n.equals("empty") ? 0 : n.equals("classes.dex") ? 2_500_000 : 1 + r.nextInt(5000)];
            r.nextBytes(d);
            old.put(n, d);
            if (!Make.extra(n)) want.put(n, d);
        }
        byte[] changed = old.get("classes.dex").clone();
        changed[1_000_000]++;
        want.put("classes.dex", changed);
        ours.put("diff/classes.dex", Diff.make(old.get("classes.dex"), changed));
        ours.put("add/classes3.dex", new byte[] {1, 2, 3});
        ours.put("add/lib/arm64-v8a/liby.so", new byte[70_000]);
        want.put("classes3.dex", new byte[] {1, 2, 3});
        want.put("lib/arm64-v8a/liby.so", new byte[70_000]);
        // Оригинал лежит внутри другого файла, как начинка внутри установщика.
        byte[] a = zip(old, Set.of("res/a.png", "resources.arsc", "classes2.dex", "empty")), b = zip(ours, Set.of("diff/classes.dex", "add/classes3.dex"));
        Path both = dir.resolve("both.bin"), out = dir.resolve("made.apk");
        Files.write(both, Seal.join(new byte[333], a, new byte[77], b, new byte[5]));
        byte[] first = null;
        for (String kind : List.of("ec", "rsa")) {
            KeyStore k = KeyStore.getInstance(dir.resolve(kind + ".p12").toFile(), "adskip".toCharArray());
            PrivateKey key = (PrivateKey) k.getKey("k", "adskip".toCharArray());
            X509Certificate card = (X509Certificate) k.getCertificate("k");
            try (FileChannel f = FileChannel.open(both)) {
                Zip whole = new Zip(f, 333, a.length), mod = new Zip(f, 333 + a.length + 77, b.length);
                AtomicLong last = new AtomicLong();
                byte[] digest;
                try (OutputStream o = new BufferedOutputStream(Files.newOutputStream(out))) { digest = Make.run(whole, mod, key, card, first, o, last::set); }
                is(kind + ": отпечаток от ключа не зависит", first == null || Arrays.equals(first, digest));
                first = digest;
                byte[] wrong = digest.clone();
                wrong[0]++;
                fails(kind + ": собралось не то", IOException.class, () -> Make.run(whole, mod, key, card, wrong, OutputStream.nullOutputStream(), n -> { }));
            }
            ApkVerifier.Result v = new ApkVerifier.Builder(out.toFile()).setMinCheckedPlatformVersion(28).build().verify();
            is(kind + ": подпись принята " + v.getErrors() + v.getV2SchemeSigners().stream().map(s -> s.getErrors().toString()).toList(), v.isVerified() && v.isVerifiedUsingV2Scheme());
            is(kind + ": подписал наш ключ", v.getSignerCertificates().equals(List.of(card)));
            Map<String, byte[]> got = new TreeMap<>();
            try (ZipFile z = new ZipFile(out.toFile())) {
                for (var e : Collections.list(z.entries())) got.put(e.getName(), z.getInputStream(e).readAllBytes());
                is(kind + ": код без сжатия", z.getEntry("classes.dex").getMethod() == ZipEntry.STORED && z.getEntry("classes2.dex").getMethod() == ZipEntry.STORED);
            }
            is(kind + ": состав " + got.keySet(), got.keySet().equals(want.keySet()));
            for (String n : want.keySet()) is(kind + ": содержимое " + n, Arrays.equals(want.get(n), got.get(n)));
            // Порча одного байта должна ломать подпись, иначе проверка ничего не значит.
            byte[] bytes = Files.readAllBytes(out);
            bytes[bytes.length / 2] ^= 1;
            Path hurt = dir.resolve("hurt.apk");
            Files.write(hurt, bytes);
            is(kind + ": порча видна", !new ApkVerifier.Builder(hurt.toFile()).setMinCheckedPlatformVersion(28).build().verify().isVerified());
        }
        fails("не APK", IOException.class, () -> { try (FileChannel f = FileChannel.open(both)) { new Zip(f, 0, 300); } });
    }

    /** Хранилище ключей, которое капризничает. */
    public static final class Store extends KeyStoreSpi {
        static java.security.Key key;
        static X509Certificate card;
        /** Сколько раз подряд не отдать ключ и чем ответить вместо него. */
        static int sick;
        static RuntimeException crash;

        @Override
        public java.security.Key engineGetKey(String name, char[] word) throws UnrecoverableKeyException {
            if (sick == 0) return key;
            sick--;
            if (crash != null) throw crash;
            throw new UnrecoverableKeyException("чип не ответил");
        }

        @Override public java.security.cert.Certificate engineGetCertificate(String name) { return card; }
        @Override public void engineLoad(InputStream in, char[] word) { }
        @Override public java.security.cert.Certificate[] engineGetCertificateChain(String name) { throw new UnsupportedOperationException(); }
        @Override public Date engineGetCreationDate(String name) { throw new UnsupportedOperationException(); }
        @Override public void engineSetKeyEntry(String name, java.security.Key k, char[] word, java.security.cert.Certificate[] c) { throw new UnsupportedOperationException(); }
        @Override public void engineSetKeyEntry(String name, byte[] k, java.security.cert.Certificate[] c) { throw new UnsupportedOperationException(); }
        @Override public void engineSetCertificateEntry(String name, java.security.cert.Certificate c) { throw new UnsupportedOperationException(); }
        @Override public void engineDeleteEntry(String name) { throw new UnsupportedOperationException(); }
        @Override public Enumeration<String> engineAliases() { throw new UnsupportedOperationException(); }
        @Override public boolean engineContainsAlias(String name) { throw new UnsupportedOperationException(); }
        @Override public int engineSize() { throw new UnsupportedOperationException(); }
        @Override public boolean engineIsKeyEntry(String name) { throw new UnsupportedOperationException(); }
        @Override public boolean engineIsCertificateEntry(String name) { throw new UnsupportedOperationException(); }
        @Override public String engineGetCertificateAlias(java.security.cert.Certificate c) { throw new UnsupportedOperationException(); }
        @Override public void engineStore(OutputStream out, char[] word) { throw new UnsupportedOperationException(); }
    }

    /** Создание ключа. Как в Android 9–11, первым делом стирает прежний, даже если новый потом не выйдет. */
    public static final class Maker extends KeyPairGeneratorSpi {
        static PrivateKey next;
        static X509Certificate card;
        static boolean broken;

        @Override public void initialize(int size, SecureRandom r) { }
        @Override public void initialize(java.security.spec.AlgorithmParameterSpec s, SecureRandom r) { }

        @Override
        public KeyPair generateKeyPair() {
            Store.key = null;
            Store.card = null;
            if (broken) throw new ProviderException("чип не создал ключ");
            Store.key = next;
            Store.card = card;
            return new KeyPair(card.getPublicKey(), next);
        }
    }

    /** Потерять ключ нельзя: без него мод не обновить, а удалить мод значит потерять вход и черновики. */
    private static void key() throws Exception {
        Provider phone = new Provider("AndroidKeyStore", "1", "хранилище ключей для проверки") { };
        phone.put("KeyStore.AndroidKeyStore", Store.class.getName());
        phone.put("KeyPairGenerator.RSA", Maker.class.getName());
        Security.addProvider(phone);
        KeyStore k = KeyStore.getInstance(dir.resolve("ec.p12").toFile(), "adskip".toCharArray()), fresh = KeyStore.getInstance(dir.resolve("rsa.p12").toFile(), "adskip".toCharArray());
        java.security.Key mine = k.getKey("k", "adskip".toCharArray());
        X509Certificate card = (X509Certificate) k.getCertificate("k");
        Maker.next = (PrivateKey) fresh.getKey("k", "adskip".toCharArray());
        Maker.card = (X509Certificate) fresh.getCertificate("k");
        is("ключа не было, создали", Key.make(false).card.equals(Maker.card) && Key.make(true).card.equals(Maker.card));
        for (boolean needed : new boolean[] {true, false}) for (RuntimeException crash : new RuntimeException[] {null, new ProviderException("служба упала")}) {
            Store.key = mine;
            Store.card = card;
            Store.crash = crash;
            Store.sick = 4;
            is("хранилище ответило не сразу, ключ прежний", Key.make(needed).card.equals(card));
        }
        for (RuntimeException crash : new RuntimeException[] {null, new ProviderException("служба упала")}) {
            Store.crash = crash;
            Store.sick = 1000;
            fails("ключ не читается, а мод стоит", GeneralSecurityException.class, () -> Key.make(true));
            is("прежний ключ цел", Store.key == mine);
        }
        Store.sick = 5;
        is("ключ не читается, мода нет: делаем новый", Key.make(false).card.equals(Maker.card));
        Store.key = null;
        fails("мод стоит, а ключа нет", GeneralSecurityException.class, () -> Key.make(true));
        is("и новый вместо него не появился", Store.key == null);
        Maker.broken = true;
        fails("чип не создаёт ключ", GeneralSecurityException.class, () -> Key.make(false));
    }
}
