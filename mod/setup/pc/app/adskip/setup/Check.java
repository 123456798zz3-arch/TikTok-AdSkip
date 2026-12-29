package app.adskip.setup;

import java.io.BufferedOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;

/**
 * Собирает мод на компьютере тем же кодом, который работает в телефоне: Check ПАПКА. Там лежат tiktok.apk, mod.zip и recipe.txt из выложенного
 * установщика и одноразовый ключ check.p12, пароль от него в ADSKIP_KEY_PASSWORD. Кладёт туда же mod.apk. Если отпечаток мода вышел не таким, как
 * записано в recipe.txt, останавливается, как и телефон. Зовёт её mod/check.py.
 */
public final class Check {
    public static void main(String[] a) throws Exception {
        Path dir = Path.of(a[0]);
        Recipe recipe;
        try (InputStream in = Files.newInputStream(dir.resolve("recipe.txt"))) { recipe = Recipe.read(in); }
        char[] password = System.getenv("ADSKIP_KEY_PASSWORD").toCharArray();
        KeyStore keys = KeyStore.getInstance(dir.resolve("check.p12").toFile(), password);
        String alias = keys.aliases().nextElement();
        try (FileChannel tiktok = FileChannel.open(dir.resolve("tiktok.apk")); FileChannel mod = FileChannel.open(dir.resolve("mod.zip"));
             OutputStream to = new BufferedOutputStream(Files.newOutputStream(dir.resolve("mod.apk")), 1 << 20)) {
            byte[] digest = Make.run(new Zip(tiktok, 0, tiktok.size()), new Zip(mod, 0, mod.size()), (PrivateKey) keys.getKey(alias, password),
                (X509Certificate) keys.getCertificate(alias), recipe.digest, to, n -> { });
            System.out.println(Recipe.hex(digest));
        }
    }
}
