package android.os;

/** Выполняет сразу, очереди нет. */
public class Handler {
    public Handler(Looper looper) {}

    public boolean post(Runnable what) {
        what.run();
        return true;
    }
}
