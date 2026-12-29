package app.adskip;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Оценка прочитанного текста: похож ли он на рекламу. Кадры и время здесь не учитываются, только сами слова.
 * Точный перенос adwords.js. В образцах нет \d, \w, \s, \b и признака «без учёта регистра»: на Android они
 * захватывают буквы всех алфавитов, а в исходнике только латиницу. Поэтому наборы символов выписаны явно.
 * Общего изменяемого состояния нет, один объект могут читать несколько потоков.
 */
public class Words {
    /** Найденный признак. */
    public static final class Hit {
        public final String kind, id, key;
        public final double weight;

        Hit(String kind, String id, double weight, String key) {
            this.kind = kind;
            this.id = id;
            this.weight = weight;
            this.key = key;
        }
    }

    /** Сумма признаков. kinds — виды в порядке появления. */
    public static final class Score {
        public final double sum;
        public final List<Hit> hits;
        public final String brand;
        public final List<String> kinds;

        Score(double sum, List<Hit> hits, String brand, List<String> kinds) {
            this.sum = sum;
            this.hits = Collections.unmodifiableList(hits);
            this.brand = brand;
            this.kinds = Collections.unmodifiableList(kinds);
        }
    }

    // Кириллица и латиница на плашках выглядят одинаково, сеть их путает. Сводим обе к одному написанию.
    // Буквы заданы номерами: на вид их не различить.
    private static final String FROM = "0\u0430\u0432\u0441\u0435\u0451\u043d\u043a\u043c\u043e\u0440\u0442\u0445\u0443"
            + "\u03c6\u03d5\u03bb\u0456\u0457\u0439\u044a";
    private static final String TO = "oabceehkmoptxy\u0444\u0444\u043bii\u0438\u044c";

