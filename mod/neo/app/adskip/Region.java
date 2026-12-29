package app.adskip;

import android.app.Activity;
import android.app.ActivityManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Process;
import android.os.SystemClock;
import android.telephony.SubscriptionManager;
import android.telephony.TelephonyManager;
import android.widget.Toast;
import com.bytedance.i18n.region.network.model.AppStoreInfo;
import com.bytedance.i18n.region.network.model.RequestModel;
import com.bytedance.i18n.region.network.model.SimInfoModel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;
import java.util.function.Supplier;

/**
 * Страна для TikTok. С марта 2022 года он сам, без всякой блокировки, показывает в России только старые ролики, а страну узнаёт
 * у телефона: по SIM-карте, оператору и настройкам системы. На эти вопросы вместо телефона отвечает мод и называет другую страну.
 * Делает он это, только когда телефон российский или человек сам выбрал страну. У остальных не меняется ничего.
 * Защитный модуль TikTok спрашивает телефон сам, и ему мод не мешает.
 */
public final class Region {
    static final class Country {
        final String name, iso, operator, carrier;

        Country(String name, String iso, String operator, String carrier) {
            this.name = name;
            this.iso = iso;
            this.operator = operator;
            this.carrier = carrier;
        }
    }

    /**
     * Первая стоит сама, когда телефон российский: там есть ролики на русском, и только с ней проверено, что лента оживает после
     * российской карты. Все четыре проверены 28.12.2026: сервер принимает их по карте, хотя интернет-адрес из другой страны.
     * Страны ЕС не годятся: там TikTok требует входа и показывает другие согласия.
     */
    static final Country[] ALL = {
        new Country("Казахстан", "kz", "40101", "Beeline KZ"),
        new Country("Беларусь", "by", "25701", "A1 BY"),
        new Country("Армения", "am", "28305", "Viva"),
        new Country("Турция", "tr", "28601", "TURKCELL"),
    };
    /** Настройка: пусто — мод решает сам, минус — страну не менять, иначе код страны. */
    static final String AUTO = "", OFF = "-";
    private static final String FILE = "adskip", KEY = "region", RUSSIA = "ru", CODE = "250";
    /** Карта после включения телефона просыпается не сразу, поэтому спрашиваем ещё. Когда уже видна другая страна, реже: вдруг карт две. */
    private static final long SOON = 3000, LATER = 60_000;
    private static final int SILENT = 0, FOREIGN = 1, RUSSIAN = 2;

    private static Context context;
    private static volatile String choice = AUTO;
    private static volatile boolean russian, failed, loaded;
    private static volatile long next, reread;

    private Region() {}

    // --- Вызовы из TikTok -------------------------------------------------

    /** Самое начало работы каждого процесса TikTok, раньше любых вопросов о стране. */
    public static void open(Context base) {
        try {
            context = base;
            now();
            Log.say("страна: " + about());
        } catch (Throwable e) {
            failed("начало", e);
        }
    }

    /** Страна карты, две буквы. */
    public static String country(String real) {
        if (RUSSIA.equalsIgnoreCase(real)) russian = true;
        return network(real);
    }

    /** Та же страна, но большими буквами: так TikTok ставит её в каждый запрос. Если Android на вопрос о карте ответил ошибкой, здесь пусто. */
    public static String region(String real) {
        if (RUSSIA.equalsIgnoreCase(real)) russian = true;
        Country c = now();
        return c == null ? real : c.iso.toUpperCase(Locale.ROOT);
    }

    /** Страна и оператор карты, пять цифр. */
    public static String operator(String real) {
        if (real != null && real.startsWith(CODE)) russian = true;
        return networkOperator(real);
    }

    /** Страна сети. По ней одной телефон российским не считаем: карта бывает чужой, а человек приехал в гости. */
    public static String network(String real) {
        Country c = now();
        return c == null ? real : c.iso;
    }

    /** Страна и оператор сети. */
    public static String networkOperator(String real) {
        Country c = now();
        return c == null ? real : c.operator;
    }

    /** Имя оператора, карты или сети. */
    public static String carrier(String real) {
        Country c = now();
        return c == null ? real : c.carrier;
    }

