package com.nic.colors;

import android.graphics.PorterDuff;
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

    // Edit this table to add apps / change colors (0xAARRGGBB).
    private static Integer colorFor(String pkg) {
        if (pkg == null) return null;
        switch (pkg) {
            case "org.telegram.messenger":
            case "org.telegram.messenger.web":
            case "org.thunderdog.challegram":
            case "fork.risin42.nagramx":     // Nagram X Fork
                return 0xFF2AABEE;           // Telegram blue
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
                    || n.equals("setImageDrawable") || n.equals("onDraw");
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
        XposedBridge.log("NIC: hooked " + hooked + " methods");
        for (java.lang.reflect.Field f : c.getDeclaredFields()) XposedBridge.log("NIC field: " + f);
    }
}
