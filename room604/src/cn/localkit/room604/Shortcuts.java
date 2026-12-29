package cn.localkit.room604;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import java.util.Collections;

/** Long-press app icon -> 一键开门. Uses the currently selected room of whichever account is logged in. */
final class Shortcuts {
    private static final String ID = "unlock604";

    private Shortcuts() {}

    static void publish(Context ctx) {
        try {
            ShortcutManager sm = ctx.getSystemService(ShortcutManager.class);
            if (sm == null) return;
            Intent intent = new Intent(ctx, MainActivity.class);
            intent.setAction(MainActivity.ACTION_UNLOCK);
            Session s = Store.load(ctx);
            String longLabel = s != null && s.roomName != null && !s.roomName.trim().isEmpty()
                    ? "打开 " + s.roomName.trim() : "打开已绑定的寝室门";
            ShortcutInfo info = new ShortcutInfo.Builder(ctx, ID)
                    .setShortLabel("一键开门")
                    .setLongLabel(longLabel)
                    .setIcon(Icon.createWithResource(ctx, R.drawable.door))
                    .setIntent(intent)
                    .build();
            sm.setDynamicShortcuts(Collections.singletonList(info));
        } catch (Exception ignored) {}
    }

    static void remove(Context ctx) {
        try {
            ShortcutManager sm = ctx.getSystemService(ShortcutManager.class);
            if (sm != null) sm.removeAllDynamicShortcuts();
        } catch (Exception ignored) {}
    }
}