    /** Код страны из настроек системы, три цифры. Обычная подмена карты до него не достаёт. */
    public static String code(String real) {
        if (CODE.equals(real)) russian = true;
        Country c = now();
        return c == null ? real : c.operator.substring(0, 3);
    }

    /** Код страны в поле «номер телефона» при входе. Номер у человека свой, поэтому здесь нужна настоящая карта, а не названная нами страна. */
    public static String phone(String shown) {
        if (now() == null || context == null) return shown;
        try {
            TelephonyManager phone = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            String real = phone == null ? null : phone.getSimCountryIso();
            // Без карты TikTok сам возьмёт страну из языка телефона.
            return real == null ? "" : real;
        } catch (RuntimeException e) {
            failed("поле номера", e);
            return "";
        }
    }

    /** Анкета, по которой сервер при каждом запуске решает, какая у телефона страна. В ней все карты сразу, вторая бывает российской. */
    public static RequestModel form(RequestModel real) {
        try {
            Country c = now();
            if (c == null || real == null) return real;
            Set<Object> uses = new LinkedHashSet<>();
            if (real.simInfo != null) for (Object o : real.simInfo) if (((SimInfoModel) o).types != null) uses.addAll(((SimInfoModel) o).types);
            if (uses.isEmpty()) uses.add("default");
            SimInfoModel card = new SimInfoModel(c.operator, c.operator, c.carrier, c.carrier, false, new ArrayList<>(uses));
            AppStoreInfo shop = real.appStoreInfo;
            if (shop != null && RUSSIA.equalsIgnoreCase(shop.countryCode)) shop = new AppStoreInfo(c.iso.toUpperCase(Locale.ROOT), shop.isCache, shop.hasGms);
            return new RequestModel(c.operator, real.systemLanguage, real.locale, c.operator, c.operator, real.systemRegion, real.timezone, real.timezoneType, shop, real.vpnProxyInfo,
                real.scene, real.triggerMsgId, real.timestamp, real.locationSdkRequestModel, Collections.singletonList(card));
        } catch (Throwable e) {
            failed("анкета", e);
            return real;
        }
    }

    // --- Решение ----------------------------------------------------------

    /** Страна, которую сейчас называем. null: ничего не меняем. */
    private static Country now() {
        if (!loaded) try {
            load();
        } catch (RuntimeException e) {
            failed("настройки", e);
        }
        if (choice.equals(AUTO) && !russian) try {
            look();
        } catch (RuntimeException e) {
            failed("решение", e);
        }
        return !choice.equals(AUTO) ? find(choice) : russian ? ALL[0] : null;
    }

