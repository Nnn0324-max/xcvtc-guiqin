package cn.localkit.room604;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import java.lang.ref.WeakReference;

/** One-shot Quick Settings button. No tile state represents the physical lock. */
public final class RoomTile extends TileService {
    private static final long FEEDBACK_MS = 1200L;
    private static final Handler UI = new Handler(Looper.getMainLooper());

    // The system may replace the service while the shade is closed. Keep one
    // main-thread gate across instances, and never pin a destroyed service.
    private static WeakReference<RoomTile> visible = new WeakReference<>(null);
    private static boolean running;
    private static long feedbackUntil;
    private static String feedback = "";
    private static int tapId;
    private static final Runnable RESTORE = () -> {
        feedbackUntil = 0;
        feedback = "";
        renderVisible();
    };
    private boolean destroyed;

    @Override public void onStartListening() {
        super.onStartListening();
        visible = new WeakReference<>(this);
        render();
    }

    @Override public void onStopListening() {
        detach();
        super.onStopListening();
    }

    private void detach() {
        if (visible.get() == this) visible.clear();
    }

    @Override public void onDestroy() {
        destroyed = true;
        detach();
        super.onDestroy();
    }

    private static void renderVisible() {
        RoomTile service = visible.get();
        if (service != null && !service.destroyed) service.render();
    }

    private void render() {
        Tile tile = getQsTile();
        if (tile == null) return;
        Session s = Store.load(this);
        String label = tileLabel(s);
        boolean ready = s != null && s.account != null && !s.account.isEmpty();
        String text;
        if (running) text = "正在开门…";
        else if (!ready) text = "未登录";
        else if (SystemClock.elapsedRealtime() < feedbackUntil) text = feedback;
        else text = "点按开门";
        // Remain a neutral action even when the request succeeds.
        tile.setState(Tile.STATE_INACTIVE);
        tile.setLabel(label);
        tile.setSubtitle(text);
        tile.setStateDescription(text);
        tile.setContentDescription(label + "，" + text + (!ready ? "，点按打开应用" : ""));
        tile.updateTile();
    }

    private static String tileLabel(Session s) {
        if (s == null || s.roomName == null || s.roomName.trim().isEmpty()) return "归寝";
        String shortName = Session.shortName(s.roomName);
        if (shortName.length() > 6) shortName = shortName.substring(shortName.length() - 6);
        return "归寝 " + shortName;
    }

    private static boolean busy() {
        return running || SystemClock.elapsedRealtime() < feedbackUntil;
    }

    @Override public void onClick() {
        super.onClick();
        if (destroyed || busy()) return;
        final int click = ++tapId;
        if (isLocked()) unlockAndRun(() -> handleClick(click));
        else handleClick(click);
    }

    private void handleClick(int click) {
        if (destroyed || click != tapId || busy() || isLocked()) return;
        ++tapId; // Consume the keyguard callback only once.
        if (!Store.hasAccount(this)) { openApp(); return; }
        UI.removeCallbacks(RESTORE);
        final Context app = getApplicationContext();
        running = true;
        renderVisible();
        try {
            new Thread(() -> performOnce(app), "room604-tile").start();
        } catch (RuntimeException ignored) {
            finish("开门失败");
        }
    }

    private static void performOnce(Context app) {
        String message = "结果未确认";
        try {
            UnlockEngine.Outcome result = UnlockEngine.unlock(app, null);
            if (result != null) message = result.ok ? "指令已下发" : "开门失败";
        } catch (RuntimeException ignored) {
            // No automatic retry. A missing response does not establish door state.
        } finally {
            final String status = message;
            UI.post(() -> finish(status));
        }
    }

    private static void finish(String message) {
        running = false;
        feedback = message;
        feedbackUntil = SystemClock.elapsedRealtime() + FEEDBACK_MS;
        UI.removeCallbacks(RESTORE);
        UI.postDelayed(RESTORE, FEEDBACK_MS);
        renderVisible();
    }

    @SuppressWarnings("deprecation")
    private void openApp() {
        Intent home = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent pi = PendingIntent.getActivity(this, 1, home,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            startActivityAndCollapse(pi);
        } else startActivityAndCollapse(home);
    }
}
