package app.adskip.setup;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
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

/** Один экран: что сейчас происходит, главная кнопка со следующим шагом и под ней, если есть выбор, ещё одна или две. */
public final class Main extends Activity {
    private static final int FILE = 1, DELETE = 2, NOTES = 3;
    private static final String WAIT = "Телефон проверяет и устанавливает TikTok. Обычно это минута-другая.\nНе закрывай это окно.";
    /** Окно на виду. Если нет, о следующем шаге человеку скажет уведомление. */
    static volatile boolean visible;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Button[] buttons = new Button[3];
    private TextView text;
    private ProgressBar bar;
    /** permit: объясняем, зачем разрешение на установку, и ждём его. self: человек качает файл сам. kept: телефон не дал удалить TikTok. */
    private boolean permit, self, kept, builtin;
    private long back;
    private Recipe recipe;
    private Install.There there = Install.There.NOTHING;
    private Install.State last;
    private int build;

    private static final class Act {
        final String name;
        final Runnable run;

        Act(String name, Runnable run) {
            this.name = name;
            this.run = run;
        }
    }

    @Override
    protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        recipe = Install.recipe(this);
        // Android 11 закрывает установщик, когда человек даёт ему разрешение.
        permit = saved != null && saved.getBoolean("permit");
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
        LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        line.topMargin = dp(20);
        box.addView(title);
        box.addView(text, line);
        box.addView(bar, line);
        for (int i = 0; i < buttons.length; i++) {
            buttons[i] = i == 0 ? button(Color.WHITE, 0xFFE8304F) : button(0xFFC7C7CC, 0xFF26262A);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            p.topMargin = dp(i == 0 ? 28 : 12);
            box.addView(buttons[i], p);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(0xFF121214);
        scroll.setFitsSystemWindows(true);
        scroll.addView(box);
        setContentView(scroll);
    }

