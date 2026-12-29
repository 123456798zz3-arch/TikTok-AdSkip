package app.adskip.setup;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.Arrays;

/** Один экран: что сейчас происходит и одна кнопка со следующим шагом. */
public final class Main extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView text;
    private ProgressBar bar;
    private Button button;
    private boolean visible, waiting;
    private long asked, back;
    /** Сколько ждать после закрытия вопроса, прежде чем предложить показать его снова. */
    private static final long PATIENCE = 20_000;

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        int side = dp(28);
        box.setPadding(side, side, side, side);
        TextView title = new TextView(this);
        title.setText("TikTok AdSkip");
        title.setTextSize(28);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.WHITE);
        title.setGravity(Gravity.CENTER);
        text = new TextView(this);
        text.setTextSize(17);
        text.setTextColor(0xFFC7C7CC);
        text.setGravity(Gravity.CENTER);
        text.setLineSpacing(0, 1.2f);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        button = new Button(this);
        button.setAllCaps(false);
        button.setTextSize(18);
        button.setTextColor(Color.WHITE);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(0xFFE8304F);
        shape.setCornerRadius(dp(14));
        button.setBackground(shape);
        LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        line.topMargin = dp(20);
        LinearLayout.LayoutParams tall = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(54));
        tall.topMargin = dp(28);
        box.addView(title);
        box.addView(text, line);
        box.addView(bar, line);
        box.addView(button, tall);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(0xFF121214);
        scroll.setFitsSystemWindows(true);
        scroll.addView(box);
        setContentView(scroll);
    }

    private int dp(int n) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, n, getResources().getDisplayMetrics()));
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        // Вернулись из настроек с разрешением: продолжаем сами.
        if (waiting && getPackageManager().canRequestPackageInstalls()) Install.start(this);
        waiting = false;
        back = SystemClock.elapsedRealtime();
        Install.resume(this);
        handler.removeCallbacksAndMessages(null);
        refresh();
    }

    @Override
    protected void onPause() {
        visible = false;
        handler.removeCallbacksAndMessages(null);
        super.onPause();
    }

    private void refresh() {
        if (!visible) return;
        draw();
        handler.postDelayed(this::refresh, 300);
    }

    private void draw() {
        Install.State s = Install.state;
        // Вопрос уже показан. Пока телефон работает или мог только что получить ответ, второй раз не спрашиваем.
        if (s == Install.State.CONFIRM && asked == Install.session
            && (Install.running(this) || SystemClock.elapsedRealtime() - back < PATIENCE)) s = Install.State.INSTALLING;
        if (s == Install.State.INSTALLING && Install.lost(this) && SystemClock.elapsedRealtime() - back > PATIENCE && Install.state != Install.State.DONE) {
            Install.fail("Телефон закрыл установку. Попробуй снова.");
            s = Install.state;
        }
        boolean busy = s == Install.State.COPYING || s == Install.State.INSTALLING;
        if (busy) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        bar.setVisibility(busy ? View.VISIBLE : View.GONE);
        bar.setIndeterminate(s == Install.State.INSTALLING);
        if (s == Install.State.COPYING) {
            bar.setProgress(Install.percent);
            show("Готовлю файлы: " + Install.percent + "%\nНе закрывай это окно.", null, null);
        } else if (s == Install.State.INSTALLING) {
            show("Телефон проверяет и устанавливает TikTok. Обычно это до минуты.\nНе закрывай это окно.", null, null);
        } else if (s == Install.State.CONFIRM) {
            // Вопрос системы показываем один раз сами, дальше по кнопке.
            Intent q = Install.question;
            show("Подтверди установку в окне телефона.", "Показать окно ещё раз", this::confirm);
            if (q != null && asked != Install.session) confirm();
        } else if (s == Install.State.DONE) {
            show("Готово. Войди в свой аккаунт и пользуйся.\n\nЭтот установщик можно удалить. TikTok из Google Play не обновляй: обновление не встанет.", "Открыть TikTok", this::open);
        } else if (!Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a")) {
            show("Этот телефон не подходит: нужен 64-битный процессор ARM.", null, null);
        } else if (Install.foreign(this)) {
            show("Сейчас стоит обычный TikTok. Вместе они не живут, его нужно удалить.\n\nСначала сохрани черновики: они хранятся только в телефоне и пропадут. Аккаунт, подписки и опубликованные видео останутся.",
                "Удалить обычный TikTok", this::delete);
        } else if (s == Install.State.FAILED) {
            show(Install.problem, "Попробовать снова", this::install);
        } else {
            show("TikTok без рекламы и эфиров в ленте. Реклама внутри роликов пропускается сама.\n\nЭто неофициальная изменённая версия. Нужно около 2 ГБ свободного места.",
                Install.installed(this) ? "Обновить" : "Установить", this::install);
        }
    }

    private void show(String words, String action, Runnable run) {
        if (!words.contentEquals(text.getText())) text.setText(words);
        button.setVisibility(action == null ? View.GONE : View.VISIBLE);
        if (action != null && !action.contentEquals(button.getText())) button.setText(action);
        button.setOnClickListener(run == null ? null : v -> run.run());
    }

    private void install() {
        if (getFilesDir().getUsableSpace() < Install.size(this) * 2) {
            Install.fail("Не хватает места. Освободи примерно 2 ГБ и попробуй снова.");
            draw();
            return;
        }
        if (!getPackageManager().canRequestPackageInstalls()) {
            waiting = true;
            go(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())),
                "Разреши этому приложению установку в настройках телефона: «Установка неизвестных приложений».");
            return;
        }
        Install.start(this);
        draw();
    }

    private void confirm() {
        asked = Install.session;
        Intent q = Install.question;
        if (q != null) go(q, "Телефон не показал окно установки.");
    }

    private void delete() {
        go(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + Install.TARGET)), "Удали TikTok вручную, потом вернись сюда.");
    }

    private void open() {
        Intent i = getPackageManager().getLaunchIntentForPackage(Install.TARGET);
        if (i == null) Install.fail("TikTok не найден. Попробуй установить снова.");
        else go(i, "TikTok не открылся. Открой его значком на экране телефона.");
    }

    private void go(Intent i, String otherwise) {
        try {
            startActivity(i);
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.e(Install.TAG, "экран не открылся", e);
            Install.fail(otherwise);
        }
    }
}