    /** Пока телефон после включения ни разу не разблокировали, настройки закрыты, и система отвечает ошибкой. Тогда читаем их позже. */
    private static void load() {
        long t = SystemClock.elapsedRealtime();
        if (context == null || t < reread) return;
        reread = t + SOON;
        String saved = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, AUTO);
        choice = OFF.equals(saved) || find(saved) != null ? saved : AUTO;
        loaded = true;
    }

    private static Country find(String iso) {
        for (Country c : ALL) if (c.iso.equals(iso)) return c;
        return null;
    }

    /** Один раз увидели Россию и до перезапуска ответ не меняем: иначе TikTok получал бы то одну страну, то другую. */
    private static void look() {
        long t = SystemClock.elapsedRealtime();
        if (context == null || t < next) return;
        next = t + SOON;
        int sim = SILENT, net = SILENT;
        try {
            TelephonyManager phone = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
            if (phone != null) for (TelephonyManager one : cards(phone)) {
                sim = Math.max(sim, Math.max(told(one::getSimCountryIso), told(one::getSimOperator)));
                net = Math.max(net, Math.max(told(one::getNetworkCountryIso), told(one::getNetworkOperator)));
            }
        } catch (RuntimeException e) {
            failed("карты", e);
        }
        // Решает карта, как и у самого TikTok. Без карты решает сеть, а на планшете без связи часовой пояс.
        int said = sim == SILENT ? net : sim;
        if (said != SILENT) next = t + LATER;
        if (said == RUSSIAN || said == SILENT && zone()) russian = true;
    }

    /** Один вопрос телефону. Планшет без связи отвечает на него ошибкой, это то же самое, что промолчать. */
    private static int told(Supplier<String> question) {
        try {
            String s = question.get();
            return s == null || s.isEmpty() ? SILENT : s.equalsIgnoreCase(RUSSIA) || s.startsWith(CODE) ? RUSSIAN : FOREIGN;
        } catch (RuntimeException e) {
            failed("карта", e);
            return SILENT;
        }
    }

    /** Телефон с двумя картами отвечает про каждую отдельно. */
    private static List<TelephonyManager> cards(TelephonyManager phone) {
        List<TelephonyManager> all = new ArrayList<>();
        all.add(phone);
        Set<Integer> ids = new LinkedHashSet<>();
        ids.add(SubscriptionManager.getDefaultDataSubscriptionId());
        ids.add(SubscriptionManager.getDefaultVoiceSubscriptionId());
        ids.add(SubscriptionManager.getDefaultSmsSubscriptionId());
        for (int id : ids) if (id != SubscriptionManager.INVALID_SUBSCRIPTION_ID) all.add(phone.createForSubscriptionId(id));
        return all;
    }

    private static boolean zone() {
        try {
            return RUSSIA.equalsIgnoreCase(android.icu.util.TimeZone.getRegion(TimeZone.getDefault().getID()));
        } catch (IllegalArgumentException e) {
            // Пояс вида GMT+3 ни к какой стране не относится.
            return false;
        }
    }

    /** Вопросов о стране сотни, поэтому об одной и той же беде пишем один раз. */
    private static void failed(String where, Throwable e) {
        if (failed) return;
        failed = true;
        Log.error("страна, " + where, e);
    }

    // --- Выбор человека ---------------------------------------------------

    /** Что написать в меню. */
    static String label() {
        Country c = now();
        return choice.equals(OFF) ? "не меняется" : c == null ? "авто" : choice.equals(AUTO) ? c.name + ", авто" : c.name;
    }

    /** Что написать в журнале и отчёте. */
    static String about() {
        Country c = now();
        return (choice.equals(AUTO) ? "решает мод, телефон " + (russian ? "российский" : "не российский") : "выбрана человеком") + ", TikTok видит " + (c == null ? "настоящую" : c.iso);
    }

    /** Список стран. Новая начинает действовать только после перезапуска: старую TikTok уже запомнил. */
    static void ask(Activity screen) {
        List<String> rows = new ArrayList<>(), keys = new ArrayList<>();
        rows.add("Авто (для России " + ALL[0].name + ")");
        keys.add(AUTO);
        for (Country c : ALL) {
            rows.add(c.name);
            keys.add(c.iso);
        }
        rows.add("Не менять");
        keys.add(OFF);
        Sheet.choose(screen, "Страна для TikTok", "В России TikTok показывает только старые ролики. Мод называет ему другую страну, и появляются новые. После выбора TikTok перезапустится.",
            rows, keys.indexOf(choice), i -> set(screen, keys.get(i)));
    }

    private static void set(Activity screen, String to) {
        if (to.equals(choice)) return;
        // Ждём записи: через мгновение этот процесс закончится.
        if (!(context == null ? screen : context).getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, to).commit()) {
            Log.say("страна не сохранилась");
            Toast.makeText(screen, "Не сохранилось. Проверь, есть ли на телефоне свободное место.", Toast.LENGTH_LONG).show();
            return;
        }
        restart(screen);
    }

    /** Закрывает все процессы TikTok и открывает его заново. */
    private static void restart(Activity screen) {
        Intent start = screen.getPackageManager().getLaunchIntentForPackage(screen.getPackageName());
        ComponentName main = start == null ? null : start.getComponent();
        if (main != null) screen.startActivity(Intent.makeRestartActivityTask(main));
        List<ActivityManager.RunningAppProcessInfo> all = screen.getSystemService(ActivityManager.class).getRunningAppProcesses();
        if (all != null) for (ActivityManager.RunningAppProcessInfo p : all) if (p.pid != Process.myPid() && p.uid == Process.myUid()) Process.killProcess(p.pid);
        Process.killProcess(Process.myPid());
    }
}
