package app.adskip;

import android.content.res.Resources;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import com.ss.android.ugc.aweme.feed.model.Aweme;
import com.ss.android.ugc.aweme.share.improve.pkg.AwemeSharePackage;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

/**
 * Кнопка «Без водяного знака» в листе «Поделиться»: первая в нижнем ряду, с тем же кружком и той же стрелкой, что у «Скачать» самого TikTok.
 * Меню по долгому нажатию TikTok собирает из тех же кнопок, там она стоит строкой.
 * Кнопку ряда TikTok описывает интерфейсом X.0wlM. Имя с цифры в Java не написать, поэтому кнопку делает Proxy.
 * Методы зовёт код TikTok, поэтому ни одна ошибка наружу не выходит.
 */
public final class Share {
    /** Имя кнопки. Оно есть в списке самого TikTok, и по нему он рисует кружок. */
    static final String KEY = "save_no_watermark", LABEL = "Без водяного знака";
    /** Картинки и подпись кнопки «Скачать» из файлов TikTok 48.3.3. Подпись нужна там, где TikTok берёт её только по номеру. */
    private static final int THIN = 0x7f0101ca, BOLD = 0x7f0101cb, NAME = 0x7f113259;
    private static final String WIDE = "Без водяного", REST = "знака", LINE = "Скачать без водяного знака";
    /** Ширина кнопки у TikTok, в dp. */
    private static final int ROOM = 64;

    private Share() {}

    /** TikTok собрал лист. Если он про ролик и ряд кнопок в нём есть, ставим свою первой. */
    public static void sheet(Object sheet) {
        try {
            Class<?> type = sheet.getClass();
            Object about = type.getField("LJIJJ").get(sheet);
            Aweme a = about instanceof AwemeSharePackage ? ((AwemeSharePackage) about).aweme : null;
            Field row = type.getField("LJFF");
            List<?> buttons = (List<?>) row.get(sheet);
            if (a == null || buttons == null || buttons.isEmpty() || !Pick.able(a)) return;
            List<Object> all = new ArrayList<>(buttons.size() + 1);
            all.add(button(a, type.getClassLoader()));
            all.addAll(buttons);
            row.set(sheet, all);
            shift(type.getField("LJI"), sheet);
        } catch (Throwable e) {
            Log.error("кнопка загрузки", e);
        }
    }

    /** Меню делится на группы по номерам строк, с которых они начинаются. Наша строка встала первой, поэтому все следующие начала сдвигаем на одну. */
    static void shift(Field starts, Object sheet) throws IllegalAccessException {
        List<?> old = (List<?>) starts.get(sheet);
        if (old == null || old.isEmpty()) return;
        List<Object> next = new ArrayList<>(old.size());
        for (Object n : old) next.add(n instanceof Integer && (Integer) n > 0 ? (Object) ((Integer) n + 1) : n);
        // Поле final, без этого его не поменять.
        starts.setAccessible(true);
        starts.set(sheet, next);
    }

    private static Object button(Aweme a, ClassLoader loader) throws ClassNotFoundException {
        InvocationHandler reply = (self, m, in) -> {
            try {
                return answer(self, m, in, a);
            } catch (Throwable e) {
                Log.error("кнопка загрузки, " + m.getName(), e);
                return nothing(m.getReturnType());
            }
        };
        return Proxy.newProxyInstance(loader, new Class<?>[]{Class.forName("X.0wlM", false, loader)}, reply);
    }

    /** Ответы те же, что у «Скачать». О чём здесь не сказано, на то и она отвечает «нет», ноль или ничего. */
    static Object answer(Object self, Method m, Object[] in, Aweme a) throws ReflectiveOperationException {
        ClassLoader loader = m.getDeclaringClass().getClassLoader();
        switch (m.getName()) {
            case "key":
            case "toString":
                return KEY;
            case "label":
                return LABEL;
            case "enable":
            case "LJJIFFI": // Закрыть ли лист после нажатия.
                return true;
            case "LJIIJJI":
                return THIN;
            case "LJFF":
                return BOLD;
            case "LJJLIIIJJI":
                return NAME;
            case "LJI":
                return 100;
            case "LJIIJ":
                return -1f;
            case "LJJII":
                return "";
            case "LJII":
                return Class.forName("X.0wkw", true, loader).getField("ShareButton").get(null);
            case "LJJIJ":
                return Class.forName("X.11v5", true, loader).getField("NORMAL").get(null);
            case "LJJJZ": // Цвет стрелки: он зависит от вида листа и темы.
                return Class.forName("X.0wlO", true, loader).getMethod("LIZJ", m.getParameterTypes()).invoke(null, in);
            case "LJJIZ":
                write((TextView) in[0]);
                return null;
            case "LJJIIZ": // Нажатие. Обычно приходит первое, остальные три TikTok зовёт изнутри своих кнопок.
            case "LJJIJIIJI":
            case "LJJIJL":
            case "LJIJJLI":
                Save.start(a);
                return null;
            case "equals":
                return self == in[0];
            case "hashCode":
                return System.identityHashCode(self);
            default:
                return nothing(m.getReturnType());
        }
    }

    private static Object nothing(Class<?> type) {
        return type == boolean.class ? (Object) false : type == int.class ? (Object) 0 : type == float.class ? (Object) 0f : null;
    }

    /** Под кружком подпись длиннее соседних: чуть мельче она встаёт в две строки, и слова не рвутся. В меню она идёт строкой, там места много. */
    private static void write(TextView v) {
        if ((v.getGravity() & Gravity.HORIZONTAL_GRAVITY_MASK) != Gravity.CENTER_HORIZONTAL) {
            v.setText(LINE);
            return;
        }
        SpannableString text = new SpannableString(WIDE + "\n" + REST);
        float fits = room(v) / v.getPaint().measureText(WIDE);
        if (fits < 1) text.setSpan(new RelativeSizeSpan(Math.max(.6f, fits * .98f)), 0, text.length(), Spanned.SPAN_INCLUSIVE_INCLUSIVE);
        v.setText(text);
    }

    /** Сколько места у подписи, в точках. Кнопка ещё не разложена, поэтому смотрим ширину, которую ей задали. */
    private static float room(TextView v) {
        View at = v;
        while (at != null) {
            ViewGroup.LayoutParams size = at.getLayoutParams();
            if (size != null && size.width > 0) return size.width - v.getPaddingLeft() - v.getPaddingRight();
            at = at.getParent() instanceof View ? (View) at.getParent() : null;
        }
        return ROOM * Resources.getSystem().getDisplayMetrics().density;
    }
}
