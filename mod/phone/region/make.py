# make.py: из текущего кода мода делает проверочные копии mod/neo/app-region и mod/neo/src-region. Они пишут в журнал, какую страну видит
# сервер TikTok и что пришло в ленту: только счётчики по странам, языкам и годам. Страну и карту задаёт probe.sh, выбор в меню при этом не нужен.
# Запуск из корня исходников, дальше SRC=mod/neo/src-region bash mod/quick.sh mod/neo/app-region и bash mod/phone/region/probe.sh.
# Сервер помнит последнюю карту. Поэтому российскую карту со своего аккаунта не отправлять, а в конце проверки вызвать probe.sh "" nl
# (или свою страну: она дописана в список ниже) и вернуть обычную сборку.
import shutil,os
A,B='mod/neo/app-region','mod/neo/src-region'
for f,t in (('mod/neo/app',A),('mod/src',B)):
    if os.path.exists(t): shutil.rmtree(t)
    shutil.copytree(f,t)
def edit(p,*pairs):
    s=open(p,encoding='utf-8',newline='').read()
    for a,b in pairs:
        if s.count(a)!=1: raise SystemExit('%s: код изменился, поправьте make.py: %s'%(p,a.strip()[:80]))
        s=s.replace(a,b)
    open(p,'w',encoding='utf-8',newline='').write(s)
