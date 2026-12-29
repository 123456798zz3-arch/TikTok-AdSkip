package android.os;
/** Главный поток телефона: один на всех, задания идут по порядку. */
public class Handler {
    public static final java.util.concurrent.ScheduledExecutorService MAIN = java.util.concurrent.Executors.newSingleThreadScheduledExecutor(r -> { Thread t = new Thread(r, "main"); t.setDaemon(true); return t; });
    public Handler(Looper l) {}
    public final boolean post(Runnable r) { MAIN.execute(r); return true; }
}