    // Названия сайтов и сервисов, которые покупают вставки в роликах. Первым стоит имя, под которым сообщаем о находке.
    private static final String[][] BRANDS = {
            {"rubup", "rubup"},
            {"natria", "natriavpn", "natria"},
            {"rustgrade", "rustgrade"},
            {"ruster", "ruster"},
            {"cobaltlab", "cobaltlab"},
            {"bigballs", "bigballs"},
            {"ggsel", "ggsel"},
            {"playerok", "playerok", "плеерок"},
            {"yoyo", "yoyomarket", "yoyo.market"},
            {"nuvra", "nuvravpn", "nuvra"},
            {"atom", "atomvpn"},
            {"beecase", "beecase"},
            {"topskin", "topskin"},
            {"",
                "funpay", "hellcase", "csgofast", "cs.money", "csgorun", "cscase", "casebattle", "skinport", "lis-skins",
                "lisskins", "tradeit.gg", "dmarket", "skinbaron", "csfail", "csgoempire", "csgoroll", "keydrop",
                "key-drop", "farmskins", "easydrop", "ezdrop", "cases4real", "ggdrop", "magicdrop", "forcedrop",
                "epicskins", "mostbet", "melbet", "1xbet", "1win", "pinup", "pin-up", "vavada", "fonbet", "winline",
                "betboom", "leonbets", "olimpbet", "pokerdom", "stake.com", "joycasino", "kupikod", "купикод", "steampay",
                "plati.market", "digiseller", "g2a.com", "kinguin", "eneba", "ggstandoff", "standoffcase", "donatov",
                "robuxshop", "aviasales", "raidshadowlegends", "nordvpn", "surfshark", "expressvpn"},
    };
    // Призыв или условие, которые вне рекламы почти не пишут.
    private static final String[] STRONG = {
            "промокод", "promocode", "usecode", "withcode", "активируй", "активировать", "фриспин", "freespin", "фрибет",
            "freebet", "кешбэк", "кэшбэк", "cashback", "фридеп", "бездепозит", "кдепозиту", "надепозит", "кпополнению",
            "припополнении", "квнесенной", "ссылкавоп", "ссылкавпроф", "ссылкавшапк", "ссылкавбио", "linkinbio",
            "кликниивзял", "кликнуливзял", "еженедельныидроп", "бесплатныикеис", "бесплатныекеис", "freecase",
            "открываикеис", "открытькеис", "робуксы", "robux", "гемыдеш", "пополнисteam", "пополнитьsteam",
            "пополнениеsteam", "пополнистим", "безкомиссии", "shopnow", "buynow", "getdeal", "claimnow", "playnow",
            "ordernow", "signup", "downloadnow", "installnow", "tryfree", "%off", "попервомузаказу", "напервыизаказ",
            "напервыйзаказ", "скиныcs", "скиныдеш", "купитьскин", "продаискин", "ставкинаспорт", "сделатьставку",
            "игратьвказино", "онлаинказино", "vpnсервис", "telegramбот", "обходблокир", "безограничениискор",
            "подключитьvpn", "включитьvpn", "скачатьvpn", "гарантиявозврат", "мгновеннаядоставк", "моментальнаядоставк",
            "заказатьседчас", "заказатьсеичас", "скачатьбесплатно", "попробоватьбесплатно", "деньгинакарту"
    };
    // Обычная рекламная кнопка. Слово встречается и в играх, и в речи.
    private static final String[] ACTION = {
            "забрать", "забирай", "улучшить", "апгреид", "upgrade", "claim", "получить", "купить", "заказать", "оформить",
            "скачать", "установить", "подключить", "попробовать", "участвовать", "перейти", "вмагазин", "пополнить",
            "крутить", "зарегистр", "записаться", "подробнее", "узнатьбольше", "продать", "включить", "играть", "выбрать",
            "открыть", "buy", "download", "install", "getit", "joinnow", "opennow", "learnmore"
    };
    private static final String[] TOPIC = {
            "бесплатн", "скидк", "бонус", "bonus", "дешев", "выгодн", "кеисы", "кеисов", "кеис", "cases", "дроп", "скины",
            "скинов", "skins", "vpn", "впн", "казино", "casino", "слоты", "рулетк", "джекпот", "jackpot", "розыгрыш",
            "giveaway", "депозит", "deposit", "донат", "аккаунты", "аккаунтов", "accounts", "маркет", "market", "доставк",
            "комисси", "подписк", "тариф", "кредит", "вклад", "курсы", "первыиурок", "пробн", "trial", "discount", "sale",
            "freeцase", "дебетов", "вподарок", "новичкам", "кошелек", "регистрац", "вывод", "выводи", "giftcard", "gamekeys", "ключи", "гемы", "steam", "рубл"
    };

    /** Пробелы, как их понимает JavaScript. */
    static final String WS = "\\t\\n\\x0B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF";
    private static final String S = "[" + WS + "]?";
    // U+0345 при сравнении без регистра равен букве йота, поэтому стоит рядом с буквами.
    // «р» и «тг» засчитываются только перед «_»: граница слова в исходнике кириллицу буквой не считает.
    private static final Pattern PRICE = Pattern.compile("(?:^|[^\\p{L}\\p{N}\\u0345])(?:[+\\-]?[0-9]{1,3}" + S + "%"
            + "|[0-9][0-9" + WS + ".,]{0,8}" + S + "(?:\u20bd|руб|\u20ac|\\$|р(?=_)|тг(?=_)|\u20b8)"
            + "|(?:\u20bd|\u20ac|\\$)" + S + "[0-9]|\\+" + S + "[0-9]{2,5})(?![\\p{L}0-9\\u0345])");
    private static final Pattern SITE = Pattern.compile("(?:^|[^@a-z0-9_.\\-])((?:[a-z0-9\\-]{3,}\\.)+(?:me|gg|ru|com|net|io|bot|cc|fun|org"
            + "|pro|su|online|site|store|shop|app|market|games?|bet|casino|vip|top|xyz|world|club|link))(?![a-z0-9_@])");
    // Значок перед именем бота часто не читается, поэтому длинное имя засчитываем и без «@».
    private static final Pattern BOT = Pattern.compile("(?:@" + S + "[a-z0-9_]{2,}|[a-z][a-z0-9_]{4,})_?bot(?![a-z0-9_])");
    private static final String[] OWN = {"tiktok", "youtube", "youtu.be", "instagram", "vk.com", "twitch", "minecraft",
            "google", "wikipedia", "capcut"};
    private static final Set<String> PLAIN = Collections.unmodifiableSet(new HashSet<>(Arrays.asList((
            "this that what when where then than with from your have will they them there here wait stop omg bruh "
            + "wtf lol part next time meanwhile later after before pause nope yeah okay hello thanks subscribe "
            + "follow like share meme cinema absolute level game over start loading error warning mission failed "
            + "passed wasted respect news live replay chapter episode hours minutes seconds round win lose winner "
            + "loser victory defeat boss final real fake true false good evil hero noob rare epic legendary common").split(" "))));

