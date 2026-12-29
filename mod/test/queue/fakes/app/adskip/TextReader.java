package app.adskip;

import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtException;
import ai.onnxruntime.OrtSession;
import java.util.ArrayList;
import java.util.List;

/** Поддельное чтение: страница пустая, но время уходит. */
final class TextReader {
    static final class Known {}

    static final class Line {
        String text = "";
        float x0, y0, x1, y1;
    }

    static volatile int takes = 5;
    static volatile RuntimeException fail;

    TextReader(OrtEnvironment e, OrtSession find, OrtSession read, String[] letters, Known known) {}

    List<Line> scan(byte[] rgba, int offset, int width, int height, int clip) throws OrtException {
        try {
            Thread.sleep(takes);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (fail != null) throw fail;
        return new ArrayList<>();
    }
}
