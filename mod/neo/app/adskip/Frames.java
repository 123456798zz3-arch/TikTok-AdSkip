package app.adskip;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.YuvImage;
import android.media.Image;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaDataSource;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.os.Build;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * Кадры файла по порядку, без показа на экране. Свой декодер, плеер TikTok не участвует.
 * Один экземпляр работает в одном потоке. next только переходит к кадру, картинку забирает load.
 */
final class Frames implements Closeable {
    private static final long WAIT = 10_000, STUCK = 4_000_000_000L;
    /** Самый большой кадр, который берёт TextReader. */
    static final int WIDEST = 1280, HIGHEST = 2048;

    private final MediaExtractor file = new MediaExtractor();
    private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    private final Tiny tiny = new Tiny();
    private MediaCodec codec;
    private boolean fed, ended;
    private byte[] joined = new byte[0];
    private final ByteArrayOutputStream jpeg = new ByteArrayOutputStream(1 << 17);
    private int held = -1;
    private double from = -1;
    private byte[] luma = new byte[0], blue = new byte[0], red = new byte[0], row = new byte[0];
    private int blueStep;
    /** Секунда текущего кадра. */
    double at = -1;
    double duration;
    /** Время первого кадра, если файл начинается не с нуля. В плеере этот кадр стоит на нуле. */
    private double start;
    int width, height;
    String name = "";

    /** Этот файл телефон не покажет никогда, пробовать снова незачем. */
    static final class Unfit extends IOException {
        Unfit(String why) {
            super(why);
        }
    }

    /** Скачанный ролик целиком в памяти: на диск ничего не пишем. */
    static final class Bytes extends MediaDataSource {
        private final byte[] data;

        Bytes(byte[] data) {
            this.data = data;
        }

        @Override
        public int readAt(long at, byte[] to, int offset, int size) {
            if (at >= data.length) return -1;
            int n = (int) Math.min(size, data.length - at);
            System.arraycopy(data, (int) at, to, offset, n);
            return n;
        }

        @Override
        public long getSize() {
            return data.length;
        }

        @Override
        public void close() {
        }
    }

    Frames(byte[] data, boolean hardware) throws IOException {
        try {
            file.setDataSource(new Bytes(data));
            open(hardware);
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            close();
            throw e;
        }
    }