    // Те же списки в виде, пригодном для сравнения. Дальше они только читаются.
    private final List<String[]> brands = new ArrayList<>();
    private final String[] strong = prepare(STRONG), action = prepare(ACTION), topic = prepare(TOPIC);

    public Words() {
        for (String[] b : BRANDS) for (int i = 1; i < b.length; i++) brands.add(new String[] {b[0], skeleton(b[i])});
    }

    private static String[] prepare(String[] list) {
        String[] out = new String[list.length];
        for (int i = 0; i < list.length; i++) out[i] = skeleton(list[i]);
        return out;
    }

    /** Надпись без регистра, пробелов и знаков, в едином написании. */
    public static String skeleton(String s) {
        String t = s.toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder(t.length());
        for (int i = 0; i < t.length(); ) {
            int c = t.codePointAt(i);
            i += Character.charCount(c);
            if (!Character.isLetter(c) && !number(c) && "%+@.\u20bd\u20ac$".indexOf(c) < 0) continue;
            int at = FROM.indexOf(c);
            if (at >= 0) out.append(TO.charAt(at)); else out.appendCodePoint(c);
        }
        return out.toString();
    }

    private static boolean number(int c) {
        int kind = Character.getType(c);
        return kind == Character.DECIMAL_DIGIT_NUMBER || kind == Character.LETTER_NUMBER || kind == Character.OTHER_NUMBER;
    }

    private static String letters(String t) {
        StringBuilder out = new StringBuilder(t.length());
        for (int i = 0; i < t.length(); ) {
            int c = t.codePointAt(i);
            i += Character.charCount(c);
            if (Character.isLetter(c)) out.appendCodePoint(c);
        }
        return out.toString();
    }

