package app.adskip;

import com.ss.android.ugc.aweme.base.model.UrlModel;
import com.ss.android.ugc.aweme.feed.model.BitRate;
import com.ss.android.ugc.aweme.feed.model.Video;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Одна из версий файла, которые TikTok приготовил для ролика. */
final class Version {
    final List<String> urls;
    final int width, height;
    /** Байт. Ноль: неизвестно. */
    final long size;
    /** 0 значит H.264, 1 HEVC. */
    final int codec;

    private Version(List<String> urls, int width, int height, long size, int codec) {
        this.urls = urls;
        this.width = width;
        this.height = height;
        this.size = size;
        this.codec = codec;
    }

    /** По короткой стороне судят о чёткости: 540, 720 или 1080. */
    int side() {
        return Math.min(width, height);
    }

    long points() {
        return (long) width * height;
    }

    /** Файлы, которые телефон умеет открыть сам: обычные mp4 со звуком, без шифра, без HDR и без H.266. */
    static List<Version> all(Video v) {
        List<Version> all = new ArrayList<>();
        for (Object o : copy(v.getRawBitRate())) {
            if (!(o instanceof BitRate)) continue;
            BitRate r = (BitRate) o;
            int codec = r.isBytevc1();
            if ((codec == 0 || codec == 1) && !r.isDash() && r.getHdrBit() <= 0) add(all, r.getPlayAddr(), r.getSize(), codec);
        }
        add(all, v.h264PlayAddrValue, 0, 0);
        add(all, v.playAddrValue, 0, 0);
        add(all, v.playAddrBytevc1Value, 0, 1);
        return all;
    }

    /** От лучшей к худшей: чётче кадр, потом H.264, потому что его откроет что угодно, потом больше байт. */
    static List<Version> best(Video v) {
        List<Version> all = all(v);
        all.sort((a, b) -> a.side() != b.side() ? Integer.compare(b.side(), a.side()) : a.codec != b.codec ? Integer.compare(a.codec, b.codec) : Long.compare(b.size, a.size));
        return all;
    }

    private static void add(List<Version> all, UrlModel u, long size, int codec) {
        // Файл должен иметь адрес и не быть зашифрованным.
        if (u == null || u.getUrlList() == null || u.getUrlList().isEmpty() || u.getaK() != null && !u.getaK().isEmpty()) return;
        if (u.getWidth() > 0 && u.getHeight() > 0) all.add(new Version(new ArrayList<String>(u.getUrlList()), u.getWidth(), u.getHeight(), size > 0 ? size : u.getSize(), codec));
    }

    /** Списки TikTok могут меняться в других потоках. */
    static List<Object> copy(List<?> list) {
        return list == null ? Collections.emptyList() : new ArrayList<Object>(list);
    }
}
