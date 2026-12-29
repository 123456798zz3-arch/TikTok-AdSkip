package app.adskip.setup;

import com.android.apksig.ApkVerifier;
import java.io.File;
import java.security.cert.X509Certificate;
import java.util.List;

/** Настоящий ли TikTok целиком: подпись верна и та же, что у его частей. Пути в ADSKIP_WHOLE и ADSKIP_APKS. */
public final class Official {
    public static void main(String[] a) throws Exception {
        File whole = new File(System.getenv("ADSKIP_WHOLE")), part = new File(System.getenv("ADSKIP_APKS"), "base.apk");
        List<X509Certificate> x = signers(whole), y = signers(part);
        if (!x.equals(y)) throw new IllegalStateException("TikTok целиком подписан не тем, кем его части");
        System.out.println("TikTok целиком настоящий: " + x.get(0).getSubjectX500Principal());
    }

    private static List<X509Certificate> signers(File f) throws Exception {
        ApkVerifier.Result r = new ApkVerifier.Builder(f).setMinCheckedPlatformVersion(28).build().verify();
        if (!r.isVerified() || r.getSignerCertificates().size() != 1) throw new IllegalStateException("подпись не сошлась: " + f.getName() + " " + r.getErrors());
        return r.getSignerCertificates();
    }
}
