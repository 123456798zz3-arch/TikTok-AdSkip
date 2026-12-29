package app.adskip.setup;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

/**
 * Начинка установщика: Goods ПАКЕТ ПАПКА_ИТОГА. Пишет туда mod.zip (разница и наши файлы), recipe.txt (что скачать и что должно получиться)
 * и mod.apk: тот же мод, подписанный ключом проекта, чтобы проверить его на телефоне. Новый манифест, а для пробы и таблица ресурсов с другим
 * именем приложения уже лежат там же, их делает rename.py.
 * Пути с русскими буквами приходят переменными окружения: ADSKIP_WHOLE это TikTok целиком, ADSKIP_APKS его части, ADSKIP_KEYSTORE ключ проекта.
 */
public final class Goods {
    private static final int CHUNK = 1 << 20;

    public static void main(String[] a) throws Exception {
        Path out = Path.of(a[1]), fresh = Path.of("mod/new"), parts = Path.of(System.getenv("ADSKIP_APKS"));
        List<String> source = Files.readAllLines(Path.of("mod/setup/source.txt"));
        String build = source.stream().filter(l -> l.startsWith("build ")).findFirst().orElseThrow().substring(6);
        try (FileChannel file = FileChannel.open(Path.of(System.getenv("ADSKIP_WHOLE")))) {
            Zip whole = new Zip(file, 0, file.size());
            // Что меняем и что добавляем: имя в моде → как получить содержимое.
            Map<String, Callable<byte[]>> diff = new TreeMap<>(), add = new TreeMap<>();
            List<Path> files;
            try (var walk = Files.walk(fresh)) { files = walk.filter(Files::isRegularFile).sorted().toList(); }
            Map<String, Zip> opened = new HashMap<>();
            for (Path f : files) {
                Path inside = fresh.relativize(f);
                String part = inside.getName(0).toString(), name = inside.subpath(1, inside.getNameCount()).toString().replace('\\', '/');
                Zip was = opened.get(part);
                if (was == null) opened.put(part, was = new Zip(FileChannel.open(parts.resolve(part + ".apk")), 0, Files.size(parts.resolve(part + ".apk"))));
                Zip.Entry old = was.find(name);
                if (old == null) add.put(name, () -> Files.readAllBytes(f));
                else {
                    // Тот же самый файл в целом TikTok называется иначе, находим его по содержимому.
                    Zip.Entry same = whole.entries.stream().filter(e -> e.crc == old.crc && e.size == old.size && Make.code(e.name)).findFirst()
                        .orElseThrow(() -> new IllegalStateException("в целом TikTok нет файла " + part + " " + name));
                    byte[] before = whole.unpack(same);
                    diff.put(same.name, () -> Diff.make(before, Files.readAllBytes(f)));
                }
            }
            long codes = whole.entries.stream().filter(e -> Make.code(e.name)).count();
            List<String> own = add.keySet().stream().filter(Make::code).toList();
            if (own.size() != 1) throw new IllegalStateException("наш файл кода должен быть один: " + own);
            add.put("classes" + (codes + 1) + ".dex", add.remove(own.get(0)));
            add.put("assets/adskip/build.txt", () -> build.getBytes(StandardCharsets.US_ASCII));
            for (String n : add.keySet()) if (whole.find(n) != null) throw new IllegalStateException("в TikTok уже есть " + n);
            byte[] manifest = whole.unpack(whole.find("AndroidManifest.xml"));
            diff.put("AndroidManifest.xml", () -> Diff.make(manifest, Files.readAllBytes(out.resolve("AndroidManifest.new"))));
            Path table = out.resolve("resources.new");
            if (Files.exists(table)) {
                byte[] was = whole.unpack(whole.find("resources.arsc"));
                diff.put("resources.arsc", () -> Diff.make(was, Files.readAllBytes(table)));
            }
            pack(out.resolve("mod.zip"), diff, add);

            StringBuilder recipe = new StringBuilder("target " + a[0] + "\n");
            for (String l : source) recipe.append(l).append('\n');
            recipe.append("whole ").append(file.size()).append('\n');
            chunks(whole, file, recipe);
            Path text = out.resolve("recipe.txt");
            Files.writeString(text, recipe);
            Recipe r;
            try (InputStream in = Files.newInputStream(text)) { r = Recipe.read(in); }
            // Собираем мод тем же кодом, что и телефон. Его отпечаток идёт в рецепт, и телефон обязан получить такой же.
            KeyStore keys = KeyStore.getInstance(new File(System.getenv("ADSKIP_KEYSTORE")), System.getenv("ADSKIP_KEY_PASSWORD").toCharArray());
            String alias = keys.aliases().nextElement();
            byte[] digest;
            long libs = 0;
            try (FileChannel mod = FileChannel.open(out.resolve("mod.zip")); OutputStream to = new BufferedOutputStream(Files.newOutputStream(out.resolve("mod.apk")), 1 << 20)) {
                digest = Make.run(whole, new Zip(mod, 0, mod.size()), (PrivateKey) keys.getKey(alias, System.getenv("ADSKIP_KEY_PASSWORD").toCharArray()),
                    (X509Certificate) keys.getCertificate(alias), null, to, n -> { });
            }
            try (FileChannel made = FileChannel.open(out.resolve("mod.apk"))) {
                for (Zip.Entry e : new Zip(made, 0, made.size()).entries) if (e.name.startsWith("lib/")) libs += e.size;
            }
            recipe.append("size ").append(Files.size(out.resolve("mod.apk"))).append("\nlibs ").append(libs).append("\ndigest ").append(Recipe.hex(digest)).append('\n');
            Files.writeString(text, recipe);
            System.out.printf("разниц %d, своих файлов %d, начинка %.1f МБ, докачивать %.1f МБ, готовый мод %.1f МБ%n", diff.size(), add.size(),
                Files.size(out.resolve("mod.zip")) / 1e6, r.need() / 1e6, Files.size(out.resolve("mod.apk")) / 1e6);
        }
    }

