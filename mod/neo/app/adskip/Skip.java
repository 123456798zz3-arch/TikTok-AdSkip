package app.adskip;

import android.app.Activity;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.graphics.Rect;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.view.View;
import com.ss.android.ugc.aweme.awemeservice.AwemeService;
import com.ss.android.ugc.aweme.commerce.AwemeCommerceStruct;
import com.ss.android.ugc.aweme.feed.controller.PlayerController;
import com.ss.android.ugc.aweme.feed.model.Aweme;
import com.ss.android.ugc.aweme.feed.model.CaptionItemModel;
import com.ss.android.ugc.aweme.feed.model.CaptionModel;
import com.ss.android.ugc.aweme.feed.model.Video;
import com.ss.android.ugc.aweme.feed.panel.BaseListFragmentPanel;
import com.ss.android.ugc.aweme.profile.model.User;
import com.ss.android.ugc.aweme.utils.ActivityStack;
import com.ss.android.ugc.feed.platform.panel.playbutton.PlayButtonComponentTemp;
import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;

/**
 * Связь с TikTok: какие ролики сейчас и следующие, где плеер и куда его перемотать.
 * Каждый метод зовёт код TikTok, поэтому ни одна ошибка наружу не выходит.
 */
public final class Skip {
    private static final int LIVE = 101, PHOTO = 150;
    private static final int SHORTEST = 4_000, LONGEST = 600_000, WIDE = 480;
    /** Среди скольких следующих карточек искать ролики: фото и эфиры места не занимают. */
    private static final int WINDOW = 10;
    /** Через сколько мс перечитать ленту, если следующих роликов в ней не хватило и если хватило. */
    private static final long SOON = 2_000, LATER = 15_000;
    /** Как часто узнавать, платная ли сеть. */
    private static final long NETWORK = 5_000;
    private static final float STAY = -1;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** Почему ролик не смотрим. Нужно журналу и отчёту. */
    private static final Map<String, String> REFUSED = new LinkedHashMap<String, String>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, String> old) {
            return size() > 200;
        }
    };
    private static volatile Watch watch;
    private static volatile WeakReference<Activity> screen = new WeakReference<>(null);
    private static volatile WeakReference<BaseListFragmentPanel> feed = new WeakReference<>(null);
    /** Когда ленту читали в последний раз и хватило ли в ней роликов. */
    private static volatile long looked;
    private static volatile boolean full;
    /** Сколько раз подряд плеер назвал не тот ролик, который лента считает текущим. */
    private static int other;
    /** Ролик не из ленты, который уже искали. */
    private static String sought = "";
    /** На экране стоит значок паузы. */
    private static volatile boolean still;
    /** Когда узнавали про сеть и платная ли она. */
    private static long networked;
    private static boolean costly;

    private Skip() {}

    // --- Плеер -----------------------------------------------------------

    /**
     * Плеер сообщает, где он сейчас. Время в миллисекундах. Ответ: куда перемотать, в процентах длины,
     * или отрицательное число. Работает в потоке плеера, поэтому только быстрые действия.
     */
    public static float tick(String id, int state, long pos, long length, Object player) {
        try {
            Watch w = watch;
            if (w == null || id == null) return STAY;
            Clip c = w.clip(id);
            if (state == Player.PLAYING) check(w, c, id);
            if (c == null) return STAY;
            long to = c.player.tick(SystemClock.elapsedRealtime(), state, pos, length, c.segments(), c.draft());
            Bounds.Seg soon = c.player.soon;
            Looper own = soon == null ? null : Looper.myLooper();
            if (own != null) new Handler(own).postDelayed(() -> due(c, id, length, player, soon), c.player.wait);
            return to < 0 ? STAY : told(c, pos, to, length);
        } catch (Throwable e) {
            Log.error("плеер", e);
            return STAY;
        }
    }

    /**
     * Лента не всегда сообщает, что ролик сменился или что подгрузились следующие. Плеер не ошибается: что играет, то и на
     * экране. Поэтому время от времени сверяемся с ним.
     */
    private static void check(Watch w, Clip c, String id) {
        List<Clip> now = w.wanted();
        if (c != null && !now.isEmpty() && now.get(0) == c) other = 0;
        else if (++other >= 5) {
            other = 0;
            if (c != null) w.playing(c);
            else if (!id.equals(sought)) {
                sought = id;
                MAIN.post(() -> elsewhere(w, id));
            }
        }
        long time = SystemClock.elapsedRealtime();
        if (time - looked < (full && c != null ? LATER : SOON)) return;
        looked = time;
        BaseListFragmentPanel panel = feed.get();
        if (panel != null) later(panel, -1, id, true);
    }

    /** Играет ролик, которого лента не показывала: горизонтальная лента на весь экран листается отдельно. TikTok помнит ролики по номеру. */
    private static void elsewhere(Watch w, String id) {
        try {
            Aweme a = w.off() || w.clip(id) != null ? null : new AwemeService().LIZ(id);
            Clip c = a == null ? null : clip(w, a);
            if (c != null) w.playing(c);
        } catch (Throwable e) {
            Log.error("ролик не из ленты", e);
        }
    }

    private static float told(Clip c, long pos, long to, long length) {
        Bounds.Seg s = c.player.skipped;
        Log.say("ролик " + c.number + ": " + pos + " -> " + to + " мс");
        if (s != null) MAIN.post(() -> note(c, s, pos, to));
        return to * 100f / length;
    }

    /** Перематывает точно перед вставкой, не дожидаясь следующего вопроса плеера. Работает в его же потоке. */
    private static void due(Clip c, String id, long length, Object player, Bounds.Seg s) {
        try {
            Class<?> type = player.getClass();
            // За это время плеер могли поставить на паузу или отдать другому ролику.
            if (!id.equals(type.getField("LJIIIZ").get(player)) || type.getField("LJJ").getInt(player) != Player.PLAYING) return;
            long pos = (Long) type.getMethod("getCurrentPosition").invoke(player);
            long to = c.player.due(SystemClock.elapsedRealtime(), pos, length, s);
            if (to >= 0) type.getMethod("LJIILJJIL", float.class).invoke(player, told(c, pos, to, length));
        } catch (Throwable e) {
            Log.error("точная перемотка", e);
        }
    }

    /** Ролик пошёл по второму кругу. Для роликов без полосы времени TikTok перестаёт сообщать позицию, просим снова. */
    public static void loop(PlayerController player, String id) {
        try {
            Watch w = watch;
            Clip c = w == null || id == null ? null : w.clip(id);
            if (c != null && !(c.over && c.found.isEmpty())) player.LJJIIJ();
        } catch (Throwable e) {
            Log.error("повтор", e);
        }
    }

    private static void note(Clip c, Bounds.Seg s, long pos, long to) {
        long[] more = c.skip(pos, to);
        Stats.add((int) more[0], more[1]);
        try {
            Activity a = screen.get();
            // Ролик может идти на отдельном экране, например развёрнутый на весь телефон.
            if (a == null || a.isFinishing() || a.isDestroyed() || !a.hasWindowFocus()) {
                Activity top = ActivityStack.getTopActivity();
                if (top != null) a = top;
            }
            Activity on = a;
            if (on != null) Note.show(on, "Реклама пропущена", "Вернуть", () -> back(on, c, s));
        } catch (RuntimeException e) {
            Log.error("уведомление", e);
        }
    }

    /** Человек вернул кусок. Скорее всего это была не реклама, поэтому сразу предлагаем сообщить. */
    private static void back(Activity a, Clip c, Bounds.Seg s) {
        c.player.giveBack(s);
        long[] less = c.restore(Math.round(s.start * 1000), Math.round(s.end * 1000));
        Stats.add(-(int) less[0], -less[1]);
        Note.show(a, "Возвращено", "Сообщить об ошибке", () -> complain(() -> Sheet.tell(a, watch, c, s.start, costly, Report.EXTRA)));
    }

    // --- Жалоба ----------------------------------------------------------

    /** На ролике появился значок паузы. */
    public static void paused(BaseListFragmentPanel panel) {
        still = true;
        // Двойное нажатие и перемотка тоже ненадолго ставят паузу.
        MAIN.postDelayed(() -> complain(() -> hint(panel)), 400);
    }

    /** Значок паузы пропал: ролик идёт дальше или сменился. */
    public static void resumed(BaseListFragmentPanel panel) {
        if (!still) return;
        still = false;
        MAIN.post(Note::resumed);
    }

    private static void complain(Runnable run) {
        try {
            run.run();
        } catch (Throwable e) {
            Log.error("жалоба", e);
        }
    }

    private static void hint(BaseListFragmentPanel panel) {
        Activity a = panel.getActivity();
        Aweme now = panel.getCurrentAweme();
        if (!still || a == null || now == null || !a.hasWindowFocus() || !icon(panel)) return;
        Aweme item = now.getForwardItem() != null ? now.getForwardItem() : now;
        if (item.getVideo() == null || strange(item)) return;
        Watch w = watch;
        Clip known = w == null ? null : w.clip(item.getAid()), c = known != null ? known : stranger(item);
        Note.hint(a, c.touched() ? "Пропуск сработал не так?" : "Реклама не пропустилась?", () -> still && a.hasWindowFocus() && panel.getCurrentAweme() == now && icon(panel),
            () -> complain(() -> Sheet.ask(a, w, c, position(panel, c), costly)));
    }

    /** Значок паузы правда виден: лента не закрыта другой страницей, а экран не очищен от кнопок. */
    private static boolean icon(BaseListFragmentPanel panel) {
        PlayButtonComponentTemp button = panel.LLJLL;
        View icon = button == null ? null : button.Bh0();
        return icon != null && icon.isShown() && icon.getGlobalVisibleRect(new Rect());
    }

    /** Где стоит ролик, в секундах. Моду плеер сообщает это не всегда, а о непросмотренных роликах никогда, поэтому спрашиваем сами. */
    private static double position(BaseListFragmentPanel panel, Clip c) {
        try {
            Method get = BaseListFragmentPanel.class.getMethod("getPlayerManager");
            Object player = get.invoke(panel);
            long ms = player == null ? -1 : (Long) get.getReturnType().getMethod("getCurrentPosition").invoke(player);
            if (ms >= 0) return ms / 1000.0;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            Log.error("место ролика", e);
        }
        return c.player.position();
    }

    /** Ролик, который мод не смотрит. Для отчёта нужны его файл и причина. */
    private static Clip stranger(Aweme a) {
        Clip c = new Clip(a.getAid(), 0, a.getVideo().getDuration() / 1000.0, sources(a.getVideo()), paid(a), voice(a.getVideo()));
        c.link = link(a);
        String why = REFUSED.get(a.getAid());
        c.refused = why == null ? "очередь до него не дошла" : why;
        return c;
    }

    /** Чистый адрес ролика, без меток того, кто им делится. */
    private static String link(Aweme a) {
        String author = "";
        try {
            User u = a.getAuthor();
            if (u != null && u.getUniqueId() != null) author = u.getUniqueId();
        } catch (RuntimeException | LinkageError e) {
            Log.error("автор", e);
        }
        return "https://www.tiktok.com/@" + author + "/video/" + a.getAid();
    }

    // --- Лента -----------------------------------------------------------

    /** На экране показался ролик. */
    public static void shown(BaseListFragmentPanel panel, String id) {
        later(panel, -1, id, false);
    }

    /** Лента перелистнута. */
    public static void selected(BaseListFragmentPanel panel, int position) {
        later(panel, position, null, false);
    }

    /** В какой-то ленте сменился или вырос список роликов. В чате следующие приходят именно так, уже после открытия. */
    public static void grown(Object adapter) {
        BaseListFragmentPanel panel = feed.get();
        if (panel != null) later(panel, -1, null, true);
    }

    /** again: ничего не перелистывали, только перечитываем список. */
    private static void later(BaseListFragmentPanel panel, int position, String id, boolean again) {
        try {
            MAIN.post(() -> {
                try {
                    look(panel, position, id, again);
                } catch (Throwable e) {
                    Log.error("лента", e);
                }
            });
        } catch (Throwable e) {
            Log.error("лента", e);
        }
    }

    private static void look(BaseListFragmentPanel panel, int position, String id, boolean again) {
        Activity a = panel.getActivity();
        List all = panel.getAwemeList();
        if (a == null || all == null) return;
        Watch w = watch;
        if (position < 0) {
            Aweme now = panel.getCurrentAweme();
            String mine = now == null ? null : now.getAid();
            // Играет ролик из другого места: эта лента сейчас закрыта, её список не нужен.
            if (again && (mine == null || id != null && w != null && w.clip(mine) != w.clip(id))) return;
            position = place(all, mine);
            if (position < 0) position = place(all, id);
            if (position < 0) return;
        } else Note.left();
        if (!again) {
            screen = new WeakReference<>(a);
            feed = new WeakReference<>(panel);
        }
        if (w == null) watch = w = create(a.getApplicationContext());
        if (w.off()) return;
        PowerManager power = a.getSystemService(PowerManager.class);
        int heat = power == null || android.os.Build.VERSION.SDK_INT < 29 ? 0 : power.getCurrentThermalStatus();
        if (networked == 0 || SystemClock.elapsedRealtime() - networked > NETWORK) {
            networked = SystemClock.elapsedRealtime();
            costly = costly(a.getSystemService(ConnectivityManager.class));
        }
        // Без просмотра наперёд реклама в начале ролика проскочит, поэтому один следующий ролик берём почти всегда.
        int ahead = heat >= PowerManager.THERMAL_STATUS_SEVERE ? 0
            : heat >= PowerManager.THERMAL_STATUS_MODERATE || costly ? 1 : 2;
        List<Clip> list = new ArrayList<>();
        for (int i = position; i < all.size() && i < position + WINDOW && list.size() <= ahead; i++) {
            Clip c = clip(w, all.get(i));
            if (c != null) list.add(c);
            else if (i == position && again) return;
        }
        full = list.size() > ahead;
        looked = SystemClock.elapsedRealtime();
        // В чате и профиле листают в обе стороны. Уже показанный ролик известен, его второй раз не берём.
        if (position > 0 && ahead > 1 && all.get(position - 1) instanceof Aweme && w.clip(((Aweme) all.get(position - 1)).getAid()) == null) {
            Clip c = clip(w, all.get(position - 1));
            if (c != null) list.add(c);
        }
        w.want(list, heat >= PowerManager.THERMAL_STATUS_MODERATE || power != null && power.isPowerSaveMode());
    }

    /** Платный ли интернет. VPN система считает платным всегда, поэтому смотрим, поверх чего он работает. */
    private static boolean costly(ConnectivityManager net) {
        if (net == null || !net.isActiveNetworkMetered()) return false;
        NetworkCapabilities now = net.getNetworkCapabilities(net.getActiveNetwork());
        if (now == null || !now.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return true;
        for (Network n : net.getAllNetworks()) {
            NetworkCapabilities c = net.getNetworkCapabilities(n);
            if (c != null && !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) return false;
        }
        return true;
    }

    private static int place(List all, String id) {
        if (id != null) for (int i = 0; i < all.size(); i++)
            if (all.get(i) instanceof Aweme && id.equals(((Aweme) all.get(i)).getAid())) return i;
        return -1;
    }

    private static Clip clip(Watch w, Object item) {
        if (!(item instanceof Aweme)) return null;
        Aweme a = (Aweme) item;
        String outer = a.getAid();
        if (a.getForwardItem() != null) a = a.getForwardItem();
        String id = a.getAid();
        if (id == null || id.isEmpty()) return null;
        Clip c = w.known(id);
        if (c == null) {
            Video v = a.getVideo();
            if (v == null || strange(a)) return null;
            int length = v.getDuration();
            if (length > 0 && length < SHORTEST) return refuse(id, "короче 4 с");
            if (length > LONGEST) return refuse(id, "длиннее 10 минут");
            List<Clip.Source> sources = sources(v);
            if (sources.isEmpty()) return refuse(id, "нет подходящего файла");
            c = w.add(id, length / 1000.0, sources, paid(a), voice(v));
            c.link = link(a);
            if (v.playAddrValue != null) w.alias(v.playAddrValue.getSourceId(), c);
        }
        // В чате ролик завёрнут в сообщение, и плеер знает его под номером обёртки.
        w.alias(outer, c);
        return c;
    }

    /** Эфир или листалка с фотографиями. */
    private static boolean strange(Aweme a) {
        int type = a.getAwemeType();
        return type == LIVE || type == PHOTO || a.getPhotoModeImageInfo() != null;
    }

    /** Пишет в журнал, почему ролик не смотрим. По разу на ролик. */
    private static Clip refuse(String id, String why) {
        if (REFUSED.put(id, why) == null) Log.say("ролик не смотрим: " + why);
        return null;
    }

    /** Подпись «Спонсировано брендом», заказ с биржи авторов или указанный партнёр. Относится ко всему ролику, не к месту в нём. */
    private static boolean paid(Aweme a) {
        try {
            AwemeCommerceStruct c = a.getCommerceVideoAuthInfo();
            List partners = a.getBrandContentAccounts();
            return c != null && c.brandedContentType > 0 || a.getStarAtlasOrderId() > 0 || partners != null && !partners.isEmpty();
        } catch (RuntimeException | LinkageError e) {
            Log.error("отметка рекламы", e);
            return false;
        }
    }

    /** Адреса субтитров, которые TikTok сделал по звуку. Переводы не нужны. */
    private static List<String> voice(Video v) {
        List<String> out = new ArrayList<>();
        try {
            CaptionModel m = v.getCaptionModel();
            for (Object o : Version.copy(m == null ? null : m.captionList)) {
                if (!(o instanceof CaptionItemModel)) continue;
                CaptionItemModel i = (CaptionItemModel) o;
                if (!Boolean.TRUE.equals(i.isOriginalCaption) || !"webvtt".equals(i.format)) continue;
                for (Object u : Version.copy(i.urlList)) if (u instanceof String) out.add((String) u);
                if (i.url != null && !i.url.isEmpty() && !out.contains(i.url)) out.add(i.url);
                break;
            }
        } catch (RuntimeException | LinkageError e) {
            Log.error("субтитры", e);
        }
        return out;
    }

    // --- Файл ролика -----------------------------------------------------

    /** Файлы, в которых текст ещё читается и которые телефон умеет открыть. Чем меньше точек и байт, тем быстрее разбор. */
    private static List<Clip.Source> sources(Video v) {
        List<Version> all = Version.all(v), take = new ArrayList<>();
        all.removeIf(x -> x.size > Load.LIMIT);
        all.sort((a, b) -> {
            boolean small = a.side() < WIDE;
            return small != b.side() < WIDE ? small ? 1 : -1 : a.points() != b.points() ? Long.compare(a.points(), b.points()) : Long.compare(a.size, b.size);
        });
        if (!all.isEmpty()) take.add(all.get(0));
        // Запасная версия пусть будет в H.264: его умеет любой телефон.
        for (Version x : all) if (take.size() < 2 && x.codec == 0 && x != take.get(0)) take.add(x);
        for (Version x : all) if (take.size() < 3 && !take.contains(x)) take.add(x);
        List<Clip.Source> out = new ArrayList<>();
        for (Version x : take) out.add(new Clip.Source(x.urls, (int) x.size));
        return out;
    }

    // --- Запуск ----------------------------------------------------------

    private static Watch create(Context context) {
        Stats.open(context);
        return new Watch(new Reader(new Reader.Files() {
            @Override
            public ByteBuffer model(String name) throws IOException {
                try (AssetFileDescriptor f = context.getAssets().openFd("adskip/" + name);
                     FileInputStream in = new FileInputStream(f.getFileDescriptor())) {
                    return in.getChannel().map(FileChannel.MapMode.READ_ONLY, f.getStartOffset(), f.getLength());
                }
            }

            @Override
            public String[] letters() throws IOException {
                try (InputStream in = context.getAssets().open("adskip/chars.json")) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    byte[] part = new byte[4096];
                    for (int n; (n = in.read(part)) > 0; ) out.write(part, 0, n);
                    JSONArray list = new JSONArray(new String(out.toByteArray(), StandardCharsets.UTF_8));
                    String[] letters = new String[list.length()];
                    for (int i = 0; i < letters.length; i++) letters[i] = list.getString(i);
                    return letters;
                } catch (JSONException e) {
                    throw new IOException("буквы не прочитаны", e);
                }
            }
        }, 2), ActivityStack::isAppBackGround);
    }
}
