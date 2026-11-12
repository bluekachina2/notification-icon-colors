package com.nic.colors;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Keeps selected apps' status bar notification icons colored instead of the global white tint. */
public class Hook implements IXposedHookLoadPackage {
    private static final String VIEW = "com.android.systemui.statusbar.StatusBarIconView";
    private static final ThreadLocal<Boolean> BUSY = new ThreadLocal<>();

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
            return null;
        }
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!"com.android.systemui".equals(lp.packageName)) return;
        final Class<?> c = XposedHelpers.findClassIfExists(VIEW, lp.classLoader);
        if (c == null) { XposedBridge.log("NIC: StatusBarIconView not found"); return; }

        // Override the tint whenever SystemUI applies its global status-bar color.
        try {
            XposedHelpers.findAndHookMethod(c, "setStaticDrawableColor", int.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    Integer col = colorFor(pkgOf(p.thisObject));
                    if (col != null) p.args[0] = col;
                }
            });
            XposedBridge.log("NIC: hooked setStaticDrawableColor");
        } catch (Throwable t) {
            XposedBridge.log("NIC: setStaticDrawableColor hook failed: " + t);
            for (java.lang.reflect.Method m : c.getDeclaredMethods()) XposedBridge.log("NIC method: " + m);
        }

        // Also apply the color right after an icon is (re)set, in case no tint pass follows.
        try {
            for (java.lang.reflect.Method m : c.getDeclaredMethods()) {
                if (m.getName().equals("set") && m.getParameterTypes().length == 1) {
                    XposedBridge.hookMethod(m, new XC_MethodHook() {
                        @Override protected void afterHookedMethod(MethodHookParam p) {
                            if (Boolean.TRUE.equals(BUSY.get())) return;
                            Integer col = colorFor(pkgOf(p.thisObject));
                            if (col == null) return;
                            BUSY.set(true);
                            try { XposedHelpers.callMethod(p.thisObject, "setStaticDrawableColor", (int) col); }
                            catch (Throwable ignored) {}
                            finally { BUSY.set(false); }
                        }
                    });
                }
            }
        } catch (Throwable t) { XposedBridge.log("NIC: set() hook failed: " + t); }
    }
}