    /** Библиотеки сжаты, их Android всё равно распаковывает. Остальное как есть: разница уже сжата, а модели и код читаются прямо из APK. */
    private static void pack(Path to, Map<String, Callable<byte[]>> diff, Map<String, Callable<byte[]>> add) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        Map<String, Future<byte[]>> all = new LinkedHashMap<>();
        diff.forEach((n, c) -> all.put(Make.DIFF + n, pool.submit(c)));
        add.forEach((n, c) -> all.put(Make.ADD + n, pool.submit(c)));
        pool.shutdown();
        try (ZipOutputStream z = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(to)))) {
            z.setLevel(9);
            for (var e : all.entrySet()) {
                byte[] data = e.getValue().get();
                ZipEntry x = new ZipEntry(e.getKey());
                x.setTimeLocal(LocalDateTime.of(1980, 1, 1, 0, 0));
                if (!e.getKey().endsWith(".so")) {
                    x.setMethod(ZipEntry.STORED);
                    x.setSize(data.length);
                    x.setCrc(Zip.crc(data) & 0xffffffffL);
                }
                z.putNextEntry(x);
                z.write(data);
                z.closeEntry();
            }
        }
    }

    /** Какие куски файла нужны и какой у каждого отпечаток. Ненужное пропускаем, если его не меньше куска. */
    private static void chunks(Zip whole, FileChannel file, StringBuilder recipe) throws Exception {
        List<Zip.Entry> order = new ArrayList<>(whole.entries);
        order.sort(Comparator.comparingLong(e -> e.header));
        List<long[]> need = new ArrayList<>();
        long from = 0;
        for (int i = 0; i < order.size(); i++) {
            if (!Make.extra(order.get(i).name)) continue;
            int j = i;
            while (j < order.size() && Make.extra(order.get(j).name)) j++;
            long at = order.get(i).header, next = j < order.size() ? order.get(j).header : at;
            if (next - at >= CHUNK) {
                if (at > from) need.add(new long[] {from, at});
                from = next;
            }
            i = j;
        }
        need.add(new long[] {from, file.size()});
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        for (long[] n : need) for (long at = n[0]; at < n[1]; at += CHUNK) {
            java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate((int) Math.min(CHUNK, n[1] - at));
            for (long p = at; b.hasRemaining(); ) p += file.read(b, p);
            recipe.append("chunk ").append(at).append(' ').append(b.capacity()).append(' ').append(Recipe.hex(sha.digest(b.array()))).append('\n');
        }
    }
}
