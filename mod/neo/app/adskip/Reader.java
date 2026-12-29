package app.adskip;

import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtLoggingLevel;
import ai.onnxruntime.OrtSession;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.PriorityBlockingQueue;

/** Потоки чтения текста. Кадры не покидают телефон и нигде не сохраняются. */
final class Reader {
    /** Сети и буквы лежат внутри приложения. */
    interface Files {
        ByteBuffer model(String name) throws java.io.IOException;

        String[] letters() throws java.io.IOException;
    }

    /** Просьба прочитать кадр. Ответ приходит в поле lines, пустой список значит «текста нет». */
    static final class Task implements Comparable<Task> {
        private Frames.Picture shot;
        final int clip;
        /** Меняется, только пока просьбы нет в очереди. */
        private long order;
        private List<Bounds.Line> lines;
        private boolean done;

        Task(Frames.Picture shot, int clip, long order) {
            this.shot = shot;
            this.clip = clip;
            this.order = order;
        }

        @Override
        public int compareTo(Task other) {
            return Long.compare(order, other.order);
        }

        private synchronized void finish(List<Bounds.Line> result) {
            lines = result;
            // Прочитанный кадр больше не нужен, а занимает он почти мегабайт.
            if (result != null) shot = null;
            done = true;
            notifyAll();
        }

        /** Ждёт ответа не дольше ms. false: ещё не готово. */
        synchronized boolean await(long ms) throws InterruptedException {
            if (!done) wait(ms);
            return done;
        }

        /** Кадр, который прочитать не удалось. */
        synchronized Frames.Picture shot() {
            return shot;
        }

        /** null: прочитать не удалось. */
        synchronized List<Bounds.Line> lines() {
            return lines;
        }
    }

    private final Files files;
    private final int size;
    private final PriorityBlockingQueue<Task> tasks = new PriorityBlockingQueue<>();
    private final List<Thread> threads = new ArrayList<>();
    private OrtSession find, read;
    private int alive;
    private boolean closing;
    long spent, frames;

    Reader(Files files, int size) {
        this.files = files;
        this.size = size;
    }

    /** Открывает сети. Вызывать не из главного потока: библиотека занимает 28 МБ. */
    synchronized void open() throws OrtException, java.io.IOException, InterruptedException {
        while (closing) wait();
        if (find != null) return;
        OrtEnvironment env = OrtEnvironment.getEnvironment();
        env.setTelemetry(false);
        String[] letters = files.letters();
        try (OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(1);
            options.setInterOpNumThreads(1);
            options.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_ERROR);
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT);
            // Запас памяти ускорил бы чтение, но держал бы лишние 80 МБ.
            options.setCPUArenaAllocator(false);
            OrtSession one = env.createSession(files.model("find.onnx"), options), two = null;
            try {
                two = env.createSession(files.model("read.onnx"), options);
                start(env, one, two, letters);
            } finally {
                // Памяти могло хватить только на половину. Полуоткрытые сети хуже закрытых: страниц ждали бы вечно.
                if (alive == 0) {
                    find = read = null;
                    if (two != null) two.close();
                    one.close();
                }
            }
        }
    }

    /** Хватит и одного потока, если на второй не нашлось памяти. */
    private void start(OrtEnvironment env, OrtSession one, OrtSession two, String[] letters) {
        find = one;
        read = two;
        TextReader.Known known = new TextReader.Known();
        for (int i = 0; i < size; i++) try {
            TextReader reader = new TextReader(env, one, two, letters, known);
            Thread t = new Thread(() -> work(reader), "adskip-read-" + i);
            t.start();
            threads.add(t);
            alive++;
        } catch (OutOfMemoryError e) {
            if (alive == 0) throw e;
            Log.error("второй поток чтения", e);
        }
    }

    synchronized boolean opened() {
        return find != null && !closing;
    }

    void add(Task task) {
        tasks.add(task);
    }

    /** Ставит кадр впереди тех, у кого номер больше. */
    void first(Task task, long order) {
        if (!tasks.remove(task)) return;
        task.order = order;
        tasks.add(task);
    }

    /** Забывает неначатые просьбы ролика. */
    void forget(int clip) {
        for (Task t : tasks) if (t.clip == clip && tasks.remove(t)) t.finish(null);
    }

    /** Отпускает память. Начатый кадр дочитывается, остальные получают ответ «не удалось». */
    synchronized void close() {
        if (find == null || closing) return;
        closing = true;
        for (Thread t : threads) t.interrupt();
        threads.clear();
    }

    private void work(TextReader reader) {
        Log.background();
        byte[] rgba = null;
        while (true) {
            Task task;
            try {
                task = tasks.take();
            } catch (InterruptedException e) {
                break;
            }
            List<Bounds.Line> out = null;
            try {
                long since = System.nanoTime();
                Frames.Picture shot = task.shot();
                rgba = shot.rgba(rgba);
                out = new ArrayList<>();
                for (TextReader.Line l : reader.scan(rgba, 0, shot.width(), shot.height(), task.clip))
                    out.add(new Bounds.Line(l.text, l.x0, l.y0, l.x1, l.y1));
                synchronized (this) {
                    spent += System.nanoTime() - since;
                    frames++;
                }
            } catch (OrtException | RuntimeException | OutOfMemoryError e) {
                out = null;
                Log.error("чтение кадра", e);
            }
            task.finish(out);
            if (Thread.interrupted()) break;
        }
        last();
    }

    /** Последний поток закрывает сети: раньше этого сделать нельзя, кадр может ещё читаться. */
    private synchronized void last() {
        if (--alive > 0) return;
        for (Task t; (t = tasks.poll()) != null; ) t.finish(null);
        try {
            find.close();
            read.close();
        } catch (OrtException e) {
            Log.error("закрытие сетей", e);
        }
        find = read = null;
        closing = false;
        notifyAll();
    }
}
