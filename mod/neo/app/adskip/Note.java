package app.adskip;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.ss.android.ugc.aweme.utils.ActivityStack;
import java.util.function.BooleanSupplier;

/** Короткое сообщение поверх ролика с одной кнопкой, тихая кнопка на паузе и ход сохранения. Работает только в главном потоке. */
final class Note {
    private static final long STAYS = 3500, QUIET = 6000, LONGER = 5000, GLANCE = 250;
    /** О чём сообщение: ни о чём, о ролике на экране, кнопка на паузе, ход сохранения, итог сохранения. */
    private static final int NONE = 0, CLIP = 1, HINT = 2, GOING = 3, DONE = 4;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Runnable HIDE = Note::hide;
    private static View shown;
    /** Слова о ходе сохранения: их меняем на месте. */
    private static TextView words;
    private static int kind;
    private static long until;

    private Note() {}

    static void show(Activity a, String text, String action, Runnable run) {
        put(a, line(a, text, action, run), 1, STAYS, CLIP);
    }

    /** Ход сохранения. Слова меняются на месте, а «Реклама пропущена» важнее: пока она на экране, ход подождёт. */
    static void going(Activity a, String text, Runnable cancel) {
        if (kind == GOING && words.getRootView() == a.getWindow().getDecorView()) {
            words.setText(text);
            stay(STAYS);
            return;
        }
        if (kind == CLIP || kind == DONE) return;
        LinearLayout box = line(a, text, "Отмена", cancel);
        if (!put(a, box, 1, STAYS, GOING)) return;
        words = (TextView) box.getChildAt(0);
        // Чтобы плашка не дёргалась, пока растёт число.
        words.setMinWidth(Math.round(words.getPaint().measureText("Скачиваю… 100 %")) + words.getPaddingLeft() + words.getPaddingRight());
    }

    /** Итог сохранения. К ролику на экране он не относится, поэтому листание его не убирает. action и run могут быть null. */
    static void done(String text, String action, Runnable run) {
        if (kind == CLIP) {
            after("итог сохранения", () -> done(text, action, run));
            return;
        }
        Activity a = ActivityStack.getTopActivity();
        if (a != null) put(a, line(a, text, action, run), 1, LONGER, DONE);
    }

    private static LinearLayout line(Activity a, String text, String action, Runnable run) {
        LinearLayout box = new LinearLayout(a);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackground(back(a, 0xD9202124, 22));
        TextView label = text(a, text, Color.WHITE, 14);
        label.setPadding(px(a, 16), 0, px(a, action == null ? 16 : 4), 0);
        box.addView(label);
        if (action == null) return box;
        TextView button = text(a, action, 0xFF7FD6FF, 14);
        button.setPadding(px(a, 10), 0, px(a, 16), 0);
        button.setMinHeight(px(a, 44));
        button.setGravity(Gravity.CENTER);
        button.setOnClickListener(v -> {
            hide();
            run.run();
        });
        box.addView(button);
        // На узком экране и с крупным шрифтом слова уступают место кнопке.
        button.measure(0, 0);
        label.setMaxWidth(a.getResources().getDisplayMetrics().widthPixels - px(a, 24) - button.getMeasuredWidth());
        return box;
    }

    /** Повторить, когда сообщение на экране достоит. */
    private static void after(String what, Runnable run) {
        MAIN.postDelayed(() -> {
            try {
                run.run();
            } catch (RuntimeException | LinkageError e) {
                Log.error(what, e);
            }
        }, Math.max(0, until - SystemClock.uptimeMillis()) + 100);
    }

    /** Неброская кнопка на паузе. Сообщение с «Вернуть» важнее, поэтому ждёт, пока оно уйдёт. */
    static void hint(Activity a, String text, BooleanSupplier needed, Runnable run) {
        if (!needed.getAsBoolean()) return;
        if (shown != null && kind != HINT) {
            after("кнопка на паузе", () -> hint(a, text, needed, run));
            return;
        }
        // Сама плашка низкая, а нажать можно на всю высоту строки.
        FrameLayout box = new FrameLayout(a);
        TextView label = text(a, text, Color.WHITE, 13);
        label.setGravity(Gravity.CENTER);
        label.setPadding(px(a, 14), 0, px(a, 14), 0);
        label.setBackground(back(a, 0xEB202124, 16));
        box.addView(label, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(a, 32), Gravity.CENTER));
        box.setOnClickListener(v -> {
            hide();
            run.run();
        });
        put(a, box, .92f, QUIET, HINT);
        watch(box, needed);
    }

    /** TikTok не сообщает, что с ролика ушли на другую страницу. Поэтому сами проверяем, нужна ли ещё кнопка. */
    private static void watch(View box, BooleanSupplier needed) {
        MAIN.postDelayed(() -> {
            if (shown != box) return;
            boolean stays = false;
            try {
                stays = needed.getAsBoolean();
            } catch (RuntimeException | LinkageError e) {
                Log.error("кнопка на паузе", e);
            }
            if (stays) watch(box, needed);
            else hide();
        }, GLANCE);
    }

    /** Ответ: сообщение на экране. */
    private static boolean put(Activity a, View box, float alpha, long stays, int about) {
        hide();
        if (a.isFinishing() || a.isDestroyed()) return false;
        View root = a.getWindow().getDecorView();
        if (!(root instanceof ViewGroup)) return false;
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, px(a, 44),
            Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        // Ниже вкладок ленты и в стороне от кнопок справа и подписи внизу.
        at.topMargin = px(a, 104);
        box.setAlpha(0);
        ((ViewGroup) root).addView(box, at);
        box.animate().alpha(alpha).setDuration(180);
        shown = box;
        kind = about;
        stay(stays);
        return true;
    }

    private static void stay(long ms) {
        until = SystemClock.uptimeMillis() + ms;
        MAIN.removeCallbacks(HIDE);
        MAIN.postDelayed(HIDE, ms);
    }

    /** Ролик пошёл дальше: кнопка паузы больше не нужна, а сообщение пусть достоит. */
    static void resumed() {
        if (kind == HINT) hide();
    }

    /** Лента перелистнута: сообщение о прошлом ролике больше не нужно. */
    static void left() {
        if (kind == CLIP || kind == HINT) hide();
    }

    static void hide() {
        MAIN.removeCallbacks(HIDE);
        View old = shown;
        shown = null;
        words = null;
        kind = NONE;
        if (old != null && old.getParent() instanceof ViewGroup) ((ViewGroup) old.getParent()).removeView(old);
    }

    private static GradientDrawable back(Activity a, int color, float radius) {
        GradientDrawable back = new GradientDrawable();
        back.setColor(color);
        back.setCornerRadius(px(a, radius));
        back.setStroke(Math.max(1, px(a, .5f)), 0x33FFFFFF);
        return back;
    }

    private static TextView text(Activity a, String text, int color, int size) {
        TextView v = new TextView(a);
        v.setText(text);
        v.setTextColor(color);
        v.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        v.setSingleLine();
        return v;
    }

    private static int px(Activity a, float dp) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, a.getResources().getDisplayMetrics()));
    }
}
