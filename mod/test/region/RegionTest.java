package app.adskip;

import android.app.Activity;
import android.content.Context;
import android.os.SystemClock;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.widget.Toast;
import com.bytedance.i18n.region.network.model.*;
import java.lang.reflect.Field;
import java.util.*;

/** Страна для TikTok: когда мод её меняет, на какую и что при этом остаётся настоящим. */
public class RegionTest {
    static int good, bad;

    static void check(String name, boolean ok, Object got) {
        if (ok) good++;
        else {
            bad++;
            System.out.println("НЕТ " + name + ": " + got);
        }
    }

    static void put(String field, Object value) throws ReflectiveOperationException {
        Field f = Region.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(null, value);
    }

    static TelephonyManager sim(String iso, String code) {
        return new TelephonyManager(iso, iso, code, code);
    }

    /** Телефон с картой, часовым поясом и сохранённым выбором. TikTok ещё не запущен. */
    static void phone(TelephonyManager card, String zone, String saved) throws ReflectiveOperationException {
        put("russian", false);
        put("failed", false);
        put("next", 0L);
        put("reread", 0L);
        put("loaded", false);
        put("choice", "");
        put("context", null);
        TelephonyManager.phone = card;
        TelephonyManager.asked = 0;
        SubscriptionManager.data = SubscriptionManager.voice = SubscriptionManager.sms = -1;
        TimeZone.setDefault(TimeZone.getTimeZone(zone));
        Context.kept.clear();
        Context.broken = Context.full = false;
        if (saved != null) Context.kept.put("region", saved);
        android.util.Log.lines.clear();
        Activity.done.clear();
        Toast.shown = null;
        SystemClock.now += 1_000_000;
    }

    static void start(TelephonyManager card, String zone, String saved) throws ReflectiveOperationException {
        phone(card, zone, saved);
        Region.open(new Context());
    }

    /** Все ответы, которые TikTok получит на настоящие значения этой карты. Про сеть он спрашивает раньше, чем про карту. */
    static String all(String iso, String code, String name) {
        String net = Region.network(iso) + " " + Region.networkOperator(code), sim = Region.country(iso) + " " + Region.operator(code);
        check("про сеть и карту одно и то же", net.equals(sim), net + " и " + sim);
        check("в запросе большими буквами", Region.region(iso.toUpperCase()).equals(Region.country(iso).toUpperCase()), Region.region(iso.toUpperCase()));
        return sim + " " + Region.carrier(name) + " " + Region.code(code.isEmpty() ? code : code.substring(0, 3));
    }

    static RequestModel form(String shop, SimInfoModel... cards) {
        String code = cards.length == 0 ? "" : cards[0].simOp;
        return new RequestModel(code, "ru", "ru_RU", code, code, "RU", "Europe/Moscow", 1, shop == null ? null : new AppStoreInfo(shop, true, true), new VpnProxyInfo(), 7, "m", 123L,
            new LocationSdkRequestModel(), cards.length == 0 ? null : Arrays.asList(cards));
    }

    static SimInfoModel card(String code, String name, String... types) {
        return new SimInfoModel(code, code, name, name, true, Arrays.asList(types));
    }

