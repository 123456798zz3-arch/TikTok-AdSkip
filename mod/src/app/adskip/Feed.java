package app.adskip;

import android.util.Log;
import com.ss.android.ugc.aweme.feed.model.Aweme;
import com.ss.android.ugc.aweme.feed.model.AwemeExtKt;
import com.ss.android.ugc.aweme.feed.model.FeedItemList;
import com.ss.android.ugc.aweme.feed.model.friends.FriendsFeed;
import com.ss.android.ugc.aweme.follow.LastViewData;
import com.ss.android.ugc.aweme.follow.presenter.FollowFeed;
import com.ss.android.ugc.aweme.follow.presenter.FollowFeedList;
import com.ss.android.ugc.aweme.friendstab.api.FriendsFeedResponse;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Убирает из ленты рекламу и карточки эфиров до показа.
 * Список TikTok на месте не меняем: его могут читать другие потоки. Если убирать нечего, не трогаем ничего.
 * Любая ошибка оставляет страницу такой, какой её прислал TikTok.
 */
public final class Feed {
    private static final String TAG = "AdSkip";
    private static final int LIVE = 101, THEATRE = 0x18, FOLLOW_LIVE = 0xff12, FRIENDS_LIVE = 2;
    private static final int KEEP = 0, AD = 1, ROOM = 2;

    private static final List<String> ASKED = Arrays.asList(
            "push_video", "shared_video", "user_interested_video", "playback_recovery_when_accident");

    private Feed() {}

    /** «Рекомендации»: страница только что пришла из сети. */
    public static void page(FeedItemList page) {
        try {
            if (page == null) return;
            // Отсюда TikTok берёт рекламу на весь экран при запуске.
            int splash = page.preloadAds == null ? 0 : page.preloadAds.size();
            if (splash > 0) page.preloadAds = new ArrayList();
            clean("fyp", page, true, splash);
        } catch (Throwable e) {
            failed("fyp", e);
        }
    }

    /** «Рекомендации»: страница из сохранённого на телефоне. Пустую TikTok считает «ничего не сохранено». */
    public static void cache(FeedItemList page) {
        try {
            if (page != null) clean("cache", page, false, 0);
        } catch (Throwable e) {
            failed("cache", e);
        }
    }

    /** «Подписки». */
    public static void follow(FollowFeedList page) {
        try {
            if (page == null) return;
            List items = page.getItems();
            Sieve s = new Sieve(items, true, true);
            if (s.left != null) {
                LastViewData mark = page.getLastViewData();
                page.setItems(s.left);
                // Карточка «Вы всё посмотрели» стоит на номере строки. Сдвигаем её вместе со строками.
                if (mark != null && mark.index > 0 && mark.index <= items.size()) {
                    int next = 0;
                    for (int i = 0; i < mark.index; i++) if (next < s.left.size() && s.left.get(next) == items.get(i)) next++;
                    int gone = mark.index - next;
                    if (gone > 0) page.setLastViewData(new LastViewData(mark.index - gone, mark.lastViewHint));
                }
            }
            s.log("follow", 0);
        } catch (Throwable e) {
            failed("follow", e);
        }
    }

    /** «Друзья». */
    public static void friends(FriendsFeedResponse page) {
        try {
            if (page == null) return;
            Sieve s = new Sieve(page.friendFeedData, true, true);
            if (s.left != null) page.friendFeedData = s.left;
            s.log("friends", 0);
        } catch (Throwable e) {
            failed("friends", e);
        }
    }

    /**
     * Приложение само вставляет ролики в открытую ленту. true: среди них одна реклама и эфиры, вставка не нужна.
     * Ролик, который человек открыл сам по ссылке или из уведомления, приходит этим же путём, его не трогаем.
     */
    public static boolean drop(List items, String reason) {
        try {
            if (items == null || items.isEmpty() || ASKED.contains(reason)) return false;
            int ads = 0, live = 0;
            for (Object o : items) {
                int kind = kind(o, false);
                if (kind == KEEP) return false;
                if (kind == AD) ads++; else live++;
            }
            Log.i(TAG, "late in=" + items.size() + " ads=" + ads + " live=" + live);
            return true;
        } catch (Throwable e) {
            failed("late", e);
            return false;
        }
    }

    private static void clean(String route, FeedItemList page, boolean keepOne, int splash) {
        if (page.getFetchType() == THEATRE) return;
        Sieve s = new Sieve(page.getItems(), keepOne, false);
        if (s.left != null) page.setItems(s.left);
        s.log(route, splash);
    }

    /** В «Подписках» и «Друзьях» ролик лежит в обёртке, а пометку «реклама автора» там не считаем рекламой. */
    private static int kind(Object o, boolean friends) {
        Aweme video = null;
        if (o instanceof Aweme) video = (Aweme) o;
        else if (o instanceof FollowFeed) {
            if (((FollowFeed) o).getFeedType() == FOLLOW_LIVE) return ROOM;
            video = ((FollowFeed) o).getAweme();
        } else if (o instanceof FriendsFeed) {
            if (((FriendsFeed) o).getFeedType() == FRIENDS_LIVE) return ROOM;
            video = ((FriendsFeed) o).getAweme();
        }
        if (video == null) return KEEP;
        if (video.getAwemeType() == LIVE) return ROOM;
        return (friends ? AwemeExtKt.isAdTraffic(video) : AwemeExtKt.isMonetizationTraffic(video)) ? AD : KEEP;
    }

    private static void failed(String route, Throwable e) {
        Log.w(TAG, route + " error " + e.getClass().getName());
    }

    /** Один проход по странице. left остаётся null, если менять нечего. */
    private static final class Sieve {
        final int in;
        int ads, live;
        boolean kept;
        ArrayList left;

        Sieve(List items, boolean keepOne, boolean friends) {
            in = items == null ? 0 : items.size();
            if (in == 0) return;
            ArrayList good = new ArrayList(in);
            Object spare = null;
            boolean calm = false;
            for (Object o : items) {
                int kind = kind(o, friends);
                if (kind == KEEP) { good.add(o); continue; }
                if (kind == AD) ads++; else live++;
                if (spare == null || !calm && kind == AD) { spare = o; calm = kind == AD; }
            }
            if (ads + live == 0) return;
            // Пустая страница останавливает загрузку ленты, поэтому один ролик оставляем.
            if (good.isEmpty() && keepOne) { good.add(spare); kept = true; }
            left = good;
        }

        void log(String route, int splash) {
            Log.i(TAG, route + " in=" + in + " ads=" + ads + " live=" + live + " out=" + (left == null ? in : left.size())
                    + " kept=" + (kept ? 1 : 0) + " splash=" + splash);
        }
    }
}
