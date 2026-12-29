package android.security.keystore;

import java.security.spec.AlgorithmParameterSpec;
import javax.security.auth.x500.X500Principal;

/** Условия для нового ключа. Подставное хранилище на них не смотрит. */
public final class KeyGenParameterSpec implements AlgorithmParameterSpec {
    public static final class Builder {
        public Builder(String name, int purposes) {}

        public Builder setKeySize(int bits) {
            return this;
        }

        public Builder setSignaturePaddings(String... names) {
            return this;
        }

        public Builder setDigests(String... names) {
            return this;
        }

        public Builder setCertificateSubject(X500Principal who) {
            return this;
        }

        public KeyGenParameterSpec build() {
            return new KeyGenParameterSpec();
        }
    }
}