    public static void main(String[] a) throws Exception {
        String first = Region.ALL[0].iso + " " + Region.ALL[0].operator + " " + Region.ALL[0].carrier + " " + Region.ALL[0].operator.substring(0, 3);
        String moscow = "Europe/Moscow", home = "Europe/Amsterdam";

        // --- Нероссийский телефон: не меняется ничего
        start(sim("nl", "20408"), home, null);
        check("Нидерланды остаются", all("nl", "20408", "KPN").equals("nl 20408 KPN 204"), all("nl", "20408", "KPN"));
        RequestModel mine = form("NL", card("20408", "KPN", "voice", "data"));
        check("анкета та же самая", Region.form(mine) == mine, "другая");
        check("в меню авто", Region.label().equals("авто"), Region.label());
        check("в журнале видно", android.util.Log.lines.get(0).equals("страна: решает мод, телефон не российский, TikTok видит настоящую"), android.util.Log.lines);
        int asked = TelephonyManager.asked;
        for (int i = 0; i < 1000; i++) all("nl", "20408", "KPN");
        check("телефон не расспрашиваем каждый раз", TelephonyManager.asked == asked, TelephonyManager.asked - asked);
        check("нет ответа, нет и подмены", Region.country(null) == null && Region.operator(null) == null && Region.carrier(null) == null && Region.code(null) == null && Region.form(null) == null
            && Region.network(null) == null && Region.networkOperator(null) == null && Region.region(null) == null && Region.phone(null) == null, "что-то появилось");
        check("поле номера без подмены", Region.phone("nl").equals("nl"), Region.phone("nl"));
        start(sim("nl", "20408"), moscow, null);
        check("с нидерландской картой пояс не важен", all("nl", "20408", "KPN").equals("nl 20408 KPN 204"), all("nl", "20408", "KPN"));
        for (String near : new String[]{"kz 40101", "by 25701", "ua 25501", "ge 28201", "us 310260"}) {
            String[] w = near.split(" ");
            start(sim(w[0], w[1]), moscow, null);
            check("чужая карта " + near, Region.country(w[0]).equals(w[0]) && Region.operator(w[1]).equals(w[1]), Region.country(w[0]));
        }

        // --- Российский телефон
        for (TelephonyManager t : new TelephonyManager[]{sim("ru", "25001"), sim("RU", ""), sim("", "25020"), new TelephonyManager("", "ru", "", "25099"), new TelephonyManager("", "ru", "", ""), new TelephonyManager("ru", "", "25002", ""),
            new TelephonyManager("ru", "nl", "25001", "20408")}) {
            start(t, home, null);
            check("российская карта или сеть", all("", "", "").equals(first), all("", "", ""));
            check("в меню и журнале", Region.label().equals(Region.ALL[0].name + ", авто") && android.util.Log.lines.get(0).endsWith("телефон российский, TikTok видит " + Region.ALL[0].iso), android.util.Log.lines);
        }
        start(new TelephonyManager("nl", "ru", "20408", "25099"), moscow, null);
        check("чужая карта в гостях в России", Region.network("ru").equals("ru") && Region.networkOperator("25099").equals("25099") && Region.country("nl").equals("nl") && Region.operator("20408").equals("20408")
            && Region.region("NL").equals("NL") && Region.label().equals("авто"), Region.network("ru") + Region.label());
        start(null, moscow, null);
        check("планшет без связи в Москве", all("", "", "").equals(first), all("", "", ""));
        TelephonyManager tablet = sim("", "");
        tablet.broken = true;
        start(tablet, moscow, null);
        check("планшет, который отвечает ошибкой", all("", "", "").equals(first) && android.util.Log.lines.size() == 2, android.util.Log.lines);
        start(tablet, home, null);
        check("такой же планшет не в России", all("", "", "").equals("   "), all("", "", ""));
        start(sim("", ""), "Asia/Vladivostok", null);
        check("телефон без карты во Владивостоке", all("", "", "").equals(first), all("", "", ""));
        start(sim(null, null), home, null);
        check("телефон без карты в Амстердаме", all("", "", "").equals("   "), all("", "", ""));
        start(sim("", ""), "GMT+3", null);
        check("пояс без страны", all("", "", "").equals("   ") && android.util.Log.lines.size() == 1, android.util.Log.lines);

        // --- Две карты: российской бывает вторая
        TelephonyManager two = sim("nl", "20408");
        two.cards.put(5, sim("ru", "25001"));
        phone(two, home, null);
        SubscriptionManager.voice = 5;
        Region.open(new Context());
        check("российская вторая карта", all("nl", "20408", "KPN").equals(first), all("nl", "20408", "KPN"));

        // --- Карта просыпается не сразу
        TelephonyManager late = sim("", "");
        start(late, home, null);
        check("пока карты нет", Region.country("").isEmpty(), Region.country(""));
        late.sim = "ru";
        check("раньше срока не спрашиваем", Region.country("").isEmpty(), Region.country(""));
        SystemClock.now += 3000;
        check("карта проснулась", Region.country("").equals(Region.ALL[0].iso), Region.country(""));
        late.sim = "nl";
        SystemClock.now += 600_000;
        check("до перезапуска ответ не скачет", all("nl", "20408", "KPN").equals(first), all("nl", "20408", "KPN"));
        two = sim("nl", "20408");
        start(two, home, null);
        two.cards.put(5, sim("ru", "25001"));
        SubscriptionManager.data = 5;
        SystemClock.now += 60_000;
        check("вторую карту вставили позже", Region.country("nl").equals(Region.ALL[0].iso), Region.country("nl"));

        // --- Сам телефон не ответил, но TikTok спросил про российскую карту
        TelephonyManager shut = sim("ru", "25001");
        shut.broken = true;
        start(shut, home, null);
        check("страна из вопроса TikTok", Region.country("RU").equals(Region.ALL[0].iso), Region.country("RU"));
        start(shut, home, null);
        check("оператор из вопроса TikTok", Region.operator("25001").equals(Region.ALL[0].operator), Region.operator("25001"));
        start(shut, home, null);
        check("настройки системы", Region.code("250").equals(Region.ALL[0].operator.substring(0, 3)), Region.code("250"));
        start(shut, home, null);
        for (int i = 0; i < 50; i++) {
            Region.carrier("KPN");
            SystemClock.now += 3000;
        }
        check("об одной беде пишем один раз", android.util.Log.lines.size() == 2 && android.util.Log.lines.get(0).startsWith("[ошибка] страна, карта"), android.util.Log.lines);

        // --- Телефон включили, но ещё не разблокировали: настройки закрыты
        phone(sim("ru", "25001"), home, "by");
        Context.broken = true;
        Region.open(new Context());
        check("настройки не открылись, а подмена работает", all("ru", "25001", "MTS").equals(first) && android.util.Log.lines.get(0).startsWith("[ошибка] страна, настройки"), android.util.Log.lines);
        Context.broken = false;
        SystemClock.now += 3000;
        check("настройки открылись, выбор вспомнили", Region.country("ru").equals("by") && Region.label().equals("Беларусь"), Region.label());
        phone(sim("ru", "25001"), home, "-");
        Context.broken = true;
        Region.open(new Context());
        Context.broken = false;
        SystemClock.now += 3000;
        check("и запрет вспомнили", all("ru", "25001", "MTS").equals("ru 25001 MTS 250"), all("ru", "25001", "MTS"));

        // --- Вход по номеру: номер у человека свой
        start(sim("ru", "25001"), moscow, null);
        check("в поле номера настоящая карта", Region.phone(Region.country("ru")).equals("ru"), Region.phone("kz"));
        start(sim("nl", "20408"), home, "kz");
        check("и когда страну выбрали", Region.phone(Region.country("nl")).equals("nl"), Region.phone("kz"));
        for (TelephonyManager t : new TelephonyManager[]{null, sim("", ""), sim(null, null), tablet}) {
            start(t, moscow, null);
            check("без карты поле решает язык", Region.country("").equals("kz") && Region.phone("kz").isEmpty(), Region.phone("kz"));
        }
        start(sim("ru", "25001"), moscow, "-");
        check("подмены нет, поле не трогаем", Region.phone("ru").equals("ru"), Region.phone("ru"));

        // --- Выбор человека
        for (Region.Country c : Region.ALL) for (TelephonyManager t : new TelephonyManager[]{sim("nl", "20408"), sim("ru", "25001"), null}) {
            start(t, home, c.iso);
            check("выбрана " + c.name, all("ru", "25001", "MTS").equals(c.iso + " " + c.operator + " " + c.carrier + " " + c.operator.substring(0, 3)) && Region.label().equals(c.name), all("ru", "25001", "MTS"));
        }
        start(sim("ru", "25001"), moscow, "-");
        check("человек запретил менять", all("ru", "25001", "MTS").equals("ru 25001 MTS 250") && Region.label().equals("не меняется"), all("ru", "25001", "MTS") + Region.label());
        start(sim("nl", "20408"), home, "xx");
        check("неизвестная страна как авто", all("nl", "20408", "KPN").equals("nl 20408 KPN 204") && Region.label().equals("авто"), Region.label());
        start(sim("ru", "25001"), home, "xx");
        check("неизвестная страна как авто в России", all("ru", "25001", "MTS").equals(first), all("ru", "25001", "MTS"));

        // --- Анкета
        start(sim("ru", "25001"), moscow, null);
        Region.Country c = Region.ALL[0];
        RequestModel was = form("RU", card("25001", "MTS", "voice"), card("20408", "KPN", "data", "sms")), now = Region.form(was);
        check("коды", now.carrierRegion.equals(c.operator) && now.mccMnc.equals(c.operator) && now.networkSimRegion.equals(c.operator), now.carrierRegion);
        check("язык, время и сеть настоящие", now.systemLanguage == was.systemLanguage && now.locale == was.locale && now.systemRegion == was.systemRegion && now.timezone == was.timezone && now.timezoneType == was.timezoneType
            && now.vpnProxyInfo == was.vpnProxyInfo && now.locationSdkRequestModel == was.locationSdkRequestModel && now.timestamp == was.timestamp && now.scene == was.scene && now.triggerMsgId == was.triggerMsgId, "что-то изменилось");
        SimInfoModel only = (SimInfoModel) now.simInfo.get(0);
        check("карта одна и не в роуминге", now.simInfo.size() == 1 && only.simOp.equals(c.operator) && only.netOp.equals(c.operator) && only.simOpName.equals(c.carrier) && only.netOpName.equals(c.carrier) && !only.roaming, now.simInfo.size());
        check("для звонков, интернета и сообщений", only.types.equals(Arrays.asList("voice", "data", "sms")), only.types);
        check("российский магазин", now.appStoreInfo.countryCode.equals(c.iso.toUpperCase()) && now.appStoreInfo.isCache && now.appStoreInfo.hasGms, now.appStoreInfo.countryCode);
        check("исходная анкета цела", was.carrierRegion.equals("25001") && was.simInfo.size() == 2 && was.appStoreInfo.countryCode.equals("RU"), was.carrierRegion);
        check("чужой магазин не трогаем", Region.form(form("NL", card("25001", "MTS", "voice"))).appStoreInfo.countryCode.equals("NL"), "изменился");
        now = Region.form(form(null));
        check("без карты и магазина", now.appStoreInfo == null && now.simInfo.size() == 1 && ((SimInfoModel) now.simInfo.get(0)).types.equals(Arrays.asList("default")), now.simInfo);
        now = Region.form(form("", new SimInfoModel("25001", "25001", "MTS", "MTS", false, null)));
        check("карта без назначения", ((SimInfoModel) now.simInfo.get(0)).types.equals(Arrays.asList("default")) && now.appStoreInfo.countryCode.isEmpty(), now.simInfo);

        // --- Меню
        start(sim("nl", "20408"), home, null);
        Activity screen = new Activity();
        Region.ask(screen);
        check("в списке авто, все страны и отказ", Sheet.rows.size() == Region.ALL.length + 2 && Sheet.now == 0, Sheet.rows);
        Sheet.run.accept(0);
        check("тот же выбор ничего не делает", Activity.done.isEmpty() && Context.kept.isEmpty(), Activity.done);
        Sheet.run.accept(2);
        check("выбор сохранён, TikTok перезапущен", Context.kept.get("region").equals(Region.ALL[1].iso) && Activity.done.equals(Arrays.asList("запуск", "закрыт 2", "закрыт 4", "закрыт 1")), Context.kept + " " + Activity.done);
        start(sim("nl", "20408"), home, Region.ALL[1].iso);
        Region.ask(screen);
        check("отмечена выбранная", Sheet.now == 2, Sheet.now);
        Sheet.run.accept(Sheet.rows.size() - 1);
        check("отказ сохраняется", Context.kept.get("region").equals("-"), Context.kept);
        start(sim("nl", "20408"), home, "-");
        Region.ask(screen);
        check("отмечен отказ", Sheet.now == Sheet.rows.size() - 1, Sheet.now);
        Sheet.run.accept(0);
        check("вернули авто", Context.kept.get("region").isEmpty(), Context.kept);
        start(sim("nl", "20408"), home, null);
        Context.full = true;
        Region.ask(screen);
        Sheet.run.accept(1);
        check("не сохранилось: говорим и не перезапускаем", Activity.done.isEmpty() && Toast.shown != null, Activity.done);

        // --- Справочник. Коды стран из списка МСЭ
        Map<String, String> codes = Map.of("kz", "401", "by", "257", "am", "283", "tr", "286");
        Set<String> names = new HashSet<>();
        for (Region.Country x : Region.ALL) check("справочник: " + x.name, x.operator.matches("[0-9]{5}") && x.operator.substring(0, 3).equals(codes.get(x.iso)) && !x.carrier.isEmpty() && names.add(x.name) && names.add(x.iso), x.operator);

        System.out.println(good + " из " + (good + bad));
        System.exit(bad == 0 ? 0 : 1);
    }
}
