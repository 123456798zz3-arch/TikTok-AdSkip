package ai.onnxruntime;

public class OrtSession implements AutoCloseable {
    private boolean closed;

    @Override
    public void close() throws OrtException {
        if (closed) throw new IllegalStateException("сеть закрыта дважды");
        closed = true;
    }

    public static class SessionOptions implements AutoCloseable {
        public enum OptLevel { ALL_OPT }

        public void setIntraOpNumThreads(int n) {}

        public void setInterOpNumThreads(int n) {}

        public void setSessionLogLevel(OrtLoggingLevel level) {}

        public void setOptimizationLevel(OptLevel level) {}

        public void setCPUArenaAllocator(boolean on) {}

        @Override
        public void close() {}
    }
}
