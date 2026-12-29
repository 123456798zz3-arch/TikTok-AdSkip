package app.adskip;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.bytedance.tux.input.TuxTextView;
import com.ss.android.ugc.aweme.utils.ActivityStack;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Карточка в боковом меню профиля: сколько времени и рекламы сберёг мод и какую страну он называет TikTok. Стоит сразу под кошельком. */
public final class Card {
    /** Список групп в меню TikTok 48.3.3. */
    private static final int LIST = 0x7f0a6648;
    /** Так TikTok помечает линии между группами. Всё остальное он считает группами и по их числу ищет место для новых. */
    private static final String LINE = "divider";
    private static final List<String> WALLET = Arrays.asList("кошелек", "кошелёк", "баланс", "wallet", "balance", "гаманець", "әмиян", "hamyon");

    private Card() {}

    /** Меню создано. Группы TikTok добавляет в него позже и может перестроить, поэтому своё место проверяем после каждой раскладки. */
    public static void menu(View root) {
        try {
            View list = root == null ? null : root.findViewById(LIST);
            if (!(list instanceof LinearLayout)) {
                Log.say("меню профиля другое, карточки не будет");
                return;
            }
            Stats.open(root.getContext());
            LinearLayout groups = (LinearLayout) list;
            groups.addOnLayoutChangeListener((v, a, b, c, d, e, f, g, h) -> {
                try {
                    if (!placed(groups)) groups.post(() -> place(groups));
                } catch (RuntimeException x) {
                    Log.error("место карточки", x);
                }
            });
            groups.post(() -> place(groups));
        } catch (Throwable e) {
            Log.error("меню", e);
        }
    }

    private static View card(LinearLayout groups) {
        for (int i = 0; i < groups.getChildCount(); i++) if (groups.getChildAt(i).getTag(LIST) != null) return groups.getChildAt(i);
        return null;
    }

    /** Всё в списке, кроме карточки. */
    private static List<View> others(LinearLayout groups) {
        List<View> out = new ArrayList<>();
        for (int i = 0; i < groups.getChildCount(); i++) if (groups.getChildAt(i).getTag(LIST) == null) out.add(groups.getChildAt(i));
        return out;
    }

    /** Где стоять: после группы с кошельком и линии под ней, а если первой видна другая группа, то в самом верху. */
    private static int spot(List<View> others) {
        for (int i = 0; i < others.size(); i++) if (others.get(i).getVisibility() == View.VISIBLE && !divides(others.get(i))) {
            if (!wallet(others.get(i))) return 0;
            return i + 1 < others.size() && divides(others.get(i + 1)) ? i + 2 : i + 1;
        }
        return 0;
    }

    /** Линия, а не группа. Некоторым своим линиям TikTok метку не ставит. */
    private static boolean divides(View v) {
        return LINE.equals(v.getTag()) || !(v instanceof ViewGroup);
    }

    /** С каких сторон карточке нужны свои линии: 1 сверху, 2 снизу. */
    private static int lines(List<View> others, int at) {
        return (at > 0 && !divides(others.get(at - 1)) ? 1 : 0) + (at < others.size() && !divides(others.get(at)) ? 2 : 0);
    }

