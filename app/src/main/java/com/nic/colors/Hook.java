package com.nic.colors;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.PorterDuff;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.Set;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Keeps selected apps' status bar notification icons colored instead of the global white tint. */
public class Hook implements IXposedHookLoadPackage {
    private static final String VIEW = "com.android.systemui.statusbar.StatusBarIconView";
    private static final Set<String> SEEN = new HashSet<>();

    // Outline look: set false to keep the solid filled icons.
    private static final boolean OUTLINE = true;
    private static final int SIZE = 96;      // render size of the outline bitmap
    private static final int STROKE = 5;     // outline thickness in px at SIZE (≈2.5px on screen)

    /** Marker so we never outline our own result twice. */
    private static class Ring extends BitmapDrawable {
        Ring(Resources r, Bitmap b) { super(r, b); }
    }

    /** Turns a filled monochrome icon into its outline (transparent inside). */
    private static Drawable outline(Resources res, Drawable d) {
        if (d == null || d instanceof Ring) return d;
        try {
            Bitmap bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(bmp);
            Rect old = d.copyBounds();
            d.setBounds(0, 0, SIZE, SIZE);
            d.draw(cv);
            d.setBounds(old);
            int[] px = new int[SIZE * SIZE];
            bmp.getPixels(px, 0, SIZE, 0, 0, SIZE, SIZE);
            int[] a = new int[SIZE * SIZE];
            for (int i = 0; i < px.length; i++) a[i] = px[i] >>> 24;
            int[] tmp = new int[a.length], er = new int[a.length];
            // separable min-filter = erosion
            for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
                int m = 255;
                for (int k = -STROKE; k <= STROKE; k++) {
                    int xx = x + k; int v = (xx < 0 || xx >= SIZE) ? 0 : a[y * SIZE + xx];
                    if (v < m) m = v;
                }
                tmp[y * SIZE + x] = m;
            }
            for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) {
                int m = 255;
                for (int k = -STROKE; k <= STROKE; k++) {
                    int yy = y + k; int v = (yy < 0 || yy >= SIZE) ? 0 : tmp[yy * SIZE + x];
                    if (v < m) m = v;
                }
                er[y * SIZE + x] = m;
            }
            int[] out = new int[a.length];
            for (int i = 0; i < a.length; i++) {
                int ra = Math.max(0, a[i] - er[i]);
                out[i] = (ra << 24) | 0x00FFFFFF;      // white ring; color filter tints it
            }
            Bitmap ring = Bitmap.createBitmap(out, SIZE, SIZE, Bitmap.Config.ARGB_8888);
            return new Ring(res, ring);
        } catch (Throwable t) {
            XposedBridge.log("NIC: outline failed: " + t);
            return d;
        }
    }

    // Edit this table to add apps / change colors (0xAARRGGBB).
    private static Integer colorFor(String pkg) {
        if (pkg == null) return null;
        switch (pkg) {
            case "org.telegram.messenger":
            case "org.telegram.messenger.web":
            case "org.thunderdog.challegram":
                return 0xFF2AABEE;           // Telegram blue
            case "fork.risin42.nagramx":     // Nagram X Fork
                return 0xFF9B5CF6;           // violet
            case "com.whatsapp":
            case "com.whatsapp.w4b":
                return 0xFF25D366;           // WhatsApp green
            default:
                return null;
        }
    }

    private static String pkgOf(Object view) {
        try {
            Object icon = XposedHelpers.getObjectField(view, "mIcon");
            return icon == null ? null : (String) XposedHelpers.getObjectField(icon, "pkg");
        } catch (Throwable t) {
            XposedBridge.log("NIC: pkgOf failed: " + t);
            return null;
        }
    }

    private static void log(String where, Object view, String pkg) {
        synchronized (SEEN) {
            if (SEEN.add(where + ":" + pkg)) XposedBridge.log("NIC: " + where + " pkg=" + pkg
                    + (colorFor(pkg) != null ? " (MATCH)" : ""));
        }
    }

    /** Force the color directly on the ImageView, on top of whatever SystemUI did. */
    private static void force(Object view, int col) {
        try {
            XposedHelpers.setIntField(view, "mDrawableColor", col);
        } catch (Throwable ignored) {}
        try {
            ((ImageView) view).setColorFilter(col, PorterDuff.Mode.SRC_ATOP);
        } catch (Throwable t) {
            XposedBridge.log("NIC: force failed: " + t);
        }
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!"com.android.systemui".equals(lp.packageName)) return;
        XposedBridge.log("NIC: loaded in SystemUI");
        final Class<?> c = XposedHelpers.findClassIfExists(VIEW, lp.classLoader);
        if (c == null) { XposedBridge.log("NIC: StatusBarIconView not found"); return; }

        int hooked = 0;
        for (Method m : c.getDeclaredMethods()) {
            final String n = m.getName();
            boolean tint = n.equals("setStaticDrawableColor") || n.equals("updateIconColor")
                    || n.equals("onDarkChanged") || n.equals("setDecorColor")
                    || (n.equals("set") && m.getParameterTypes().length == 1)
                    || n.equals("setImageDrawable");
            if (!tint) continue;
            try {
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        String pkg = pkgOf(p.thisObject);
                        log(n, p.thisObject, pkg);
                        Integer col = colorFor(pkg);
                        if (col != null) force(p.thisObject, col);
                    }
                });
                hooked++;
                XposedBridge.log("NIC: hooked " + m);
            } catch (Throwable t) {
                XposedBridge.log("NIC: hook failed " + m + " : " + t);
            }
        }
        if (OUTLINE) {
            try {
                XposedHelpers.findAndHookMethod(ImageView.class, "setImageDrawable", Drawable.class, new XC_MethodHook() {
                    @Override protected void beforeHookedMethod(MethodHookParam p) {
                        if (!c.isInstance(p.thisObject) || p.args[0] == null) return;
                        String pkg = pkgOf(p.thisObject);
                        if (colorFor(pkg) == null) return;
                        p.args[0] = outline(((ImageView) p.thisObject).getResources(), (Drawable) p.args[0]);
                    }
                });
                XposedBridge.log("NIC: outline hook installed");
            } catch (Throwable t) { XposedBridge.log("NIC: outline hook failed: " + t); }
        }
        XposedBridge.log("NIC: hooked " + hooked + " methods");
        for (java.lang.reflect.Field f : c.getDeclaredFields()) XposedBridge.log("NIC field: " + f);
    }
}
