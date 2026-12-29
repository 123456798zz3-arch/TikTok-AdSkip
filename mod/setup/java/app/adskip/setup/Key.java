package app.adskip.setup;

import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Log;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.UnrecoverableKeyException;
import java.security.cert.X509Certificate;
import javax.security.auth.x500.X500Principal;

/**
 * Ключ этого телефона: им подписан мод, поэтому обновить его поверх сможет только этот установщик. Ключ лежит в хранилище Android,
 * наружу не выдаётся и пропадает вместе с установщиком.
 */
final class Key {
    private static final String STORE = "AndroidKeyStore", NAME = "mod";
    final PrivateKey secret;
    final X509Certificate card;

    private Key(PrivateKey secret, X509Certificate card) {
        this.secret = secret;
        this.card = card;
    }

    /** null: ключа ещё нет, с этого телефона мод не ставили. */
    private static Key find() throws GeneralSecurityException, IOException {
        try {
            KeyStore s = KeyStore.getInstance(STORE);
            s.load(null);
            PrivateKey k = (PrivateKey) s.getKey(NAME, null);
            if (k == null) return null;
            X509Certificate c = (X509Certificate) s.getCertificate(NAME);
            if (c == null) throw new UnrecoverableKeyException("телефон не отдал сертификат ключа");
            return new Key(k, c);
        } catch (RuntimeException e) {
            throw new GeneralSecurityException("хранилище ключей не ответило", e);
        }
    }

    /**
     * Прежний ключ, а если его не было, новый. Защищённый чип телефона иногда не отвечает, и это проходит само, поэтому ждём до восьми
     * секунд. needed: на телефоне стоит мод с прежним ключом. Тогда ключ не заменяем вовсе: с другим мод уже не обновить.
     */
    static Key make(boolean needed) throws GeneralSecurityException, IOException {
        for (int i = 0; ; i++) try {
            Key old = find();
            if (old != null) return old;
            if (needed) throw new UnrecoverableKeyException("телефон не нашёл ключ");
            break;
        } catch (GeneralSecurityException e) {
            Log.w(Install.TAG, "прежний ключ не читается", e);
            if (i < 4) SystemClock.sleep(500L << i);
            else if (needed) throw e;
            else break;
        }
        // RSA, а не более короткий EC: таким же ключом подписан сам TikTok и те сборки мода, которые уже проверены на телефонах.
        KeyPairGenerator g = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, STORE);
        g.initialize(new KeyGenParameterSpec.Builder(NAME, KeyProperties.PURPOSE_SIGN).setKeySize(2048).setDigests(KeyProperties.DIGEST_SHA256)
            .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1).setCertificateSubject(new X500Principal("CN=TikTok AdSkip")).build());
        try {
            g.generateKeyPair();
        } catch (RuntimeException e) {
            throw new GeneralSecurityException("телефон не создал ключ", e);
        }
        Key k = find();
        if (k == null) throw new GeneralSecurityException("телефон не сохранил ключ");
        return k;
    }
}