    private static boolean wallet(View v) {
        if (v instanceof TextView) return WALLET.contains(((TextView) v).getText().toString().trim().toLowerCase());
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) if (wallet(((ViewGroup) v).getChildAt(i))) return true;
        return false;
    }

    private static boolean placed(LinearLayout groups) {
        View v = card(groups);
        List<View> others = others(groups);
        int at = spot(others);
        return others.isEmpty() || v != null && groups.indexOfChild(v) == at && v.getTag(LIST).equals(lines(others, at));
    }

    private static void place(LinearLayout groups) {
        try {
            if (placed(groups)) return;
            View old = card(groups);
            if (old != null) groups.removeView(old);
            List<View> others = others(groups);
            int at = spot(others);
            groups.addView(build(groups, lines(others, at)), at, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        } catch (Throwable e) {
            Log.error("карточка", e);
        }
    }

    private static View build(LinearLayout groups, int lines) {
        Context c = groups.getContext();
        LinearLayout all = column(c);
        all.setTag(LINE);
        all.setTag(LIST, lines);
        View above = (lines & 1) == 0 ? null : line(groups), below = (lines & 2) == 0 ? null : line(groups), title = title(groups);
        if (above != null) all.addView(above);
        if (title != null) all.addView(title);
        LinearLayout card = column(c), box = new LinearLayout(c);
        box.setPadding(px(c, 16), px(c, 14), px(c, 12), px(c, 14));
        GradientDrawable back = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF2F6BFF, 0xFF7A4DFF});
        back.setCornerRadius(px(c, 16));
        card.setBackground(back);
        // По краям этого фона обрезается и подсветка нажатия на нижнюю строку.
        card.setClipToOutline(true);
        float large = size(c, 22, 26), little = size(c, 12, 14);
        TextView time = text(c, 13, 0xFFFFFFFF, large), saved = text(c, 41, 0xCCFFFFFF, little), count = text(c, 13, 0xFFFFFFFF, large), skipped = text(c, 41, 0xCCFFFFFF, little);
        saved.setText("сэкономлено");
        box.addView(pair(c, time, saved), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.15f));
        box.addView(pair(c, count, skipped), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        at.setMargins(px(c, 24), px(c, 6), px(c, 24), px(c, 12));
        card.addView(box);
        View thin = new View(c);
        thin.setBackgroundColor(0x33FFFFFF);
        LinearLayout.LayoutParams under = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, px(c, .5f)));
        under.leftMargin = px(c, 16);
        card.addView(thin, under);
        TextView country = text(c, 42, 0xFFFFFFFF, size(c, 14, 17));
        card.addView(country(c, country));
        all.addView(card, at);
        if (below != null) all.addView(below);
        Runnable show = () -> {
            int n = Stats.count();
            time.setText(Stats.words(Stats.time()));
            count.setText(String.format(java.util.Locale.ROOT, "%,d", n).replace(',', '\u00a0'));
            skipped.setText(Stats.label(n));
            country.setText(Region.label() + "  ›");
            fit(time, large);
            fit(count, large);
            fit(skipped, little);
        };
        show.run();
        box.addOnLayoutChangeListener((v, a, b, x, d, e, f, g, h) -> {
            if (x - a != g - e) box.post(show);
        });
        // Меню живёт столько же, сколько профиль. Числа обновляем, только пока оно есть на экране.
        all.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                show.run();
                Stats.watch(show);
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                Stats.watch(null);
            }
        });
        return all;
    }

    /** Строка под числами: какую страну видит TikTok. Нажатие открывает выбор. */
    private static View country(Context c, TextView now) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(px(c, 46));
        row.setPadding(px(c, 16), px(c, 6), px(c, 14), px(c, 6));
        TextView name = text(c, 41, 0xCCFFFFFF, size(c, 14, 17));
        name.setText("Страна");
        name.setEllipsize(TextUtils.TruncateAt.END);
        now.setPadding(px(c, 8), 0, 0, 0);
        row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        row.addView(now);
        StateListDrawable touch = new StateListDrawable();
        touch.addState(new int[]{android.R.attr.state_pressed}, new ColorDrawable(0x24FFFFFF));
        touch.addState(new int[0], new ColorDrawable(Color.TRANSPARENT));
        touch.setExitFadeDuration(180);
        row.setBackground(touch);
        row.setOnClickListener(v -> {
            try {
                Activity screen = screen(v.getContext());
                if (screen != null) Region.ask(screen);
            } catch (RuntimeException | LinkageError e) {
                Log.error("выбор страны", e);
            }
        });
        return row;
    }

    /** Экран, на котором стоит меню. У TikTok он бывает завёрнут в несколько слоёв. */
    private static Activity screen(Context c) {
        while (c instanceof ContextWrapper) {
            if (c instanceof Activity) return (Activity) c;
            c = ((ContextWrapper) c).getBaseContext();
        }
        return ActivityStack.getTopActivity();
    }

    private static LinearLayout pair(Context c, View top, View bottom) {
        LinearLayout v = column(c);
        v.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams at = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        at.topMargin = px(c, 2);
        at.rightMargin = px(c, 4);
        v.addView(bottom, at);
        return v;
    }

    private static LinearLayout column(Context c) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        return v;
    }

    /** Надпись шрифтом TikTok. Последняя цифра номера задаёт толщину: 1 обычный, 2 плотный, 3 жирный. Размер ставим свой. */
    private static TextView text(Context c, int font, int color, float size) {
        TextView v;
        try {
            TuxTextView own = new TuxTextView(c);
            own.setTuxFont(font);
            v = own;
        } catch (RuntimeException | LinkageError e) {
            Log.error("шрифт", e);
            v = new TextView(c);
        }
        v.setTextColor(color);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
        v.setMaxLines(1);
        return v;
    }

    /** С крупным шрифтом в настройках телефона растём, но не настолько, чтобы не поместиться. */
    private static float size(Context c, float sp, float most) {
        return Math.min(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, c.getResources().getDisplayMetrics()), px(c, most));
    }

    /** Уменьшает надпись, если она шире своего места: экран бывает узким, а число большим. */
    private static void fit(TextView v, float size) {
        int room = v.getWidth();
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX, size);
        float wide = v.getPaint().measureText(v.getText().toString());
        if (room > 0 && wide > room) v.setTextSize(TypedValue.COMPLEX_UNIT_PX, (float) Math.floor(size * room / wide));
    }

    /** Заголовок группы как у соседних: тот же шрифт, цвет и отступы. */
    private static View title(LinearLayout groups) {
        TextView from = null;
        for (int i = 0; i < groups.getChildCount() && from == null; i++) {
            View v = groups.getChildAt(i);
            if (v instanceof ViewGroup && ((ViewGroup) v).getChildCount() > 1 && ((ViewGroup) v).getChildAt(0) instanceof TextView) from = (TextView) ((ViewGroup) v).getChildAt(0);
        }
        if (from == null) return null;
        TextView v = text(groups.getContext(), 42, from.getCurrentTextColor(), from.getTextSize());
        v.setText("Пропуск рекламы");
        v.setLetterSpacing(from.getLetterSpacing());
        v.setPadding(from.getPaddingLeft(), from.getPaddingTop(), from.getPaddingRight(), from.getPaddingBottom());
        copy(from, v);
        return v;
    }

    /** Разделитель как у соседних групп. */
    private static View line(LinearLayout groups) {
        for (int i = 0; i < groups.getChildCount(); i++) {
            View from = groups.getChildAt(i);
            if (from instanceof ViewGroup || from instanceof TextView || from.getBackground() == null) continue;
            View v = new View(groups.getContext());
            Drawable.ConstantState look = from.getBackground().getConstantState();
            if (look == null) return null;
            v.setBackground(look.newDrawable());
            copy(from, v);
            return v;
        }
        return null;
    }

    private static void copy(View from, View to) {
        ViewGroup.LayoutParams p = from.getLayoutParams();
        to.setLayoutParams(p instanceof ViewGroup.MarginLayoutParams ? new LinearLayout.LayoutParams((ViewGroup.MarginLayoutParams) p) : new LinearLayout.LayoutParams(p));
    }

    private static int px(Context c, float dp) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, c.getResources().getDisplayMetrics()));
    }
}
