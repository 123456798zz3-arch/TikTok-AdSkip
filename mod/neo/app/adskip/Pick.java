package app.adskip;

import com.ss.android.ugc.aweme.base.model.UrlModel;
import com.ss.android.ugc.aweme.feed.model.Aweme;
import com.ss.android.ugc.aweme.feed.model.PhotoModeImageInfo;
import com.ss.android.ugc.aweme.feed.model.PhotoModeImageUrlModel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Выбирает файлы без водяного знака. Знак и заставку в конце TikTok дорисовывает только в файл для своей кнопки «Скачать», а в плеер идёт
 * чистый. Его и берём, самый чёткий из тех, что откроет любой телефон.
 */
final class Pick {
    private static final int LIVE = 101;
    /** Сколько версий ролика пробовать, если серверы отказывают. */
    private static final int WAYS = 3;

    private Pick() {}

    /** Есть что сохранить: не эфир, не платный ролик, и открытый файл у него есть. */
    static boolean able(Aweme item) {
        Aweme a = inner(item);
        return a != null && a.getAid() != null && !a.getAid().isEmpty() && a.getAwemeType() != LIVE && !a.isPaidContent() && !a.isSubOnlyVideo() && !files(a).isEmpty();
    }

    /** Чужой ролик в репосте лежит внутри. */
    static Aweme inner(Aweme a) {
        return a != null && a.getForwardItem() != null ? a.getForwardItem() : a;
    }

    /** Файлы. У каждого варианты, лучший первым, а у варианта адреса. */
    static List<List<List<String>>> files(Aweme a) {
        List<List<List<String>>> out = new ArrayList<>();
        PhotoModeImageInfo album = a.getPhotoModeImageInfo();
        if (album != null) {
            for (Object o : Version.copy(album.imageList)) if (o instanceof PhotoModeImageUrlModel) {
                List<List<String>> ways = photo(((PhotoModeImageUrlModel) o).displayImageNoWatermark);
                if (!ways.isEmpty()) out.add(ways);
            }
        } else if (a.getVideo() != null) {
            List<List<String>> ways = new ArrayList<>();
            for (Version v : Version.best(a.getVideo())) if (ways.size() < WAYS && !ways.contains(v.urls)) ways.add(v.urls);
            if (!ways.isEmpty()) out.add(ways);
        }
        return out;
    }

    /** Одна фотография лежит в файлах разного вида. JPEG первым: его не придётся переделывать. */
    private static List<List<String>> photo(UrlModel u) {
        List<List<String>> kinds = Arrays.asList(new ArrayList<>(), new ArrayList<>(), new ArrayList<>()), out = new ArrayList<>();
        for (Object url : Version.copy(u == null ? null : u.getUrlList())) if (url instanceof String) kinds.get(rank((String) url)).add((String) url);
        for (List<String> kind : kinds) if (!kind.isEmpty()) out.add(kind);
        return out;
    }

    private static int rank(String url) {
        String end = end(url);
        return end.equals("jpeg") || end.equals("jpg") ? 0 : end.equals("png") || end.equals("webp") ? 1 : 2;
    }

    /** Конец имени файла в адресе. */
    private static String end(String url) {
        int ask = url.indexOf('?');
        String path = ask < 0 ? url : url.substring(0, ask);
        return path.substring(path.lastIndexOf('.') + 1);
    }

    /** Из чего выбирали, для журнала. */
    static String about(Aweme a) {
        StringBuilder out = new StringBuilder();
        if (a.getPhotoModeImageInfo() != null) {
            List<List<List<String>>> photos = files(a);
            out.append("фото ").append(photos.size()).append(':');
            if (!photos.isEmpty()) for (List<String> way : photos.get(0)) for (String url : way) out.append(' ').append(end(url).length() > 5 ? "?" : end(url));
        } else if (a.getVideo() != null) {
            out.append("ролик:");
            for (Version v : Version.best(a.getVideo())) out.append(' ').append(v.side()).append(v.codec == 0 ? " H.264 " : " HEVC ").append(v.size / 1024).append(" КБ,");
            out.setLength(out.length() - 1);
        }
        return out.toString();
    }
}
