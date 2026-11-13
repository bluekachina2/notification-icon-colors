package com.nic.colors;

import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ColorFilter;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.widget.ImageView;

import java.io.InputStream;
import java.lang.reflect.Method;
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

/**
 * Replaces the small status bar icons of Telegram, WhatsApp and NagramX with
 * the bundled PNGs and stops SystemUI from tinting them.
 * Patched for Android 14 (Motorola SystemUI): StatusBarIconView.onDarkChanged
 * now calls ImageView.setImageTintList, so tint list AND color filter are cleared.
 */
public class Hook implements IXposedHookZygoteInit, IXposedHookLoadPackage {

    private static final String TAG = "[NotifIconColors] ";
    private static final String SYSTEMUI = "com.android.systemui";
    private static final String ICON_VIEW = "com.android.systemui.statusbar.StatusBarIconView";

    private static final Map<String, String> PKG = new HashMap<>();
    static {
        PKG.put("org.telegram.messenger", "telegram");
        PKG.put("org.telegram.messenger.web", "telegram");
        PKG.put("org.thunderdog.challegram", "telegram");
        PKG.put("com.whatsapp", "whatsapp");
        PKG.put("com.whatsapp.w4b", "whatsapp");
        PKG.put("fork.risin42.nagramx", "nagramx");
    }

    private static final Map<String, Bitmap> RAW = new HashMap<>();
    private static final Map<String, Bitmap> SCALED = new HashMap<>();

    private static String modulePath;
    private static volatile Class<?> viewClass;

    @Override
    public void initZygote(StartupParam startupParam) {
        modulePath = startupParam.modulePath;
    }

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) {
        if (!SYSTEMUI.equals(lp.packageName)) return;

        Class<?> c = XposedHelpers.findClassIfExists(ICON_VIEW, lp.classLoader);
        if (c == null) {
            XposedBridge.log(TAG + "StatusBarIconView not found");
            return;
        }
        viewClass = c;

        // 1) swap the drawable (method lives in AnimatedImageView / ImageView, so walk up)
        try {
            Method m = findInHierarchy(c, "setImageDrawable", Drawable.class);
            if (m != null) {
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam p) {
                        if (p.args[0] == null || !viewClass.isInstance(p.thisObject)) return;
                        String name = assetFor(p.thisObject);
                        if (name == null) return;
                        Drawable d = drawable((ImageView) p.thisObject, name);
                        if (d != null) p.args[0] = d;
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam p) {
                        clean(p.thisObject);
                    }
                });
            } else {
                XposedBridge.log(TAG + "setImageDrawable not found");
            }
        } catch (Throwable t) {
            XposedBridge.log(t);
        }

        // 2) never let SystemUI tint / filter our icons
        try {
            XposedHelpers.findAndHookMethod(ImageView.class, "setColorFilter", ColorFilter.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam p) {
                            if (viewClass != null && viewClass.isInstance(p.thisObject)
                                    && assetFor(p.thisObject) != null) {
                                p.args[0] = null;
                            }
                        }
                    });
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
        try {
            XposedHelpers.findAndHookMethod(ImageView.class, "setImageTintList", ColorStateList.class,
                    new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam p) {
                            if (viewClass != null && viewClass.isInstance(p.thisObject)
                                    && assetFor(p.thisObject) != null) {
                                p.args[0] = null;
                            }
                        }
                    });
        } catch (Throwable t) {
            XposedBridge.log(t);
        }

        // 3) belt and braces: clear again after the SystemUI color methods ran
        XC_MethodHook cleaner = new XC_MethodHook() {
            @Override
            protected void afterHookedMethod(MethodHookParam p) {
                clean(p.thisObject);
            }
        };
        String[] names = {"updateIconColor", "setStaticDrawableColor", "setDecorColor", "onDarkChanged"};
        for (String n : names) {
            try {
                XposedBridge.hookAllMethods(c, n, cleaner);
            } catch (Throwable t) {
                XposedBridge.log(t);
            }
        }
        XposedBridge.log(TAG + "hooked StatusBarIconView");
    }

    // ---------------------------------------------------------------- helpers

    private static Method findInHierarchy(Class<?> c, String name, Class<?>... params) {
        for (; c != null; c = c.getSuperclass()) {
            try {
                return c.getDeclaredMethod(name, params);
            } catch (NoSuchMethodException ignored) {
            }
        }
        return null;
    }

    /** Asset name for this icon view, or null if it is not one of our apps. */
    private static String assetFor(Object view) {
        try {
            Object icon = XposedHelpers.getObjectField(view, "mIcon");
            if (icon == null) return null;
            Object pkg = XposedHelpers.getObjectField(icon, "pkg");
            return pkg == null ? null : PKG.get((String) pkg);
        } catch (Throwable t) {
            return null;
        }
    }

    private static void clean(Object view) {
        try {
            if (viewClass == null || !viewClass.isInstance(view) || assetFor(view) == null) return;
            ImageView v = (ImageView) view;
            v.setColorFilter((ColorFilter) null);
            v.setImageTintList(null);
        } catch (Throwable t) {
            XposedBridge.log(t);
        }
    }

    private static Bitmap raw(String name) {
        synchronized (RAW) {
            Bitmap b = RAW.get(name);
            if (b != null || modulePath == null) return b;
            try (ZipFile zf = new ZipFile(modulePath)) {
                ZipEntry e = zf.getEntry("assets/" + name + ".png");
                if (e != null) {
                    try (InputStream in = zf.getInputStream(e)) {
                        b = BitmapFactory.decodeStream(in);
                    }
                }
            } catch (Throwable t) {
                XposedBridge.log(t);
            }
            if (b != null) RAW.put(name, b);
            return b;
        }
    }

    private static Drawable drawable(ImageView v, String name) {
        try {
            Resources res = v.getResources();
            int size = 0;
            try {
                size = XposedHelpers.getIntField(v, "mStatusBarIconSize");
            } catch (Throwable ignored) {
            }
            if (size <= 0) size = Math.round(res.getDisplayMetrics().density * 24f);

            Bitmap src = raw(name);
            if (src == null) return null;

            String key = name + "@" + size;
            Bitmap scaled;
            synchronized (SCALED) {
                scaled = SCALED.get(key);
                if (scaled == null) {
                    scaled = Bitmap.createScaledBitmap(src, size, size, true);
                    scaled.setDensity(res.getDisplayMetrics().densityDpi);
                    SCALED.put(key, scaled);
                }
            }
            return new BitmapDrawable(res, scaled);
        } catch (Throwable t) {
            XposedBridge.log(t);
            return null;
        }
    }
}
