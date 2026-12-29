package cn.localkit.room604;

import android.content.Context;
import android.content.res.AssetManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Tiny offline solver for the school's 4-character picture captcha.
 *
 * The captcha draws four thick coloured glyphs from a fixed 34-character set
 * (1-9, A-Z except O) plus thin noise lines. We keep connected components of a
 * colour with area >= 100 (noise lines are thinner/smaller; a whole captcha with
 * a different split is simply skipped), sort them left to right, normalise each
 * glyph box to 24x24 and classify it by nearest of 464 labelled glyph templates
 * shipped in assets/captcha_templates.bin (34.8 KB, no network, no model runtime).
 *
 * It only returns an answer when all four glyphs are well separated from the
 * second-best class (distance <= 0.08 and margin >= 0.02); otherwise null, and
 * the caller fetches another captcha or falls back to the manual input dialog.
 */
final class CaptchaSolver {
    private static final double W_PENALTY = 0.05;
    private static final double MAX_D1 = 0.08;
    private static final double MIN_MARGIN = 0.02;
    private static final int N_LONGS = 9; // 576 bits
    private static volatile boolean loaded = false;
    private static int count = 0;
    private static char[] labels;
    private static int[] tw, th;
    private static long[] bits;

    private CaptchaSolver() {}

    static final class Comp {
        int x0, x1, y0, y1;
        int[] pts;
    }

    private static synchronized void ensureLoaded(Context ctx) throws Exception {
        if (loaded) return;
        AssetManager am = ctx.getApplicationContext().getAssets();
        try (InputStream is = am.open("captcha_templates.bin")) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) >= 0) bo.write(buf, 0, n);
            byte[] data = bo.toByteArray();
            if (data.length < 10 || data[0] != 'R' || data[1] != '6' || data[2] != '0' || data[3] != '4' || data[4] != 'T' || data[5] != '1')
                throw new IllegalStateException("bad templates asset");
            ByteBuffer bb = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN);
            bb.position(6);
            count = bb.getInt();
            labels = new char[count];
            tw = new int[count];
            th = new int[count];
            bits = new long[count * N_LONGS];
            for (int i = 0; i < count; i++) {
                labels[i] = (char) (bb.get() & 0xFF);
                tw[i] = bb.get() & 0xFF;
                th[i] = bb.get() & 0xFF;
                for (int k = 0; k < N_LONGS; k++) bits[i * N_LONGS + k] = bb.getLong();
            }
            loaded = true;
        }
    }

    /** Returns a 4-character uppercase code only when confident; otherwise null. */
    static String solve(Context ctx, byte[] png) {
        try {
            ensureLoaded(ctx);
            Bitmap bmp = BitmapFactory.decodeByteArray(png, 0, png.length);
            if (bmp == null) return null;
            int w = bmp.getWidth(), h = bmp.getHeight();
            if (w <= 0 || h <= 0 || w > 400 || h > 200) return null;
            int[] px = new int[w * h];
            bmp.getPixels(px, 0, w, 0, 0, w, h);
            boolean[] vis = new boolean[w * h];
            List<Comp> comps = new ArrayList<>();
            ArrayDeque<Integer> q = new ArrayDeque<>();
            for (int s = 0; s < px.length; s++) {
                if (vis[s]) continue;
                int color = px[s] & 0xFFFFFF;
                if (color == 0xFFFFFF) { vis[s] = true; continue; }
                q.clear();
                q.add(s);
                vis[s] = true;
                ArrayList<Integer> pts = new ArrayList<>();
                int x0 = w, x1 = -1, y0 = h, y1 = -1;
                while (!q.isEmpty()) {
                    int cur = q.poll();
                    pts.add(cur);
                    int cx = cur % w, cy = cur / w;
                    if (cx < x0) x0 = cx;
                    if (cx > x1) x1 = cx;
                    if (cy < y0) y0 = cy;
                    if (cy > y1) y1 = cy;
                    for (int dy = -1; dy <= 1; dy++) {
                        int ny = cy + dy;
                        if (ny < 0 || ny >= h) continue;
                        for (int dx = -1; dx <= 1; dx++) {
                            int nx = cx + dx;
                            if (nx < 0 || nx >= w) continue;
                            int ni = ny * w + nx;
                            if (!vis[ni] && (px[ni] & 0xFFFFFF) == color) {
                                vis[ni] = true;
                                q.add(ni);
                            }
                        }
                    }
                }
                if (pts.size() >= 100) {
                    Comp c = new Comp();
                    c.x0 = x0; c.x1 = x1; c.y0 = y0; c.y1 = y1;
                    c.pts = new int[pts.size()];
                    for (int k = 0; k < pts.size(); k++) c.pts[k] = pts.get(k);
                    comps.add(c);
                }
            }
            if (comps.size() != 4) return null;
            comps.sort(Comparator.comparingInt(c -> c.x0));
            StringBuilder code = new StringBuilder(4);
            for (Comp c : comps) {
                int cw = c.x1 - c.x0 + 1, ch = c.y1 - c.y0 + 1;
                if (cw > 42 || ch > 40 || ch < 20) return null;
                boolean[] mark = new boolean[w * h];
                for (int idx : c.pts) mark[idx] = true;
                long[] f = new long[N_LONGS];
                for (int j = 0; j < 24; j++) {
                    int sy = c.y0 + (int) ((j + 0.5) * ch / 24.0);
                    for (int i = 0; i < 24; i++) {
                        int sx = c.x0 + (int) ((i + 0.5) * cw / 24.0);
                        if (mark[sy * w + sx]) {
                            int k = j * 24 + i;
                            f[k >> 6] |= 1L << (k & 63);
                        }
                    }
                }
                double[] best = new double[256];
                Arrays.fill(best, 1e9);
                for (int t = 0; t < count; t++) {
                    int ham = 0;
                    int base = t * N_LONGS;
                    for (int k = 0; k < N_LONGS; k++) ham += Long.bitCount(f[k] ^ bits[base + k]);
                    double dw = (tw[t] - cw) / 10.0;
                    double d = ham / 576.0 + W_PENALTY * dw * dw;
                    int li = labels[t] & 0xFF;
                    if (d < best[li]) best[li] = d;
                }
                double d1 = 1e9, d2 = 1e9;
                int bestChar = 0;
                for (int li = 33; li < 127; li++) {
                    double d = best[li];
                    if (d < d1) { d2 = d1; d1 = d; bestChar = li; }
                    else if (d < d2) { d2 = d; }
                }
                if (bestChar == 0 || d1 > MAX_D1 || (d2 - d1) < MIN_MARGIN) return null;
                code.append((char) bestChar);
            }
            return code.toString();
        } catch (Throwable t) {
            return null;
        }
    }
}