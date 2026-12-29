package cn.localkit.room604;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.app.StatusBarManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.Icon;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 归寝 v0.5.1 — a generic single-purpose Android client that opens the dorm door(s)
 * authorized to whichever school account is logged in, through the school's lock H5
 * service ("一卡通登录"), without WeChat. The headline room label follows the room
 * selected for the current account; accounts with several authorized rooms get a picker.
 *
 * Since v0.3.0 it never calls 校e通's openid-binding userLogin API (that API is
 * single-binding and would replace the WeChat binding). It logs in through the lock H5's
 * own student-id + password + picture captcha form, independent of the WeChat binding.
 * Since v0.4.0 an offline template solver handles the captcha when re-logging in after
 * the door token expires, with the manual captcha dialog as fallback.
 */
public final class MainActivity extends Activity {
    static final String ACTION_UNLOCK = "cn.localkit.room604.action.UNLOCK";
    private static final int TEXT = 0xfff5f6fb, SUB = 0xffbbc6df, WARM = 0xffffcf94, PANEL = 0xff1a2741;
    private static final int MATCH = -1, WRAP = -2;

    private enum UiState { NEED_SETUP, CONNECTING, READY, OPENING, SUCCESS, UNLOCK_FAILED, CONNECT_FAILED }

    private UiState uiState = UiState.NEED_SETUP;
    private final ExecutorService net = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private int opSeq = 0;
    private boolean autoOpenAfterReady = false;
    private String pendingNotice = "";

    Courtyard art;
    KeyButton key;
    TextView call, caption, status, roomBig, roomNameView;
    Dialog active;
    private ValueAnimator motion;
    private final Runnable resetSuccess = () -> {
        if (uiState == UiState.SUCCESS) setReadyUi();
    };

    // login dialog widgets (one at a time)
    private Dialog loginDlg;
    private EditText loginAcc, loginPwd, loginCap;
    private TextView loginErr, loginSubmit;
    private ImageView loginImg;
    private String loginRandom = "";
    private int captchaSeq = 0;

    int dp(float value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private GradientDrawable rect(int color, float radius, int border) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        if (border != 0) shape.setStroke(Math.max(1, dp(.8f)), border);
        return shape;
    }

