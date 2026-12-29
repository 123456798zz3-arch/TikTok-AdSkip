import android.util.Log; import app.adskip.Feed;
import com.ss.android.ugc.aweme.feed.model.*; import com.ss.android.ugc.aweme.feed.model.friends.FriendsFeed;
import com.ss.android.ugc.aweme.follow.LastViewData; import com.ss.android.ugc.aweme.follow.presenter.*; import com.ss.android.ugc.aweme.friendstab.api.FriendsFeedResponse;
import java.util.*;
public class FeedTest {
    static int n; static void ok(boolean b, String s) { n++; if (!b) throw new AssertionError(s + " | " + Log.all); }
    static Aweme v() { return new Aweme(); } static Aweme ad() { Aweme a = v(); a.ad = true; return a; } static Aweme ps() { Aweme a = v(); a.pseudo = true; return a; }
    static Aweme live() { Aweme a = v(); a.type = 101; return a; } static Aweme bad() { Aweme a = v(); a.broken = true; return a; }
    static FeedItemList page(Object... x) { FeedItemList p = new FeedItemList(); p.items = new ArrayList<>(Arrays.asList(x)); return p; }
    static FollowFeed f(int t, Aweme a) { FollowFeed f = new FollowFeed(); f.t = t; f.a = a; return f; }
    static FollowFeedList fl(Object... x) { FollowFeedList p = new FollowFeedList(); p.items = new ArrayList<>(Arrays.asList(x)); return p; }
    public static void main(String[] z) {
        Aweme a = v(), b = v(), c = v();
        FeedItemList p = page(a, ad(), b, live(), ps(), c); List old = p.items; p.preloadAds = new ArrayList<>(List.of(ad())); Feed.page(p);
        ok(p.items.equals(List.of(a, b, c)) && p.items instanceof ArrayList, "fyp"); ok(old.size() == 6 && old != p.items, "старый список цел"); ok(p.preloadAds.isEmpty(), "заставка"); p.preloadAds.add(a);
        p = page(a, b); old = p.items; Feed.page(p); ok(p.items == old, "чистую страницу не трогаем");
        p = page(a, null, ad()); Feed.page(p); ok(p.items.size() == 2 && p.items.get(1) == null, "пустая строка");
        Aweme x = ad(); p = page(live(), x, ad()); Feed.page(p); ok(p.items.size() == 1 && p.items.get(0) == x, "одна реклама вместо эфира");
        Aweme l = live(); p = page(l, live()); Feed.page(p); ok(p.items.size() == 1 && p.items.get(0) == l, "один эфир");
        p = page(live(), ad()); Feed.cache(p); ok(p.items.isEmpty(), "кеш может стать пустым");
        p = page(ad(), a); p.fetchType = 0x18; Feed.page(p); ok(p.items.size() == 2, "театр");
        p = page(ad(), bad(), a); Feed.page(p); ok(p.items.size() == 3, "ошибка оставляет страницу"); ok(Log.all.get(Log.all.size() - 1).contains("error"), "ошибка в журнале");
        p = page(); Feed.page(p); p.items = null; Feed.page(p); Feed.page(null); Feed.cache(null); Feed.follow(null); Feed.friends(null); ok(true, "пусто");
        FollowFeed f1 = f(1, a), f2 = f(1, b), rec = f(0xff01, null), end = f(0xff11, null), own = f(1, ps());
        FollowFeedList q = fl(f(0xff12, null), f1, f(1, live()), f(1, ad()), f2, rec, own, end); q.m = new LastViewData(5, "t"); Feed.follow(q);
        ok(q.items.equals(List.of(f1, f2, rec, own, end)), "подписки"); ok(q.m.index == 2 && q.m.lastViewHint.equals("t"), "метка " + q.m.index);
        q = fl(f1, f2, f(1, ad())); LastViewData m = new LastViewData(2, "t"); q.m = m; Feed.follow(q); ok(q.m == m, "метка до рекламы не сдвигается");
        q = fl(f(0xff12, null)); q.m = new LastViewData(1, ""); Feed.follow(q); ok(q.items.size() == 1 && q.m.index == 1, "один эфир в подписках");
        q = fl(f1); q.m = new LastViewData(9, ""); Feed.follow(q); ok(q.m.index == 9, "метка вне списка");
        FriendsFeedResponse r = new FriendsFeedResponse(); FriendsFeed g = new FriendsFeed(1, a), h = new FriendsFeed(7, null);
        r.friendFeedData = new ArrayList<>(List.of(new FriendsFeed(2, null), g, new FriendsFeed(1, live()), h, new FriendsFeed(1, ad()))); Feed.friends(r); ok(r.friendFeedData.equals(List.of(g, h)), "друзья");
        r.friendFeedData = null; Feed.friends(r);
        ok(Feed.drop(List.of(live(), ad()), "ad_rerank"), "вставка"); ok(!Feed.drop(List.of(live(), a), "ad_rerank"), "смешанная вставка"); ok(!Feed.drop(List.of(), "ad_rerank") && !Feed.drop(null, "ad_rerank"), "пустая вставка"); ok(!Feed.drop(List.of(bad()), "ad_rerank"), "сбой вставки");
        ok(!Feed.drop(Arrays.asList(live(), null), "ad_rerank"), "пустая строка во вставке");
        for (String w : new String[]{"push_video", "shared_video", "user_interested_video", "playback_recovery_when_accident"}) ok(!Feed.drop(List.of(ad()), w), "открыл сам " + w);
        ok(Feed.drop(List.of(live()), null), "без причины"); ok(Feed.drop(List.of(live()), "live_card_update_insert"), "эфир");
        System.out.println(Log.all.get(0)); System.out.println(n + " из " + n);
    }
}