    /** Строчные буквы только там, где это нужно образцам: латиница и буквы из «руб», «тг», «р». */
    static String fold(String s) {
        char[] out = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i), to = c;
            if (c >= 'A' && c <= 'Z') to = (char) (c + 32);
            else if (c == 'Р' || c == 'У' || c == 'Б' || c == 'Т' || c == 'Г') to = (char) (c + 32);
            else if (c == '\u1c84' || c == '\u1c85') to = 'т';
            if (to == c) continue;
            if (out == null) out = s.toCharArray();
            out[i] = to;
        }
        return out == null ? s : new String(out);
    }

    private static boolean space(char c) {
        return c == ' ' || c >= '\t' && c <= '\r' || c == '\u00a0' || c == '\u1680' || c >= '\u2000' && c <= '\u200a'
                || c == '\u2028' || c == '\u2029' || c == '\u202f' || c == '\u205f' || c == '\u3000' || c == '\ufeff';
    }

    private static String trim(String s) {
        int a = 0, b = s.length();
        while (a < b && space(s.charAt(a))) a++;
        while (b > a && space(s.charAt(b - 1))) b--;
        return s.substring(a, b);
    }

    /** Площадки, которые рекламой не считаем. */
    private static boolean own(String folded) {
        for (String x : OWN) if (folded.contains(x)) return true;
        return folded.endsWith("t.me");
    }

    // Одна неверная буква в длинном слове не должна его прятать.
    private static boolean near(String text, String key) {
        if (text.contains(key)) return true;
        int n = key.length();
        if (n < 7 || text.length() < n - 1 || n < 9 && text.indexOf(key.charAt(0)) < 0) return false;
        int[] row = new int[n + 1], prev = new int[n + 1];
        for (int j = 0; j <= n; j++) prev[j] = j;
        for (int i = 1; i <= text.length(); i++) {
            char c = text.charAt(i - 1);
            row[0] = 0;
            for (int j = 1; j <= n; j++)
                row[j] = Math.min(prev[j - 1] + (c == key.charAt(j - 1) ? 0 : 1), Math.min(prev[j], row[j - 1]) + 1);
            if (row[n] <= (n >= 11 ? 2 : 1)) return true;
            int[] swap = row;
            row = prev;
            prev = swap;
        }
        return false;
    }

    /** Признак рекламы в одной надписи или null. */
    public Hit line(String s) {
        Known k = know(s);
        if (!k.asked) {
            k.hit = find(s, k.key);
            k.asked = true;
        }
        return k.hit;
    }

    /** Что уже известно о надписи. Одна и та же строка стоит на многих кадрах, а разбор дорогой. */
    private static final class Known {
        final String key;
        boolean asked, weighed;
        Hit hit, name, verb;
        Boolean strange;
        /** Из чего состоит строка, для модели плашек. Число слов последнее. */
        String[] parts;

        Known(String text) {
            key = skeleton(text);
        }
    }

    private final Map<String, Known> known = new LinkedHashMap<String, Known>(512, .75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Known> old) {
            return size() > 3000;
        }
    };

    private Known know(String s) {
        Known k = known.get(s);
        if (k == null) known.put(s, k = new Known(s));
        return k;
    }

    private Hit find(String s, String t) {
        int size = t.length();
        if (size < 2) return null;
        String f = fold(s);
        boolean own = own(f);
        if (size >= 5 && !own && !trim(s).startsWith("@")) {
            String pure = null;
            for (String[] b : brands) {
                String key = b[1];
                boolean hit;
                if (key.length() < 7) {
                    if (pure == null) pure = letters(t);
                    hit = t.equals(key) || pure.equals(key) || t.contains(key) && size <= key.length() + 3;
                    // Ошибку чтения прощаем только в самом названии. Внутри длинной фразы похожее находится случайно.
                } else hit = t.contains(key) || size <= key.length() + 4 && near(t, key);
                if (hit) return new Hit("brand", b[0], 3, key);
            }
        }
        if (BOT.matcher(f).find()) return new Hit("bot", "", 2, "bot");
        for (String key : strong) if (near(t, key)) return new Hit("strong", "", 2, key);
        if (!own) {
            Matcher m = SITE.matcher(f);
            if (m.find() && !own(m.group(1))) return new Hit("site", "", 1.5, m.group(1));
        }
        // Кнопка — отдельная короткая надпись. В длинной фразе то же слово сказано по сюжету.
        for (String key : action) if (t.contains(key) && size <= key.length() + 4) return new Hit("action", "", 1, key);
        if (size <= 34) for (String key : topic) if (t.contains(key)) return new Hit("topic", "", .8, key);
        if (s.length() <= 30 && PRICE.matcher(f).find()) return new Hit("price", "", .5, "price");
        return null;
    }

    private static double cap(String kind) {
        switch (kind) {
            case "brand": case "strong": return 3;
            case "bot": return 2;
            case "site": case "action": return 1.5;
            case "topic": return 1.6;
            default: return .5;
        }
    }

    /** Считаем разные признаки. Одно слово, прочитанное в десяти кадрах, остаётся одним признаком. */
    public Score score(List<String> texts) {
        Map<String, Hit> seen = new LinkedHashMap<>();
        for (String s : texts) {
            Hit hit = line(s);
            if (hit != null && !seen.containsKey(hit.kind + hit.key)) seen.put(hit.kind + hit.key, hit);
        }
        List<Hit> hits = new ArrayList<>(seen.values());
        Map<String, Double> total = new LinkedHashMap<>();
        String brand = null;
        for (Hit h : hits) {
            Double old = total.get(h.kind);
            total.put(h.kind, (old == null ? 0 : old) + h.weight);
            if (brand == null && h.kind.equals("brand")) brand = h.id;
        }
        double sum = 0;
        for (Map.Entry<String, Double> e : total.entrySet()) sum += Math.min(cap(e.getKey()), e.getValue());
        return new Score(sum, hits, brand == null ? "" : brand, new ArrayList<>(total.keySet()));
    }

    /**
     * Есть ли повод искать рекламу. Проценты и суммы бывают в любом ролике: счёт, опрос, уровень заряда.
     * Сами по себе они не повод, а только усиливают другие слова.
     */
    public boolean telling(List<String> texts) {
        for (String s : texts) if (telling(s)) return true;
        return false;
    }

    boolean telling(String s) {
        Hit h = line(s);
        return h != null && !h.kind.equals("price");
    }

    private static int distance(String a, String b) {
        int n = b.length();
        int[] prev = new int[n + 1];
        for (int j = 0; j <= n; j++) prev[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int[] row = new int[n + 1];
            row[0] = i;
            for (int j = 1; j <= n; j++)
                row[j] = Math.min(prev[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1), Math.min(prev[j], row[j - 1]) + 1);
            prev = row;
        }
        return prev[n];
    }

    // Обычные английские слова: так подписаны меню игр и приложений. Название сервиса в словаре не встречается.
    private static final Set<String> ENGLISH = new HashSet<>(Arrays.asList(("breakthrough grok about above account action active again allow always amazing ammo angry animal another answer anyone "
            + "anything apply area armor army around arrow attack auto available away awesome baby back background "
            + "balance ball balls bank base basic battle beach bear beautiful because become before begin behind "
            + "believe below best better between bird birthday black block blocks blood blue board boat body bomb bonus "
            + "book books boots bottle bottom boys brain brave bread break bridge bright bring broken brother brown "
            + "build builder building bullet bullets burger business button cake call came camera cancel candy captain "
            + "card cards care cars case cases castle catch cats cause center chain chair challenge champion chance "
            + "change channel character chat cheap check cheese chest chicken child children choose city class classic "
            + "clean clear click climb clock close clothes cloud club code coffee coin coins cold collect color colour "
            + "combat combo come coming comment comments common community complete computer connect continue control "
            + "cook cool copy corner cost could count country course cover craft crafting crazy create creative creator "
            + "creeper critical cross crown cube current custom cute daily damage dance danger dark data date daughter "
            + "days dead deal dear death deck deep defence defense delete deliver desert design desk destroy detail "
            + "diamond diamonds died different difficult difficulty dinner direct disabled dislike distance dogs dollar "
            + "done door double down download dragon draw dream dress drink drive driver drop dude dungeon during each "
            + "early earth east easy edit effect effects eight either elite else emerald emergency empty enable enabled "
            + "enemy energy engine english enjoy enough enter equip equipment error escape even evening event events "
            + "ever every everyone everything exactly example except exit experience explore extra eyes face fact fail "
            + "fall family famous fans farm fast father favorite fear feel fight fighter figure file fill film find "
            + "fine finish fire first fish five flag flash floor flower focus follow follower followers following food "
            + "footage football force forest forever forget form format forward found four free fresh friday friend "
            + "friends frog front full funny future game gamer games gaming garden gate gear general getting ghost "
            + "giant gift girl girls give glass goal gold golden gone great green ground group grow guard guess guide "
            + "guitar guns guys hair half hand hands happen happy hard hate head headshot health hear heart hearts "
            + "heavy height help hide high history hold hole holiday home hope horror horse hospital hour house huge "
            + "human hundred hungry hunter hurt idea image important impossible improve information inside instant "
            + "inventory iron island item items jacket join joined joke jump jungle just keep keys kick kids kill "
            + "killed killer kills kind king kitchen knife knight know known lady land language large laser last latest "
            + "laugh launch lava leader leaderboard learn least leave left legend less letter level levels library life "
            + "light lightning limit line list listen little live lives loading local location lock locked login logout "
            + "long look looking loot lose lost lots loud love luck lucky lunch machine made magic magnet main make "
            + "male many maps march mark market master match material maximum maybe mean meat medium meet member memory "
            + "menu message metal middle might mine miner mini minimum minute miss missing mobile mode model modern "
            + "modes moment monday money monkey monster month moon more morning most mother mountain mouse mouth move "
            + "movie much muscle museum music must mystery name names nature near need never next nice night nine ninja "
            + "nobody noise none normal north nose note nothing notice number object ocean offline often okay once "
            + "online only open option options orange order other outside over owner pack page paid pain paint pants "
            + "paper parent park party pass password past path patient peace people perfect period person personal "
            + "phone photo physics piano pickaxe picture piece pilot pink pirate pixel place plan plane planet plant "
            + "plants play player players playing please plus point points police poor popular position possible potion "
            + "pound power powered present president press pretty previous price prince princess prison private prize "
            + "problem process profile program progress project protect public pull punch purple push quest question "
            + "quick quiet quite rabbit race radio rain rainbow ranch random range rank ranked rate reach read ready "
            + "real really reason receive record recovery refresh region release reload remember remote remove repair "
            + "repeat reply report request required rescue reset resource respawn rest restart result results resume "
            + "return revive reward rewards rich ride rifle right ring rise river road robot rock rocket roll room "
            + "rooms rope round royal rule rules runner safe said sand satisfying save saved scale scared scary scene "
            + "school science score screen script search season seat second seconds secret seed select selected self "
            + "sell send sensitivity serious server service session setting settings setup seven several shadow shape "
            + "share shared shark sharp sheep shield ship shirt shoes shoot shooter shop short shot shotgun should "
            + "shoulder show shower side sign signal silver similar simple simulation simulator since sing single "
            + "sister size skeleton skill skills skin skins skip skull sleep slot slots slow small smart smile smoke "
            + "smooth sniper snow social soft soldier solo some someone something song sorry soul sound source south "
            + "space spawn speak special speed spell spend spider spin splash sport spot spring sprint squad square "
            + "squid stage stairs stand star stars start station stats status stay steak steal steel step steve stick "
            + "still stock stone stop storage store storm story straight strange stream street strength strike strong "
            + "student stuff style success such sugar suggested summer sunday super support sure surprise survival "
            + "survive survivor sweet swim switch sword system table take talk tank target task teacher team teeth "
            + "television tell temple terrible test text than that their themselves thing things think third thirty "
            + "though thought thousand three throw thunder thursday ticket tiger time timer times tips title toast "
            + "today together toilet told tomorrow tonight tool tools tooth total touch tough tower towers town track "
            + "trade train training transfer trap travel treasure tree trees trick tried trouble truck true trust truth "
            + "tuesday turn turns tutorial twelve twenty twice type ultimate ultra uncle under understand union unit "
            + "units universe unknown unlimited unlock unlocked until update updated upgrade upload upper upset urban "
            + "used user username users using usually value vehicle version vertical very video videos view viewers "
            + "views village villager visit voice volume vote wagon walk walking wall walls want warrior washing watch "
            + "watching water wave waves weak weapon weapons wear weather wednesday week weekend weight weird welcome "
            + "well went were west wheel white whole whose wide wife wild will wind window windows wing winner winter "
            + "wire wish witch with without wizard wolf woman women wonder wood wooden word words work worker working "
            + "workshop world worry worse worst worth would write wrong yard year years yellow yesterday young your "
            + "yourself zero zombie zombies zone zoom ").split(" ")));

    /** Слово из словаря, в том числе обрезанное или с одной неверной буквой. */
    private static boolean english(String folded) {
        if (ENGLISH.contains(folded)) return true;
        int n = folded.length();
        for (String w : ENGLISH) {
            if (w.length() > n && w.contains(folded)) return true;
            if (n >= 6 && Math.abs(w.length() - n) < 2 && distance(folded, w) <= 1) return true;
        }
        return false;
    }

    /** Похоже на русское слово, прочитанное латинскими буквами: «YPOHA» вместо «УРОНА». */
    private static boolean twin(String s) {
        int own = 0;
        for (int i = 0; i < s.length(); i++) if (Character.isLetter(s.charAt(i)) && "ABCEHKMOPTXYaceokpxyu".indexOf(s.charAt(i)) < 0) own++;
        return own < 2;
    }

    /** Одно ли это название, если чтение ошиблось в части букв. */
    static boolean alike(String a, String b) {
        return a.contains(b) || b.contains(a) || distance(a, b) <= Math.max(a.length(), b.length()) * .4;
    }

    /** Одна и та же надпись, прочитанная с опечатками: не больше, чем в каждой третьей букве. */
    static boolean typo(String a, String b) {
        int longest = Math.max(a.length(), b.length());
        return Math.abs(a.length() - b.length()) * 3 <= longest && distance(a, b) * 3 <= longest;
    }

    /** Обрывок водяного знака TikTok или имени автора. */
    private static boolean watermark(String folded, List<String> handles) {
        if (distance(folded, "tiktok") <= 2) return true;
        for (String h : handles) if (alike(h, folded)) return true;
        return false;
    }

    // Слова на -ть, которые не глаголы.
    private static final Set<String> NOUNS = new HashSet<>(Arrays.asList(prepare(("опять пять девять десять память мать "
            + "кровать печать гладь рать знать стать треть сеть нить нефть плеть нуть суть путь ртуть муть жуть чуть").split(" "))));
    private static final String[] VERB = prepare(new String[] {"ать", "ять", "ить", "еть", "уть", "оть", "аться", "яться", "иться", "уться"});

    /**
     * Слабый признак: незнакомое название латиницей или кнопка с глаголом. Сам по себе ничего не значит, так подписаны и
     * игры, и субтитры. Засчитывается только на плашке, которая появилась, постояла на месте и пропала.
     */
    Hit weak(String s, List<String> handles) {
        Known k = know(s);
        if (!k.weighed) {
            String t = trim(s), f = fold(t);
            if (name(t) && t.length() >= 5 && !own(f) && !PLAIN.contains(f) && !twin(t) && !english(f)) k.name = new Hit("name", "", 1.5, skeleton(t));
            k.verb = verb(t);
            k.weighed = true;
        }
        return k.name != null && !watermark(fold(trim(s)), handles) ? k.name : k.verb;
    }

    private static Hit verb(String t) {
        if (t.length() > 24) return null;
        String[] parts = t.split("[" + WS + "]+");
        if (parts.length > 3) return null;
        String first = skeleton(parts[0]);
        if (first.length() < 5 || NOUNS.contains(first)) return null;
        for (String end : VERB) if (first.endsWith(end)) return new Hit("action", "", 1, skeleton(t));
        return null;
    }

    /** Те же баллы вместе со слабыми признаками плашки. */
    Score score(List<String> texts, Map<String, Hit> plate) {
        Score own = score(texts);
        if (plate.isEmpty()) return own;
        List<Hit> hits = new ArrayList<>(own.hits);
        boolean action = own.kinds.contains("action"), named = false;
        double sum = own.sum;
        for (String s : texts) {
            Hit h = plate.get(skeleton(s));
            if (h == null || line(s) != null || (h.kind.equals("name") ? named : action)) continue;
            if (h.kind.equals("name")) named = true; else action = true;
            hits.add(h);
            sum += h.weight;
        }
        List<String> kinds = new ArrayList<>();
        for (Hit h : hits) if (!kinds.contains(h.kind)) kinds.add(h.kind);
        return new Score(sum, hits, own.brand, kinds);
    }

    private static final Pattern HANDLE = Pattern.compile("@" + S + "[a-z0-9_]{3,}");

    /** Незнакомое название: слово латиницей, которого нет в словаре и которое не похоже на прочитанное с ошибкой русское. */
    boolean strange(String s) {
        Known k = know(s);
        if (k.strange == null) {
            String t = trim(s), f = fold(t);
            k.strange = name(t) && !own(f) && !PLAIN.contains(f) && !twin(t) && !english(f) && distance(f, "tiktok") > 2;
        }
        return k.strange;
    }

    /**
     * Из чего состоит плашка: начала слов, пары соседних слов и общие приметы вместо самих названий. По ним модель узнаёт
     * рекламную плашку, даже если такого бренда раньше не было. Имена из списка тоже прячем за общей приметой.
     */
    Set<String> tokens(List<Bounds.Line> lines) {
        Set<String> out = new java.util.LinkedHashSet<>();
        int count = 0;
        for (Bounds.Line l : lines) {
            Known k = know(l.text);
            if (k.parts == null) k.parts = parts(l.text);
            int n = k.parts.length - 1;
            out.addAll(Arrays.asList(k.parts).subList(0, n));
            if (l.y1 - l.y0 >= .045 && n > 0 && k.parts[n - 1].equals("#name")) out.add("#bigname");
            count += Integer.parseInt(k.parts[n]);
        }
        out.add(count <= 4 ? "#few" : count <= 10 ? "#some" : count <= 25 ? "#many" : "#page");
        return out;
    }

    private String[] parts(String text) {
        List<String> out = new ArrayList<>();
        String f = fold(text), last = null;
        Hit hit = line(text);
        if (BOT.matcher(f).find()) out.add("#bot");
        else if (HANDLE.matcher(f).find()) out.add("#at");
        Matcher m = SITE.matcher(f);
        if (m.find() && !own(m.group(1))) out.add("#site");
        if (PRICE.matcher(f).find()) out.add("#sum");
        int count = 0;
        if (hit != null && hit.kind.equals("brand") || strange(text)) {
            out.add("#name");
            count++;
        } else for (String word : f.split("[^\\p{L}\\p{N}]+")) {
            String k = skeleton(word);
            if (k.length() < 2) {
                last = null;
                continue;
            }
            count++;
            boolean number = Character.isDigit(k.charAt(0)) || k.charAt(0) == 'o' && word.charAt(0) == '0';
            String now = number ? "#num" : k.length() > 5 ? k.substring(0, 5) : k;
            out.add(now);
            if (last != null) out.add(last + "_" + now);
            last = now;
        }
        out.add("" + count);
        return out.toArray(new String[0]);
    }

    /** Призыв, разбитый на две строки: «КЛИКНУЛ» и под ним «И ВЗЯЛ НА». */
    boolean split(String above, String below) {
        if (line(above) != null || line(below) != null) return false;
        Hit h = line(above + " " + below);
        return h != null && h.kind.equals("strong");
    }

    /** Латинская буква, затем от 3 до 13 латинских букв, цифр, точек и дефисов. */
    private static boolean name(String s) {
        int n = s.length();
        if (n < 4 || n > 14) return false;
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            boolean letter = c >= 'A' && c <= 'Z' || c >= 'a' && c <= 'z';
            if (!letter && (i == 0 || !(c >= '0' && c <= '9') && c != '.' && c != '-')) return false;
        }
        return true;
    }
}