    private void open(boolean hardware) throws IOException {
        MediaFormat format = null;
        int track = 0;
        for (int i = 0; i < file.getTrackCount() && format == null; i++) {
            MediaFormat f = file.getTrackFormat(i);
            String type = f.getString(MediaFormat.KEY_MIME);
            if (type != null && type.startsWith("video/")) {
                format = f;
                track = i;
                file.selectTrack(i);
            }
        }
        if (format == null) throw new Unfit("нет видео в файле");
        if (format.containsKey(MediaFormat.KEY_ROTATION) && format.getInteger(MediaFormat.KEY_ROTATION) != 0)
            throw new Unfit("повёрнутое видео");
        duration = format.containsKey(MediaFormat.KEY_DURATION) ? format.getLong(MediaFormat.KEY_DURATION) / 1e6 : 0;
        double begin = file.getSampleTime() / 1e6;
        // Большой сдвиг значит другое: сначала звук, картинка позже. Его не трогаем.
        if (begin > 0 && begin < .2) start = begin;
        width = format.getInteger(MediaFormat.KEY_WIDTH);
        height = format.getInteger(MediaFormat.KEY_HEIGHT);
        String type = format.getString(MediaFormat.KEY_MIME);
        name = pick(type, format, hardware);
        for (int step = 0; ; step++) {
            format = file.getTrackFormat(track);
            if (Build.VERSION.SDK_INT >= 29) format.removeKey(MediaFormat.KEY_LEVEL);
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible);
            // Плеер важнее: телефон отдаёт нам видеоблок, только когда он свободен.
            if (step < 2) format.setInteger(MediaFormat.KEY_PRIORITY, 1);
            // Без этого видеоблок работает со скоростью показа, а нам нужно быстрее.
            if (step < 1) format.setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE);
            codec = MediaCodec.createByCodecName(name);
            try {
                codec.configure(format, null, null, 0);
                codec.start();
                return;
            } catch (IllegalArgumentException | IllegalStateException e) {
                // Не все декодеры принимают пожелания о скорости. Пробуем без них.
                codec.release();
                codec = null;
                if (step == 2) throw e;
            }
        }
    }

    /** Приметы формата для журнала. */
    private static String about(MediaFormat f) {
        StringBuilder out = new StringBuilder();
        for (String k : new String[]{MediaFormat.KEY_WIDTH, MediaFormat.KEY_HEIGHT, MediaFormat.KEY_PROFILE, MediaFormat.KEY_LEVEL,
            MediaFormat.KEY_FRAME_RATE, MediaFormat.KEY_COLOR_TRANSFER})
            if (f.containsKey(k)) out.append(' ').append(k).append(' ').append(f.getValueTypeForKey(k) == MediaFormat.TYPE_FLOAT ? f.getFloat(k) : f.getInteger(k));
        return out.toString();
    }

    private static String pick(String type, MediaFormat format, boolean hardware) throws IOException {
        // Уровень в файлах TikTok бывает завышен: обычный 720p объявлен как 6.2. Сверяем только размер.
        MediaFormat size = MediaFormat.createVideoFormat(type, format.getInteger(MediaFormat.KEY_WIDTH), format.getInteger(MediaFormat.KEY_HEIGHT));
        String spare = null;
        for (MediaCodecInfo c : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (c.isEncoder()) continue;
            for (String t : c.getSupportedTypes()) {
                if (!t.equalsIgnoreCase(type) || !c.getCapabilitiesForType(t).isFormatSupported(size)) continue;
                String n = c.getName().toLowerCase(java.util.Locale.ROOT);
                boolean soft = n.startsWith("c2.android.") || n.startsWith("omx.google.");
                if (soft != hardware) return c.getName();
                if (spare == null) spare = c.getName();
            }
        }
        if (spare == null) throw new Unfit("телефон не читает " + type + about(format));
        return spare;
    }

    /** Следующий кадр. false, когда ролик закончился. */
    boolean next() throws IOException {
        long since = System.nanoTime();
        letGo();
        while (!ended) {
            if (!fed) {
                int in = codec.dequeueInputBuffer(0);
                if (in >= 0) {
                    ByteBuffer to = codec.getInputBuffer(in);
                    int size = to == null ? -1 : file.readSampleData(to, 0);
                    if (size < 0) {
                        codec.queueInputBuffer(in, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                        fed = true;
                    } else {
                        codec.queueInputBuffer(in, 0, size, file.getSampleTime(), 0);
                        file.advance();
                    }
                }
            }
            int out = codec.dequeueOutputBuffer(info, fed ? WAIT : 2_000);
            if (out < 0) {
                if (System.nanoTime() - since > STUCK) throw new IOException("декодер не отвечает");
                continue;
            }
            // Кадр вышел, значит декодер жив. До нужной секунды таких может быть несколько сотен.
            since = System.nanoTime();
            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) ended = true;
            at = info.presentationTimeUs / 1e6 - start;
            if (info.size == 0 || at < from) {
                codec.releaseOutputBuffer(out, false);
                continue;
            }
            held = out;
            return true;
        }
        return false;
    }

    private void letGo() {
        if (held >= 0) codec.releaseOutputBuffer(held, false);
        held = -1;
    }

    /** Уменьшенная картинка текущего кадра. full: забрать и весь кадр, после этого работают shot и packed. */
    int[] load(boolean full) throws IOException {
        try (Image image = codec.getOutputImage(held)) {
            if (image == null) throw new IOException("кадр без картинки");
            if (full) copy(image);
            Rect box = image.getCropRect();
            Image.Plane[] p = image.getPlanes();
            return tiny.make(p[0].getBuffer(), p[0].getRowStride(), p[0].getPixelStride(), p[1].getBuffer(), p[2].getBuffer(),
                p[1].getRowStride(), p[1].getPixelStride(), box.left, box.top, box.width(), box.height());
        }
    }

    /** Следующий вызов next вернёт первый кадр не раньше секунды t. */
    void seek(double t) {
        letGo();
        from = Math.max(0, t);
        long now = file.getSampleTime();
        long to = (long) ((from + start) * 1e6);
        file.seekTo(to, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        // Если нужный кадр впереди и опорных между ними нет, читаем дальше без сброса.
        if (!fed && !ended && at >= 0 && at < from && now >= 0 && file.getSampleTime() <= (at + start) * 1e6) {
            file.seekTo(now, MediaExtractor.SEEK_TO_CLOSEST_SYNC);
            if (file.getSampleTime() == now) return;
            file.seekTo(to, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);
        }
        codec.flush();
        fed = ended = false;
    }

    private void copy(Image image) {
        Rect box = image.getCropRect();
        // Слишком большой кадр чтение не принимает. Берём каждую вторую точку, буквы там всё равно крупные.
        int thin = box.width() > WIDEST || box.height() > HIGHEST ? 2 : 1;
        width = box.width() / thin;
        height = box.height() / thin;
        Image.Plane[] p = image.getPlanes();
        int n = width * height, cw = (width + 1) / 2, ch = (height + 1) / 2;
        if (luma.length != n) luma = new byte[n];
        plane(p[0], box.left, box.top, width, height, thin, luma);
        if (blue.length != cw * ch) {
            blue = new byte[cw * ch];
            red = new byte[cw * ch];
        }
        blueStep = cw;
        plane(p[1], box.left / 2, box.top / 2, cw, ch, thin, blue);
        plane(p[2], box.left / 2, box.top / 2, cw, ch, thin, red);
    }

    private void plane(Image.Plane p, int left, int top, int w, int h, int thin, byte[] to) {
        ByteBuffer from = p.getBuffer();
        int stride = p.getRowStride(), step = p.getPixelStride() * thin;
        if (row.length < w * step) row = new byte[w * step];
        for (int y = 0; y < h; y++) {
            from.position((top + y * thin) * stride + left * p.getPixelStride());
            if (step == 1) from.get(to, y * w, w);
            else {
                from.get(row, 0, Math.min(from.remaining(), (w - 1) * step + 1));
                for (int x = 0, k = y * w; x < w; x++) to[k + x] = row[x * step];
            }
        }
    }

    private static int clip(int v) {
        return v < 0 ? 0 : v > 255 ? 255 : v;
    }

    /** Кадр для чтения текста. */
    interface Picture {
        int width();

        int height();

        /** Точки по порядку: красный, зелёный, синий, непрозрачность. Массив to берётся повторно, если подходит. */
        byte[] rgba(byte[] to);
    }

    /** Сжатый кадр: занимает в десять раз меньше. Нужен, если читать его, скорее всего, не придётся. */
    static final class Packed implements Picture {
        private final int width, height;
        private final byte[] jpeg;

        private Packed(int width, int height, byte[] jpeg) {
            this.width = width;
            this.height = height;
            this.jpeg = jpeg;
        }

        @Override
        public int width() {
            return width;
        }

        @Override
        public int height() {
            return height;
        }

        @Override
        public byte[] rgba(byte[] to) {
            Bitmap image = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
            if (image == null) throw new IllegalStateException("сжатый кадр не открылся");
            byte[] out = to != null && to.length == width * height * 4 ? to : new byte[width * height * 4];
            image.copyPixelsToBuffer(ByteBuffer.wrap(out));
            image.recycle();
            return out;
        }
    }

    /** Копия текущего кадра. Её можно отдать другому потоку. */
    static final class Shot implements Picture {
        private final int width, height;
        private final byte[] luma, blue, red;

        private Shot(Frames f) {
            width = f.width;
            height = f.height;
            luma = f.luma.clone();
            blue = f.blue.clone();
            red = f.red.clone();
        }

        @Override
        public int width() {
            return width;
        }

        @Override
        public int height() {
            return height;
        }

        @Override
        public byte[] rgba(byte[] to) {
            return paint(to, width, height, luma, blue, red);
        }

    }

    Shot shot() {
        return new Shot(this);
    }

    /** То же, но сжато. */
    Picture packed() {
        // Нечётный размер это сжатие не поддерживает. Такой кадр остаётся как есть.
        if ((width | height) % 2 != 0) return shot();
        int n = width * height;
        if (joined.length != n + 2 * blue.length) joined = new byte[n + 2 * blue.length];
        System.arraycopy(luma, 0, joined, 0, n);
        for (int i = 0, o = n; i < blue.length; i++) {
            joined[o++] = red[i];
            joined[o++] = blue[i];
        }
        jpeg.reset();
        YuvImage image = new YuvImage(joined, ImageFormat.NV21, width, height, new int[]{width, blueStep * 2});
        if (!image.compressToJpeg(new Rect(0, 0, width, height), 90, jpeg)) return shot();
        return new Packed(width, height, jpeg.toByteArray());
    }

    private static byte[] paint(byte[] to, int width, int height, byte[] luma, byte[] blue, byte[] red) {
        int size = width * height * 4, step = (width + 1) / 2;
        byte[] out = to != null && to.length == size ? to : new byte[size];
        for (int y = 0, o = 0; y < height; y++) {
            int k = y * width, c = y / 2 * step;
            for (int x = 0; x < width; x++, o += 4) {
                int l = 298 * ((luma[k + x] & 255) - 16) + 128, b = (blue[c + x / 2] & 255) - 128, r = (red[c + x / 2] & 255) - 128;
                out[o] = (byte) clip(l + 459 * r >> 8);
                out[o + 1] = (byte) clip(l - 55 * b - 136 * r >> 8);
                out[o + 2] = (byte) clip(l + 541 * b >> 8);
                out[o + 3] = -1;
            }
        }
        return out;
    }

    @Override
    public void close() {
        if (codec != null) {
            held = -1;
            codec.release();
            codec = null;
        }
        file.release();
    }
}