R=A+'/adskip/Region.java'
edit(R,
('    /** Настройка: пусто','    /** Своя страна: вернуть память сервера после проверки. */\n    private static final Country HOME = new Country("Нидерланды", "nl", "20408", "KPN");\n    /** Настройка: пусто'),
('    private Region() {}\n','''    private Region() {}

    /** Проба: телефон притворяется российским. */
    static boolean fake;

    static String prop(String key) {
        try {
            return (String) Class.forName("android.os.SystemProperties").getMethod("get", String.class).invoke(null, "debug.adskip." + key);
        } catch (ReflectiveOperationException e) {
            Log.error("проба", e);
            return "";
        }
    }

    /** Что сейчас думает о стране сам TikTok. */
    static String state() {
        StringBuilder out = new StringBuilder("карта " + call("X.03bo", "LJ") + ", op " + call("X.03bo", "LIZ"));
        try {
            Object manager = read(null, Class.forName("X.04aS"), "LIZJ");
            for (java.util.Map.Entry<?, ?> e : ((java.util.Map<?, ?>) read(manager, manager.getClass(), "LJI")).entrySet())
                out.append(", ").append(e.getKey()).append(' ').append(read(e.getValue(), e.getValue().getClass(), "LIZ")).append('/').append(read(e.getValue(), e.getValue().getClass(), "LIZIZ"));
        } catch (ReflectiveOperationException | RuntimeException e) {
            out.append(", регион не прочитан: ").append(e);
        }
        return out.toString();
    }

    private static Object read(Object from, Class<?> type, String field) throws ReflectiveOperationException {
        java.lang.reflect.Field f = type.getDeclaredField(field);
        f.setAccessible(true);
        return f.get(from);
    }

    /** Страна, которую приложение помнит с прошлого раза (op_region). Свойство op меняет её на ходу, пустое возвращает прежнюю. */
    static void memory() {
        Thread t = new Thread(() -> {
            Object was = null;
            for (; ; ) {
                try {
                    Thread.sleep(300);
                    java.lang.reflect.Field f = Class.forName("X.03bo").getDeclaredField("LIZIZ");
                    f.setAccessible(true);
                    String op = prop("op");
                    if (!op.isEmpty() && !op.equals(f.get(null))) {
                        if (was == null) was = f.get(null);
                        f.set(null, op);
                        Log.say("проба: помним страну " + op + ", было " + was);
                    } else if (op.isEmpty() && was != null) {
                        f.set(null, was);
                        was = null;
                        Log.say("проба: помним страну как раньше");
                    }
                } catch (ReflectiveOperationException | InterruptedException e) {
                    Log.error("проба", e);
                    return;
                }
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private static Object call(String type, String method) {
        try {
            return Class.forName(type).getMethod(method).invoke(null);
        } catch (ReflectiveOperationException e) {
            return e.getClass().getSimpleName();
        }
    }
'''),
('        try {\n            context = base;\n','        long since = System.nanoTime();\n        try {\n            context = base;\n'),
('            Log.say("страна: " + about());\n','            long spent = (System.nanoTime() - since) / 1000;\n            memory();\n            Log.say("страна: " + about() + ", решено за " + spent + " мкс");\n'),
('        choice = OFF.equals(saved)','        if (!prop("zone").isEmpty()) TimeZone.setDefault(TimeZone.getTimeZone(prop("zone")));\n        fake = prop("sim").equals("ru");\n        if (!prop("region").isEmpty()) saved = prop("region").replace("auto", AUTO);\n        choice = OFF.equals(saved)'),
('    public static String country(String real) {\n','    public static String country(String real) {\n        if (fake) real = "ru";\n'),
('    public static String region(String real) {\n','    public static String region(String real) {\n        if (fake && real.isEmpty()) real = "RU";\n'),
('    public static String operator(String real) {\n','    public static String operator(String real) {\n        if (fake) real = "25001";\n'),
('    public static String network(String real) {\n','    public static String network(String real) {\n        if (fake) real = "ru";\n'),
('    public static String networkOperator(String real) {\n','    public static String networkOperator(String real) {\n        if (fake) real = "25001";\n'),
('            String real = phone == null ? null : phone.getSimCountryIso();\n','            String real = fake ? "ru" : phone == null ? null : phone.getSimCountryIso();\n            Log.say("проба: поле номера, вместо " + shown + " настоящая «" + real + "»");\n'),
('    public static String carrier(String real) {\n','    public static String carrier(String real) {\n        if (fake) real = "MTS RUS";\n'),
('    public static String code(String real) {\n','    public static String code(String real) {\n        if (fake) real = "250";\n'),
('            Country c = now();\n            if (c == null || real == null) return real;\n','''            Country c = now();
            if (real != null) Log.say("проба: анкета, повод " + real.scene + ", коды настоящие «" + real.carrierRegion + "» «" + real.mccMnc + "», магазин " + (real.appStoreInfo == null ? null : real.appStoreInfo.countryCode) + ", называем " + (c == null ? "настоящую" : c.iso));
            if (c == null || real == null) return real;
'''),
('    private static Country find(String iso) {\n','    private static Country find(String iso) {\n        if (iso.equals(HOME.iso)) return HOME;\n'),
('        if (context == null || t < next) return;\n','        if (context == null || t < next) return;\n        if (fake) {\n            russian = true;\n            return;\n        }\n'))
edit(B+'/app/adskip/Feed.java',('        s.log(route, splash);\n    }\n\n    /** В «Подписках»','''        s.log(route, splash);
        if (route.equals("fyp")) look(page.getItems());
    }

    private static final java.util.Map<String, Integer> WHERE = new java.util.TreeMap<>(), WHEN = new java.util.TreeMap<>(), WORDS = new java.util.TreeMap<>();
    private static int seen, fresh;

    /** Проба: счётчики по странам, языкам и годам. */
    private static void look(List items) {
        if (items == null) return;
        for (Object o : items) if (o instanceof Aweme) try {
            long t = (Long) o.getClass().getMethod("getCreateTime").invoke(o);
            seen++;
            if (System.currentTimeMillis() / 1000 - t < 60L * 86400) fresh++;
            WHERE.merge(String.valueOf(o.getClass().getMethod("getRegion").invoke(o)), 1, Integer::sum);
            WORDS.merge(String.valueOf(o.getClass().getMethod("getDescLanguage").invoke(o)), 1, Integer::sum);
            WHEN.merge(new java.text.SimpleDateFormat("yyyy", java.util.Locale.ROOT).format(new java.util.Date(t * 1000)), 1, Integer::sum);
        } catch (ReflectiveOperationException e) {
            Log.i(TAG, "проба: " + e);
        }
        Log.i(TAG, "проба: роликов " + seen + ", моложе двух месяцев " + fresh + ", годы " + WHEN + ", страны " + WHERE + ", языки " + WORDS + "; " + Region.state());
    }

    /** В «Подписках»'''))
print('готово:',A,B)