    private Button button(int words, int back) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setTextSize(18);
        b.setTextColor(words);
        b.setMinHeight(dp(54));
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(back);
        shape.setCornerRadius(dp(14));
        b.setBackground(shape);
        return b;
    }

    private int dp(int n) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, n, getResources().getDisplayMetrics()));
    }

    @Override
    protected void onResume() {
        super.onResume();
        visible = true;
        Work.hush(this);
        back = SystemClock.elapsedRealtime();
        last = null;
        // Вернулись из настроек с разрешением: продолжаем сами.
        if (permit && getPackageManager().canRequestPackageInstalls()) install();
        handler.removeCallbacksAndMessages(null);
        refresh();
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("permit", permit);
    }

    @Override
    protected void onPause() {
        visible = false;
        handler.removeCallbacksAndMessages(null);
        super.onPause();
    }

    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        // Обычный отказ человека приходит с тем же ответом, но без причины.
        if (code == DELETE) kept = result == RESULT_FIRST_USER && data != null && data.hasExtra("android.intent.extra.INSTALL_RESULT");
        else if (code == FILE && result == RESULT_OK && data != null && data.getData() != null) Install.start(this, data.getData());
    }

    private void refresh() {
        if (!visible) return;
        Install.look(this);
        draw();
        handler.postDelayed(this::refresh, Install.state == Install.State.LOOK ? 30 : 300);
    }

    private void draw() {
        Install.State s = Install.state;
        if (s != last) {
            there = Install.there(this);
            build = there == Install.There.NOTHING ? 0 : Install.build(this);
            builtin = there != Install.There.OURS && Install.builtin(this);
            self = Install.self(this);
        }
        last = s;
        // Вопрос системы показываем один раз сами, дальше по кнопке.
        Intent q = Install.question;
        boolean ask = q != null && q != Install.shown && (s == Install.State.CONFIRM || s == Install.State.INSTALLING);
        if (ask) Install.shown = q;
        // Окно с вопросом закрылось. Человек мог согласиться, а телефон ещё не начал: второй раз пока не спрашиваем.
        if (s == Install.State.CONFIRM && !ask && (Install.silent() || SystemClock.elapsedRealtime() - back < Install.PATIENCE)) s = Install.State.INSTALLING;
        boolean busy = Install.busy() || s == Install.State.INSTALLING || s == Install.State.LOOK;
        if (busy) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        bar.setVisibility(busy ? View.VISIBLE : View.GONE);
        bar.setIndeterminate(!Install.busy());
        bar.setProgress(Install.percent);
        switch (s) {
            case LOOK:
                show("Секунду…");
                break;
            case LOADING:
                loading();
                break;
            case MAKING:
                show((recipe == null ? "Готовлю файлы: " : "Собираю мод: ") + Install.percent + "%\nНе закрывай это окно.");
                break;
            case REMOVE:
                remove();
                break;
            case CONFIRM:
                show("Подтверди установку в окне телефона.", new Act("Показать окно ещё раз", () -> go(q, 0, "Телефон не показал окно установки.")));
                break;
            case INSTALLING:
                show(WAIT);
                break;
            case DONE:
                show("Готово. Войди в свой аккаунт и пользуйся.\n\n" + (recipe == null ? "Этот установщик можно удалить." : "Установщик не удаляй и данные его не очищай: обновить мод сможет только он.")
                    + " TikTok из Google Play не обновляй: обновление не встанет.", new Act("Открыть TikTok", this::open));
                break;
            case FAILED:
                failed();
                break;
            default:
                ready();
        }
        if (ask) go(q, 0, "Телефон не показал окно установки.");
    }

    private void ready() {
        if (!Arrays.asList(Build.SUPPORTED_ABIS).contains("arm64-v8a")) {
            show("Этот телефон не подходит: нужен 64-битный процессор ARM.");
            return;
        }
        if (builtin) {
            show("TikTok вшит в прошивку этого телефона, мод поверх него не встанет.\n\nПосмотри в настройках: если у TikTok есть кнопка «Удалить», удали его и вернись. «Удалить обновления» не нажимай: данные сотрутся, а TikTok останется.",
                new Act("Открыть настройки TikTok", () -> go(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + Install.target(this))), 0,
                    "Настройки не открылись. Найди в них «Приложения», TikTok.")));
            return;
        }
        if (permit) {
            show("Телефон спросит, можно ли этому приложению ставить другие. Включи переключатель и вернись назад.",
                new Act("Открыть настройки", () -> go(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())), 0,
                    "Настройки не открылись. Найди в них «Установка неизвестных приложений» и разреши её этому приложению.")));
            return;
        }
        Act install = new Act(there == Install.There.OURS ? "Обновить" : "Установить", this::install), open = new Act("Открыть TikTok", this::open);
        String about = "TikTok без рекламы и эфиров в ленте. Реклама внутри роликов пропускается сама.\n\nЭто неофициальная изменённая версия. ";
        if (recipe == null) {
            show(about + "Нужно около 2 ГБ свободного места.", install);
            return;
        }
        long all = recipe.need() >> 20, had = Install.used(this) >> 20;
        if (there == Install.There.OURS && build >= recipe.build) {
            show("Мод уже стоит, сборка " + build + ".\n\nНовые сборки выходят на странице мода. Свежий установщик ставь поверх этого, а этот не удаляй: без него мод не обновить.",
                open, new Act("Открыть страницу мода", this::home));
        } else if (self) self();
        else if (there == Install.There.OTHER) {
            show("Сейчас стоит изменённый TikTok с другой подписью. Поверх него этот мод не встанет: прежний придётся удалить и войти в аккаунт заново.\n\nЕсли он работает, менять его незачем.",
                open, new Act("Всё равно заменить", this::install));
        } else {
            about += "Установщик скачает обычный TikTok " + recipe.version + " (" + all + " МБ, лучше по Wi-Fi) и прямо здесь соберёт из него мод. Нужно до 3 ГБ свободного места.";
            if (there == Install.There.OFFICIAL) about += "\n\nСвой обычный TikTok в конце придётся удалить. Черновики пропадут, и войти надо будет заново: по номеру, почте или через Google. Ключ доступа в моде не работает.";
            if (had > 0) show(about + "\n\nУже скачано " + Math.min(had, all) + " МБ, продолжу с этого места.", install, new Act("Стереть скачанное", () -> {
                Install.erase(this);
                draw();
            }));
            else show(about, install);
        }
    }

    private void loading() {
        Fetch f = Install.fetch();
        if (f != null && f.stop) {
            show("Останавливаю…");
            return;
        }
        long all = recipe.need() >> 20;
        String how = Install.own ? "Читаю выбранный файл: " : "Скачиваю TikTok: ", line = Install.own ? "" : "Окно можно свернуть, загрузка продолжится.";
        boolean blocked = f != null && !f.idle && f.lost > 1;
        if (f != null && f.idle) line = "Интернета нет. Как только появится, продолжу сам.";
        else if (blocked) line = "Сайт APKPure не отвечает, пробую снова. Если он у тебя не открывается, включи VPN.";
        else if (f != null && f.lost > 0) line = "Связь оборвалась, пробую снова.";
        how += all * Install.percent / 100 + " из " + all + " МБ.\n" + line;
        Act stop = new Act("Остановить", Install::stop);
        if (blocked) show(how, stop, new Act("Скачать файл самому", () -> {
            self(true);
            Install.stop();
        }));
        else show(how, stop);
    }

    private void remove() {
        boolean official = there == Install.There.OFFICIAL || recipe == null;
        show("Мод готов. Осталось удалить " + (official ? "обычный" : "прежний") + " TikTok: вместе они не живут.\n\n"
                + "Сначала сохрани черновики: они хранятся только в телефоне и пропадут. Аккаунт, подписки и опубликованные видео останутся, но войти придётся заново.\n\nПотом телефон спросит, ставить ли мод. Если его остановит Play Защита, открой в её окне «Подробнее» и разреши."
                + (kept ? "\n\nСейчас телефон не дал его удалить. Попробуй в настройках: «Приложения», TikTok, «Удалить»." : ""),
            new Act(official ? "Удалить обычный TikTok" : "Удалить прежний TikTok", () -> go(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + Install.target(this)))
                .putExtra(Intent.EXTRA_RETURN_RESULT, true), DELETE, "Телефон не открыл окно удаления. Удали TikTok в настройках и попробуй снова.")),
            new Act("Оставить как есть", () -> Install.cancel(this)));
    }

    private void failed() {
        Act own = new Act("Скачать файл самому", () -> {
            self(true);
            Install.ready();
        });
        switch (Install.help) {
            case RESUME:
                show(Install.problem, new Act("Продолжить", this::install), own);
                break;
            case FILE:
                show(Install.problem, new Act("Выбрать другой файл", this::pick), new Act("Скачать через установщик", this::install));
                break;
            case FRESH:
                show(Install.problem, new Act("Открыть страницу мода", this::home), own);
                break;
            default:
                show(Install.problem, new Act("Попробовать снова", this::install));
        }
    }

    private void self() {
        show("Открой страницу APKPure и скачай там TikTok " + recipe.version + ", " + (recipe.whole >> 20) + " МБ. Устанавливать его не нужно: вернись сюда и выбери скачанный файл.",
            new Act("Выбрать файл", this::pick), new Act("Открыть страницу", () -> go(new Intent(Intent.ACTION_VIEW, Uri.parse(recipe.page)), 0, "Открой в браузере " + recipe.page)),
            new Act("Скачать через установщик", this::install));
    }

    private void self(boolean on) {
        self = on;
        Install.self(this, on);
    }

    private void show(String words, Act... acts) {
        if (!words.contentEquals(text.getText())) text.setText(words);
        for (int i = 0; i < buttons.length; i++) {
            Button b = buttons[i];
            Act a = i < acts.length ? acts[i] : null;
            b.setVisibility(a == null ? View.GONE : View.VISIBLE);
            if (a != null && !a.name.contentEquals(b.getText())) b.setText(a.name);
            b.setOnClickListener(a == null ? null : v -> a.run.run());
        }
    }

    /** Без разрешения сначала объясняем, что откроется, и только потом ведём в настройки. */
    private void install() {
        permit = !getPackageManager().canRequestPackageInstalls();
        if (permit) Install.ready();
        else {
            self(false);
            Install.start(this, null);
            // Чтобы позвать человека, когда мод соберётся. Откажет, и ладно: просто не позовём.
            if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, NOTES);
        }
        draw();
    }

    private void pick() {
        go(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), FILE, "На телефоне нет окна выбора файлов.");
    }

    private void home() {
        go(new Intent(Intent.ACTION_VIEW, Uri.parse(recipe.home)), 0, "Открой в браузере " + recipe.home);
    }

    private void open() {
        go(getPackageManager().getLaunchIntentForPackage(Install.target(this)), 0, "TikTok не открылся. Открой его значком на экране телефона.");
    }

    /** code: ждём ли ответа от этого окна, 0: не ждём. otherwise: что сказать, если оно не открылось. */
    private void go(Intent i, int code, String otherwise) {
        try {
            if (i == null) throw new ActivityNotFoundException("открывать нечего");
            if (code == 0) startActivity(i);
            else startActivityForResult(i, code);
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.e(Install.TAG, "экран не открылся", e);
            new AlertDialog.Builder(this).setMessage(otherwise).setPositiveButton("Понятно", null).show();
        }
    }
}
