package ai.onnxruntime;

import java.nio.ByteBuffer;

/** Замены библиотеки сетей: открываются и закрываются, но ничего не считают. */
public class OrtEnvironment {
    private static final OrtEnvironment ONE = new OrtEnvironment();

    public static OrtEnvironment getEnvironment() {
        return ONE;
    }

    public void setTelemetry(boolean on) {}

    public OrtSession createSession(ByteBuffer model, OrtSession.SessionOptions options) throws OrtException {
        return new OrtSession();
    }
}
