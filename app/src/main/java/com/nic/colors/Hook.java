package com.nic.colors;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.IXposedHookZygoteInit;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/** Replaces selected apps' status bar notification icons with custom transparent icons. */
public class Hook implements IXposedHookLoadPackage, IXposedHookZygoteInit {
    private static final String VIEW = "com.android.systemui.statusbar.StatusBarIconView";
    private static String modulePath;
    private static final Map<String, Bitmap> CACHE = new HashMap<>();

    /** Which bundled icon (assets/<name>.png) each app gets. Edit to add apps. */
    private static String iconFor(String pkg) {
        if (pkg == null) return null;
        switch (pkg) {
            case "org.telegram.messenger":
            case "org.telegram.messenger.web":
            case "org.thunderdog.challegram":
                return "telegram";
            case "fork.risin42.nagramx":
                return "nagramx";
            case "com.whatsapp":
            case "com.whatsapp.w4b":
                return "whatsapp";
            default:
                return null;
        }
    }

    @Override
    public void initZygote(StartupParam startupParam) {
        modulePath = startupParam.modulePath;
    }

    private static synchronized Bitmap load(String name) {
        Bitmap b = CACHE.get(name);
        if (b != null || modulePath == null) return b;
        try (ZipFile zf = new ZipFile(modulePath)) {
            ZipEntry e = zf.getEntry("assets/" + name + ".png");
            if (e == null) return null;
            try (InputStream in = zf.getInputStream(e)) {
                b = BitmapFactory.decodeStream(in);
            }
            if (b != null) CACHE.put(name, b);
        } catch (Throwable ignored) {}
        return b;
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
        if (c == null) return;

        // Swap in our icon whenever SystemUI sets the drawable.
        try {
            XposedHelpers.findAndHookMethod(ImageView.class, "setImageDrawable", Drawable.class, new XC_MethodHook() {
                @Override protected void beforeHookedMethod(MethodHookParam p) {
                    if (!c.isInstance(p.thisObject) || p.args[0] == null) return;
                    if (p.args[0] instanceof Own) return;
                    String name = iconFor(pkgOf(p.thisObject));
                    if (name == null) return;
                    Bitmap bmp = load(name);
                    if (bmp != null) p.args[0] = new Own(((ImageView) p.thisObject).getResources(), bmp);
                }
            });
        } catch (Throwable ignored) {}

        // Remove the white tint SystemUI applies, so our own colors show.
        for (java.lang.reflect.Method m : c.getDeclaredMethods()) {
            String n = m.getName();
            if (!(n.equals("setStaticDrawableColor") || n.equals("updateIconColor")
                    || n.equals("onDarkChanged") || n.equals("setDecorColor")
                    || (n.equals("set") && m.getParameterTypes().length == 1))) continue;
            try {
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override protected void afterHookedMethod(MethodHookParam p) {
                        if (iconFor(pkgOf(p.thisObject)) == null) return;
                        try { ((ImageView) p.thisObject).setColorFilter(null); } catch (Throwable ignored) {}
                    }
                });
            } catch (Throwable ignored) {}
        }
    }

    /** Marker so our own drawable is never replaced twice. */
    private static class Own extends BitmapDrawable {
        Own(android.content.res.Resources r, Bitmap b) { super(r, b); }
    }
}