    private void click(View v, int bg, float radius, int border, View.OnClickListener fn) {
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x24ffffff), rect(bg, radius, border), null));
        v.setFocusable(true);
        v.setOnClickListener(fn);
    }

    private TextView label(String s, float size, int color, boolean medium) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(medium ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        return t;
    }

    private LinearLayout column() {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        return v;
    }

    private LinearLayout row() {
        LinearLayout v = new LinearLayout(this);
        v.setGravity(Gravity.CENTER_VERTICAL);
        v.setOrientation(LinearLayout.HORIZONTAL);
        return v;
    }

    private void gap(LinearLayout v, int h) { v.addView(new Space(this), MATCH, dp(h)); }
    private void add(ViewGroup host, View v, int w, int h) { host.addView(v, w, h); }
    private void flexible(LinearLayout v, View child) { v.addView(child, new LinearLayout.LayoutParams(0, WRAP, 1)); }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setDecorFitsSystemWindows(false);
        getWindow().setNavigationBarContrastEnforced(false);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Courtyard.BASE);
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        FrameLayout frame = new FrameLayout(this);
        add(scroll, frame, MATCH, WRAP);
        add(root, scroll, MATCH, MATCH);
        art = new Courtyard(this);
        add(frame, art, MATCH, MATCH);
        LinearLayout page = column();
        add(frame, page, MATCH, MATCH);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            android.graphics.Insets bars = in.getInsets(android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
            page.setPadding(dp(22) + bars.left, bars.top + dp(10), dp(22) + bars.right, bars.bottom + dp(16));
            return in;
        });
        page.setPadding(dp(22), dp(10), dp(22), dp(16));
        boolean shortScreen = getResources().getConfiguration().screenHeightDp < 670;

        LinearLayout header = row();
        add(page, header, MATCH, dp(50));
        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.door);
        mark.setColorFilter(WARM);
        add(header, mark, dp(25), dp(25));
        TextView brand = label("归寝", 19, TEXT, true);
        brand.setLetterSpacing(.08f);
        brand.setPadding(dp(7), 0, 0, 0);
        add(header, brand, WRAP, WRAP);
        flexible(header, new Space(this));
        ImageView more = new ImageView(this);
        more.setImageResource(R.drawable.more);
        more.setPadding(dp(12), dp(12), dp(12), dp(12));
        more.setContentDescription("快捷设置");
        more.setTag("options");
        click(more, 0x16ffffff, 25, 0x28ffffff, v -> options());
        add(header, more, dp(48), dp(48));

        FrameLayout hero = new FrameLayout(this);
        int heroH = shortScreen ? 215 : 272;
        LinearLayout.LayoutParams heroLp = new LinearLayout.LayoutParams(MATCH, dp(heroH), 1);
        page.addView(hero, heroLp);
        LinearLayout room = column();
        roomBig = label("—", shortScreen ? 59 : 78, TEXT, false);
        roomBig.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
        roomBig.setLetterSpacing(.035f);
        roomBig.setGravity(Gravity.CENTER);
        roomBig.setSingleLine(true);
        roomBig.setTextSize(TypedValue.COMPLEX_UNIT_DIP, shortScreen ? 59 : 78);
        roomBig.setAutoSizeTextTypeUniformWithConfiguration(shortScreen ? 24 : 32, shortScreen ? 59 : 78, 2, TypedValue.COMPLEX_UNIT_DIP);
        roomBig.setContentDescription("尚未绑定房间");
        add(room, roomBig, MATCH, WRAP);
        status = label("", 13, 0xffffe9c6, true);
        status.setLetterSpacing(.08f);
        status.setPadding(dp(14), dp(5), dp(14), dp(5));
        status.setBackground(rect(0x7d14213c, 22, 0x38ffdfb0));
        add(room, status, WRAP, WRAP);
        roomNameView = label("", 12, SUB, false);
        roomNameView.setSingleLine(true);
        roomNameView.setEllipsize(android.text.TextUtils.TruncateAt.END);
        roomNameView.setPadding(dp(4), dp(5), dp(4), 0);
        add(room, roomNameView, MATCH, WRAP);
        FrameLayout.LayoutParams roomLp = new FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP);
        hero.addView(room, roomLp);
        hero.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int free = v.getHeight() - room.getHeight();
            float sky = Math.min((float) art.getWidth() / 390, (t + v.getHeight()) / 286f);
            room.setTranslationY(Math.max(0, free - 145 * sky) * .54f);
            art.setHorizon(b + dp(2));
        });

        key = new KeyButton(this);
        key.setTag("open");
        int size = shortScreen ? 142 : 190;
        add(page, key, dp(size), dp(size));
        key.setOnClickListener(v -> onKeyTap());
        call = label("", 20, TEXT, true);
        call.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(page, call, MATCH, WRAP);
        gap(page, 7);
        caption = label("", 14, SUB, false);
        add(page, caption, MATCH, WRAP);
        gap(page, shortScreen ? 14 : 30);

        LinearLayout tools = row();
        tools.setBackground(rect(PANEL, 23, 0x20ffffff));
        add(page, tools, MATCH, WRAP);
        LinearLayout tileBtn = action(R.drawable.compass, "快捷磁贴", v -> addTile());
        tileBtn.setTag("tile");
        flexible(tools, tileBtn);
        View divider = new View(this);
        divider.setBackgroundColor(0x32ffffff);
        add(tools, divider, dp(1), dp(26));
        LinearLayout tips = action(R.drawable.question, "使用说明", v -> info());
        tips.setTag("help");
        flexible(tools, tips);
        setContentView(root);
        refreshBoundRoom();

        Session s = Store.load(this);
        boolean configured = s != null && s.account != null && !s.account.isEmpty();
        boolean launchUnlock = getIntent() != null && ACTION_UNLOCK.equals(getIntent().getAction());
        if (configured) {
            autoOpenAfterReady = launchUnlock;
            startWarmup();
        } else {
            setNeedSetupUi();
            root.post(() -> { if (uiState == UiState.NEED_SETUP && active == null) showLogin(); });
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent == null || !ACTION_UNLOCK.equals(intent.getAction())) return;
        switch (uiState) {
            case READY:
            case UNLOCK_FAILED:
                triggerUnlock();
                break;
            case CONNECTING:
                autoOpenAfterReady = true;
                break;
            case CONNECT_FAILED:
                autoOpenAfterReady = true;
                startWarmup();
                break;
            case NEED_SETUP:
                if (active == null) showLogin();
                break;
            default:
                break;
        }
    }

    @Override protected void onDestroy() {
        opSeq++;
        captchaSeq++;
        ui.removeCallbacks(resetSuccess);
        stopMotion();
        net.shutdownNow();
        loginDlg = null;
        if (active != null) active.dismiss();
        super.onDestroy();
    }

    private LinearLayout action(int glyph, String s, View.OnClickListener fn) {
        LinearLayout line = row();
        line.setGravity(Gravity.CENTER);
        line.setMinimumHeight(dp(68));
        line.setPadding(dp(6), dp(12), dp(6), dp(12));
        ImageView i = new ImageView(this);
        i.setImageResource(glyph);
        i.setColorFilter(WARM);
        add(line, i, dp(21), dp(21));
        TextView text = label(s, 14, TEXT, true);
        text.setPadding(dp(7), 0, 0, 0);
        add(line, text, WRAP, WRAP);
        click(line, 0, 23, 0, fn);
        line.setContentDescription(s);
        return line;
    }

    // ------------------------------------------------------------------ UI states

    private void setStatusPill(String s) {
        status.setText(s);
        status.setContentDescription(s);
    }

    private void stopMotion() {
        if (motion != null) { motion.cancel(); motion = null; }
    }

    private void display(float v) {
        key.progress(v);
        art.setLight(v);
    }

    /** Dynamic headline / subtitle: shows the currently selected room of whichever account is logged in. */
    private void refreshBoundRoom() {
        Session s = Store.load(this);
        String name = s == null || s.roomName == null ? "" : s.roomName.trim();
        if (name.isEmpty()) {
            roomBig.setText("—");
            roomBig.setContentDescription("尚未绑定房间");
            roomNameView.setText("");
        } else {
            String shortName = Session.shortName(name);
            if (shortName.length() > 6) shortName = shortName.substring(shortName.length() - 6);
            roomBig.setText(shortName);
            roomBig.setContentDescription("寝室 " + name);
            roomNameView.setText(name);
        }
    }

    private void setNeedSetupUi() {
        uiState = UiState.NEED_SETUP;
        ui.removeCallbacks(resetSuccess);
        stopMotion();
        refreshBoundRoom();
        key.setEnabled(true);
        key.setAlpha(1f);
        key.setContentDescription("登录校园一卡通");
        display(0);
        setStatusPill("需要登录");
        call.setText("登录校园一卡通");
        caption.setText("学号 · 密码 · 图形验证码 · 不经过微信");
    }

    private void setConnectingUi() {
        uiState = UiState.CONNECTING;
        ui.removeCallbacks(resetSuccess);
        stopMotion();
        key.setEnabled(false);
        key.setAlpha(.68f);
        key.setContentDescription("正在连接门锁服务");
        display(0);
        setStatusPill("正在连接");
        call.setText("正在连接门锁服务…");
        caption.setText("校验你名下的门锁授权");
    }

    private void setReadyUi() {
        uiState = UiState.READY;
        ui.removeCallbacks(resetSuccess);
        stopMotion();
        refreshBoundRoom();
        key.setEnabled(true);
        key.setAlpha(1f);
        key.setContentDescription("点按开寝室门");
        display(0);
        setStatusPill("门锁已接入");
        call.setText("点按开门");
        Session cur = Store.load(this);
        String rn = cur == null || cur.roomName == null ? "" : cur.roomName.trim();
        caption.setText(rn.isEmpty() ? "已连接，点按开门" : "当前房间：" + rn);
    }

    private void setWarmupFailedUi(String msg) {
        uiState = UiState.CONNECT_FAILED;
        ui.removeCallbacks(resetSuccess);
        stopMotion();
        key.setEnabled(true);
        key.setAlpha(1f);
        key.setContentDescription("连接失败，点按重试");
        display(0);
        setStatusPill("连接失败");
        call.setText("点按重试连接");
        caption.setText(msg);
    }

    private void setUnlockFailedUi(String msg) {
        uiState = UiState.UNLOCK_FAILED;
        ui.removeCallbacks(resetSuccess);
        stopMotion();
        key.setEnabled(true);
        key.setAlpha(1f);
        key.setContentDescription("开门失败，点按重试");
        display(0);
        setStatusPill("开门失败");
        call.setText("点按重试开门");
        caption.setText(msg);
    }

    private void setSuccessUi(String msg) {
        uiState = UiState.SUCCESS;
        ui.removeCallbacks(resetSuccess);
        key.setEnabled(false);
        key.setAlpha(1f);
        key.setContentDescription("已开门");
        setStatusPill("已开门");
        call.setText("已开门");
        caption.setText("学校服务回执：" + msg);
        stopMotion();
        if (ValueAnimator.areAnimatorsEnabled()) {
            motion = ValueAnimator.ofFloat(0, 1);
            motion.setDuration(410);
            motion.addUpdateListener(a -> display((float) a.getAnimatedValue()));
            motion.start();
        } else {
            display(1);
        }
        ui.postDelayed(resetSuccess, 4000);
    }

    // ------------------------------------------------------------------ actions

    private void onKeyTap() {
        switch (uiState) {
            case NEED_SETUP:
                if (active == null) showLogin();
                break;
            case CONNECT_FAILED:
                autoOpenAfterReady = false;
                startWarmup();
                break;
            case READY:
            case UNLOCK_FAILED:
                triggerUnlock();
                break;
            default:
                break;
        }
    }

    private void startWarmup() {
        final int seq = ++opSeq;
        setConnectingUi();
        final Context app = getApplicationContext();
        net.submit(() -> {
            UnlockEngine.Outcome out = UnlockEngine.warmup(app, text -> ui.post(() -> {
                if (seq == opSeq && uiState == UiState.CONNECTING) caption.setText(text);
            }));
            ui.post(() -> {
                if (seq != opSeq || isFinishing() || isDestroyed()) return;
                if (out.ok) {
                    Shortcuts.publish(this);
                    setReadyUi();
                    if (autoOpenAfterReady) {
                        autoOpenAfterReady = false;
                        triggerUnlock();
                    }
                } else {
                    setWarmupFailedUi(out.message);
                    if (out.needLogin && active == null) {
                        autoOpenAfterReady = false;
                        pendingNotice = out.message;
                        showLogin();
                    }
                }
            });
        });
    }

    private void triggerUnlock() {
        if (uiState != UiState.READY && uiState != UiState.UNLOCK_FAILED) return;
        final int seq = ++opSeq;
        uiState = UiState.OPENING;
        ui.removeCallbacks(resetSuccess);
        stopMotion();
        key.setEnabled(false);
        key.setAlpha(.76f);
        key.setContentDescription("正在开门");
        display(0);
        setStatusPill("开门中");
        call.setText("正在开门…");
        caption.setText("正在向门锁发送开门指令");
        final Context app = getApplicationContext();
        net.submit(() -> {
            UnlockEngine.Outcome out = UnlockEngine.unlock(app, text -> ui.post(() -> {
                if (seq == opSeq && uiState == UiState.OPENING) caption.setText(text);
            }));
            ui.post(() -> {
                if (seq != opSeq || isFinishing() || isDestroyed()) return;
                if (out.ok) {
                    setSuccessUi(out.message);
                } else {
                    setUnlockFailedUi(out.message);
                    if (out.needLogin && active == null) {
                        pendingNotice = out.message;
                        autoOpenAfterReady = out.retryAfterLogin;
                        showLogin();
                    }
                }
            });
        });
    }

    // ------------------------------------------------------------------ dialogs & sheets

    private LinearLayout sheet(String title, String note) {
        if (active != null) active.dismiss();
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = column();
        panel.setBackground(rect(0xff182640, 26, 0x29ffffff));
        panel.setPadding(dp(22), dp(21), dp(22), dp(20));
        LinearLayout head = row();
        TextView heading = label(title, 20, TEXT, true);
        heading.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        flexible(head, heading);
        TextView x = label("×", 25, SUB, false);
        x.setContentDescription("关闭");
        click(x, 0x10ffffff, 24, 0, v -> dialog.dismiss());
        add(head, x, dp(48), dp(48));
        add(panel, head, MATCH, WRAP);
        gap(panel, 10);
        TextView desc = label(note, 15, SUB, false);
        desc.setGravity(Gravity.START);
        desc.setLineSpacing(dp(4), 1.08f);
        add(panel, desc, MATCH, WRAP);
        gap(panel, 14);
        ScrollView scroll = new ScrollView(this);
        add(scroll, panel, MATCH, WRAP);
        dialog.setContentView(scroll);
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setDimAmount(.58f);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        window.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        window.getAttributes().y = dp(14);
        dialog.setCanceledOnTouchOutside(true);
        dialog.setOnDismissListener(d -> { if (active == dialog) active = null; });
        dialog.show();
        window.setLayout(Math.min(dp(480), Math.max(dp(280), getWindow().getDecorView().getWidth() - dp(24))), WRAP);
        active = dialog;
        return panel;
    }

    private TextView option(LinearLayout panel, String s, boolean primary, View.OnClickListener fn) {
        TextView action = label(s, 16, primary ? Courtyard.BASE : TEXT, true);
        action.setPadding(dp(10), dp(12), dp(10), dp(12));
        action.setMinHeight(dp(51));
        click(action, primary ? WARM : 0xff283955, 16, 0, fn);
        gap(panel, 9);
        add(panel, action, MATCH, WRAP);
        return action;
    }

    private EditText input(String hint, int inputType) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(0xff8290ad);
        e.setTextColor(TEXT);
        e.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        e.setSingleLine(true);
        e.setInputType(inputType);
        e.setPadding(dp(15), dp(13), dp(15), dp(13));
        e.setBackground(rect(0xff111c30, 14, 0x33ffffff));
        return e;
    }

    private static String mask(String a) {
        if (a == null || a.isEmpty()) return "未绑定";
        if (a.length() <= 4) return a;
        return a.substring(0, 4) + "****" + a.substring(a.length() - 2);
    }

    /** Downloads a fresh picture captcha for the login dialog without changing any account binding. */
    private void refreshCaptcha() {
        if (loginDlg == null || !loginDlg.isShowing()) return;
        if (loginSubmit != null && !loginSubmit.isEnabled()) return;
        final int seq = ++captchaSeq;
        loginRandom = "";
        if (loginImg != null) {
            loginImg.setImageDrawable(null);
            loginImg.setContentDescription("图形验证码加载中");
        }
        if (loginErr != null && loginErr.getText().length() == 0) loginErr.setText("正在获取图形验证码…");
        final Context app = getApplicationContext();
        new Thread(() -> {
            try {
                UnlockEngine.Captcha cap = UnlockEngine.fetchCaptcha();
                Bitmap bmp = BitmapFactory.decodeByteArray(cap.image, 0, cap.image.length);
                ui.post(() -> {
                    if (seq != captchaSeq || loginDlg == null || !loginDlg.isShowing() || loginImg == null) return;
                    if (bmp == null) {
                        if (loginErr != null) loginErr.setText("图形验证码加载失败，请点图片重试");
                        return;
                    }
                    Bitmap shown = Bitmap.createScaledBitmap(bmp, dp(132), dp(44), true);
                    loginRandom = cap.randomcode;
                    loginImg.setImageBitmap(shown);
                    loginImg.setContentDescription("图形验证码，点按刷新");
                    if (loginErr != null && "正在获取图形验证码…".contentEquals(loginErr.getText())) loginErr.setText("");
                });
            } catch (Exception e) {
                ui.post(() -> {
                    if (seq == captchaSeq && loginDlg != null && loginDlg.isShowing() && loginErr != null
                            && ("".contentEquals(loginErr.getText()) || "正在获取图形验证码…".contentEquals(loginErr.getText())))
                        loginErr.setText("图形验证码加载失败，点图片重试");
                });
            }
        }, "room604-captcha").start();
    }

    private void showLogin() {
        if (uiState == UiState.OPENING || uiState == UiState.CONNECTING) return;
        Session prev = Store.load(this);
        LinearLayout panel = sheet("登录校园一卡通",
                "用一卡通学号、密码和右侧图形验证码登录门锁服务。任何同学的账号都可以登录，登录后读取你账号名下已授权的门锁房间。此方式不调用校e通的账号绑定接口，不会再让微信校e通提示重新绑定。\n\n只有一个房间时直接绑定；有多个房间时可选择这台手机要开的房间，之后也能在菜单里切换。首次登录输入一次图形验证码即可；之后登录过期时应用会在本机自动识别验证码续登（图片不上传），识别失败才会请你手动输入。账号、密码与令牌只用系统密钥库加密保存在这台手机上。");
        EditText account = input("校e通学号", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        account.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        if (prev != null && prev.account != null && !prev.account.isEmpty()) {
            account.setText(prev.account);
            account.setSelection(account.getText().length());
        }
        gap(panel, 10);
        add(panel, account, MATCH, WRAP);
        gap(panel, 10);
        EditText password = input("校e通密码", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        password.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        if (prev != null && prev.password != null && !prev.password.isEmpty()) password.setText(prev.password);
        add(panel, password, MATCH, WRAP);
        gap(panel, 10);
        LinearLayout capRow = row();
        EditText captcha = input("图形验证码", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        captcha.setImeOptions(EditorInfo.IME_ACTION_DONE);
        capRow.addView(captcha, new LinearLayout.LayoutParams(0, WRAP, 1));
        capRow.addView(new Space(this), dp(10), 1);
        ImageView capImg = new ImageView(this);
        capImg.setBackground(rect(0xffeef2f8, 10, 0));
        capImg.setContentDescription("图形验证码，点按刷新");
        capImg.setClickable(true);
        capImg.setFocusable(true);
        capImg.setOnClickListener(v -> refreshCaptcha());
        capRow.addView(capImg, dp(132), dp(46));
        add(panel, capRow, MATCH, WRAP);
        gap(panel, 6);
        TextView capTip = label("看不清？点右侧图片换一张", 12, SUB, false);
        capTip.setGravity(Gravity.START);
        add(panel, capTip, MATCH, WRAP);
        gap(panel, 10);
        final TextView err = label("", 13, 0xffffb48c, false);
        err.setGravity(Gravity.START);
        err.setLineSpacing(dp(3), 1.05f);
        add(panel, err, MATCH, WRAP);
        final TextView submit = option(panel, "登录并选择房间", true, v -> {});
        final Dialog dlg = active;
        loginDlg = dlg;
        loginAcc = account;
        loginPwd = password;
        loginCap = captcha;
        loginErr = err;
        loginSubmit = submit;
        loginImg = capImg;
        dlg.setOnDismissListener(d -> {
            if (active == d) active = null;
            if (loginDlg == d) {
                captchaSeq++;
                loginDlg = null; loginImg = null; loginErr = null; loginSubmit = null;
                loginAcc = null; loginPwd = null; loginCap = null; loginRandom = "";
            }
        });
        if (pendingNotice != null && !pendingNotice.isEmpty()) {
            err.setText(pendingNotice);
            pendingNotice = "";
        }

        Runnable doLogin = () -> {
            if (!submit.isEnabled()) return;
            String acc = account.getText().toString().trim();
            String pw = password.getText().toString();
            String code = captcha.getText().toString().trim();
            if (acc.isEmpty()) { err.setText("请输入学号"); account.requestFocus(); return; }
            if (pw.isEmpty()) { err.setText("请输入密码"); password.requestFocus(); return; }
            if (loginRandom.isEmpty()) { err.setText("图形验证码未加载，请点右侧图片刷新"); return; }
            if (code.isEmpty()) { err.setText("请输入图形验证码"); captcha.requestFocus(); return; }
            final String randomcode = loginRandom;
            err.setText("正在验证学号、密码与验证码…");
            submit.setEnabled(false);
            submit.setAlpha(.62f);
            submit.setText("正在登录…");
            final int seq = ++opSeq;
            final Context app = getApplicationContext();
            net.submit(() -> {
                UnlockEngine.Outcome out = UnlockEngine.setup(app, acc, pw, randomcode, code, text -> ui.post(() -> {
                    if (seq == opSeq && dlg.isShowing() && loginErr != null) { loginErr.setText(text); }
                }));
                ui.post(() -> {
                    if (seq != opSeq || isFinishing() || isDestroyed()) return;
                    if (out.ok) {
                        if (dlg.isShowing()) dlg.dismiss();
                        Shortcuts.publish(this);
                        setReadyUi();
                        Session saved = Store.load(this);
                        boolean multiple = saved != null && saved.rooms != null && saved.rooms.size() > 1;
                        if (multiple) {
                            showRoomPicker();
                        } else if (autoOpenAfterReady) {
                            autoOpenAfterReady = false;
                            triggerUnlock();
                        } else {
                            notifyUser("已登录，可点按开门");
                        }
                    } else if (dlg.isShowing()) {
                        if (loginErr != null) { loginErr.setText(out.message); loginSubmitEnabled(submit); }
                        if (loginCap != null) loginCap.setText("");
                        refreshCaptcha();
                    }
                });
            });
        };
        submit.setOnClickListener(v -> doLogin.run());
        captcha.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_DONE) { doLogin.run(); return true; }
            return false;
        });
        refreshCaptcha();
    }

    private void loginSubmitEnabled(TextView submit) {
        if (submit == null) return;
        submit.setEnabled(true);
        submit.setAlpha(1f);
        submit.setText("登录并选择房间");
    }

    /** Picker for accounts authorized to open more than one room. Selecting a room only changes the local default; no re-login needed. */
    private void showRoomPicker() {
        Session s = Store.load(this);
        if (s == null || s.rooms == null || s.rooms.isEmpty()) {
            notifyUser("当前没有可选择的房间，请先登录");
            return;
        }
        final boolean retryAfterChoice = autoOpenAfterReady;
        autoOpenAfterReady = false;
        LinearLayout panel = sheet("选择要开门的房间", "选择这台手机当前要一键打开的房间。切换只改本机选择，不需要重新登录。");
        for (Session.Room r : s.rooms) {
            final Session.Room room = r;
            boolean current = r.id.equals(s.roomId);
            String label = (current ? "✓ " : "") + (r.name == null || r.name.isEmpty() ? ("房间 " + r.id) : r.name);
            option(panel, label, current, v -> {
                Session now = Store.load(MainActivity.this);
                if (now == null) { if (active != null) active.dismiss(); return; }
                now.roomId = room.id;
                now.roomName = room.name;
                Store.save(MainActivity.this, now);
                if (active != null) active.dismiss();
                refreshBoundRoom();
                setReadyUi();
                Shortcuts.publish(MainActivity.this);
                notifyUser("已选择：" + (room.name == null || room.name.isEmpty() ? room.id : room.name));
                if (retryAfterChoice) triggerUnlock();
            });
        }
        option(panel, "取消", false, v -> { if (active != null) active.dismiss(); });
    }

    private void info() {
        LinearLayout panel = sheet("关于归寝",
                "归寝是一款通用的校园宿舍开门工具：任何同学的校e通/一卡通账号都可以登录，应用读取该账号名下学校授权的门锁房间，向学校门锁服务请求开门。不经过微信，也不会顶掉微信校e通的登录。\n\n• 通用房间：只有一个授权房间时直接绑定；有多个房间时可选择当前要开的房间，之后在右上角菜单里随时切换。界面显示的是你当前账号选中的房间\n• 本机自动识别图形验证码：门锁令牌约 30 分钟过期后，应用会自动换图识别并续登，通常不需要你手动登录；没有把握不会乱提交，连续失败才弹出登录框（图片不上传）\n• 每台手机保存当前登录的一个账号；换账号可在菜单选“重新登录 / 更换学号”，会替换本机原账号的登录\n• 学号、密码与登录令牌用系统密钥库加密后只保存在这台手机上；只有 INTERNET 权限\n• 显示的「已开门」来自学校服务回执（下发成功）；若门没开，请检查门锁电量/网络或改用原方式\n\n顶部菜单可添加下拉快捷面板；添加后长按应用图标也能看到「一键开门」。");
        option(panel, "知道了", true, v -> { if (active != null) active.dismiss(); });
    }

    private void options() {
        if (uiState == UiState.OPENING || uiState == UiState.CONNECTING) {
            notifyUser("正在处理中，请稍候");
            return;
        }
        Session s = Store.load(this);
        String note = (s != null && s.account != null && !s.account.isEmpty())
                ? "学号 " + mask(s.account) + "\n房间 " + (s.roomName == null || s.roomName.isEmpty() ? "未绑定" : s.roomName)
                : "尚未绑定学号。";
        LinearLayout panel = sheet("快捷设置", note);
        option(panel, "添加到下拉快捷面板", true, v -> addTile());
        option(panel, "切换房间", false, v -> showRoomPicker());
        option(panel, "重新登录 / 更换学号", false, v -> showLogin());
        option(panel, "清除本机账号", false, v -> confirmClear());
        option(panel, "关于与使用说明", false, v -> info());
    }

    private void confirmClear() {
        LinearLayout panel = sheet("清除本机账号",
                "将删除本机保存的学号、密码、登录令牌和当前房间绑定，并移除门锁快捷入口。此操作不可撤销。");
        option(panel, "确认清除", true, v -> {
            Store.clear(this);
            Shortcuts.remove(this);
            if (active != null) active.dismiss();
            autoOpenAfterReady = false;
            pendingNotice = "";
            opSeq++;
            setNeedSetupUi();
            key.post(() -> { if (uiState == UiState.NEED_SETUP && active == null) showLogin(); });
        });
        option(panel, "取消", false, v -> { if (active != null) active.dismiss(); });
    }

    private void addTile() {
        if (active != null) active.dismiss();
        try {
            StatusBarManager mgr = getSystemService(StatusBarManager.class);
            if (mgr == null) { notifyUser("请在下拉面板的编辑菜单中添加归寝"); return; }
            mgr.requestAddTileService(new ComponentName(this, RoomTile.class), "归寝开门",
                    Icon.createWithResource(this, R.drawable.door), getMainExecutor(), r -> {
                        if (r == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED) notifyUser("已添加归寝磁贴");
                        else if (r == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) notifyUser("归寝磁贴已在快捷面板中");
                        else notifyUser("请在快捷面板的编辑菜单中添加归寝");
                    });
        } catch (RuntimeException e) {
            notifyUser("请在下拉面板的编辑菜单中添加归寝");
        }
    }

    private void notifyUser(String msg) { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); }
}
