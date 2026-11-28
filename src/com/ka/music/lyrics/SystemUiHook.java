package com.ka.music.lyrics;

import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;

/** systemui 侧：把 KA Music 伪装成酷狗，让 HyperMusicCover 自己去抓 krc 逐字。 */
final class SystemUiHook {

    static final String SYSTEMUI_PKG = "com.android.systemui";
    private static final String FAKE_PKG = "com.kugou.android.lite";
    private static final String HMC_PREFIX = "com.os4.musiccover";

    private SystemUiHook() {
    }

    static void install(ClassLoader cl) {
        hookPkg(cl, "android.media.session.MediaController");
        hookPkg(cl, "android.media.session.MediaSession$Token");
        hookHmcLoader();
        XposedBridge.log(KaCore.TAG + ": systemui hook ready");
    }

    /** 等 HMC 的类被加载时，抓住它自己的 ClassLoader，并探测内部结构。 */
    private static void hookHmcLoader() {
        try {
            java.util.Set<XC_MethodHook.Unhook> unhooks = XposedBridge.hookAllMethods(
                    ClassLoader.class, "loadClass", new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                Object r = param.getResult();
                                if (!(r instanceof Class)) {
                                    return;
                                }
                                if (!((Class<?>) r).getName().startsWith(HMC_PREFIX)) {
                                    return;
                                }
                                probeHmc((ClassLoader) param.thisObject);
                            } catch (Throwable ignored) {
                            }
                        }
                    });
            PROBE_UNHOOKS = unhooks;
        } catch (Throwable t) {
            XposedBridge.log(KaCore.TAG + ": loader hook failed " + t);
        }
    }

    private static volatile java.util.Set<XC_MethodHook.Unhook> PROBE_UNHOOKS;
    private static volatile boolean probed;

    private static void probeHmc(ClassLoader cl) {
        if (probed) {
            return;
        }
        probed = true;
        XposedBridge.log(KaCore.TAG + ": HMC loader = " + cl);
        // 探测完就把 loadClass 的钩子摘掉，别一直拖慢类加载
        try {
            java.util.Set<XC_MethodHook.Unhook> u = PROBE_UNHOOKS;
            if (u != null) {
                for (XC_MethodHook.Unhook x : u) {
                    x.unhook();
                }
            }
        } catch (Throwable ignored) {
        }
        for (String n : new String[]{"eo", "um1", "le", "ne", "vj2"}) {
            try {
                Class<?> c = Class.forName(n, false, cl);
                XposedBridge.log(KaCore.TAG + ": found " + n + " -> " + c);
                if (n.equals("le") || n.equals("ne")) {
                    for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                        XposedBridge.log(KaCore.TAG + ": field " + n + "." + f.getName()
                                + ":" + f.getType().getSimpleName());
                    }
                }
            } catch (Throwable t) {
                XposedBridge.log(KaCore.TAG + ": miss " + n + " " + t);
            }
        }
        installLyricsHook(cl);
    }

    /**
     * 给 HMC 的行模型补上逐字。
     * 它把 Lyricon 的 RichLyricLine 转成内部行模型时会把 words 丢掉，
     * 这里在转换完成后，按行把词列表塞回去，它自己就会按词渲染。
     */
    private static void installLyricsHook(final ClassLoader cl) {
        try {
            Class<?> cUm1 = Class.forName("um1", false, cl);
            java.lang.reflect.Method target = null;
            for (java.lang.reflect.Method m : cUm1.getDeclaredMethods()) {
                if (!"d".equals(m.getName()) || m.getParameterCount() != 2) {
                    continue;
                }
                if (m.getParameterTypes()[1] != String.class) {
                    continue;
                }
                if (!java.util.ArrayList.class.isAssignableFrom(m.getReturnType())) {
                    continue;
                }
                target = m;
                break;
            }
            if (target == null) {
                XposedBridge.log(KaCore.TAG + ": um1.d not found");
                return;
            }
            final Class<?> cNe = Class.forName("ne", false, cl);
            java.lang.reflect.Constructor<?> found = null;
            for (java.lang.reflect.Constructor<?> c : cNe.getDeclaredConstructors()) {
                Class<?>[] ps = c.getParameterTypes();
                if (ps.length == 3 && ps[0] == long.class && ps[1] == long.class
                        && ps[2] == String.class) {
                    found = c;
                    break;
                }
            }
            if (found == null) {
                XposedBridge.log(KaCore.TAG + ": ne has no ctor, fallback to Unsafe");
            }
            final java.lang.reflect.Constructor<?> neCtor = found;
            if (neCtor != null) {
                neCtor.setAccessible(true);
            }
            XposedBridge.hookMethod(target, new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        Object outObj = param.getResult();
                        if (!(outObj instanceof java.util.ArrayList)) {
                            return;
                        }
                        fillWords((java.util.ArrayList<?>) outObj, param.args[0], cl, neCtor, cNe);
                    } catch (Throwable t) {
                        XposedBridge.log(KaCore.TAG + ": fill failed " + t);
                    }
                }
            });
            XposedBridge.log(KaCore.TAG + ": hook " + target);
            hookPlatformResolver(cl);
        } catch (Throwable t) {
            XposedBridge.log(KaCore.TAG + ": lyrics hook failed " + t);
        }
    }

    /** 直接在 HMC 的平台识别方法上换包名，比从系统方法里猜调用栈可靠。 */
    private static void hookPlatformResolver(ClassLoader cl) {
        try {
            Class<?> cEo = Class.forName("eo", false, cl);
            for (final java.lang.reflect.Method m : cEo.getDeclaredMethods()) {
                if (!"V".equals(m.getName()) || m.getParameterCount() != 1
                        || m.getParameterTypes()[0] != String.class) {
                    continue;
                }
                XposedBridge.hookMethod(m, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (KaCore.TARGET_PKG.equals(param.args[0])) {
                            param.args[0] = FAKE_PKG;
                        }
                    }
                });
                XposedBridge.log(KaCore.TAG + ": hook platform resolver " + m);
                return;
            }
            XposedBridge.log(KaCore.TAG + ": eo.V not found");
        } catch (Throwable t) {
            XposedBridge.log(KaCore.TAG + ": resolver hook failed " + t);
        }
    }

    private static void fillWords(java.util.ArrayList<?> rows, Object db3,
                                  ClassLoader cl, java.lang.reflect.Constructor<?> neCtor,
                                  Class<?> cNe) {
        try {
            java.lang.reflect.Field fLines = db3.getClass().getDeclaredField("h");
            fLines.setAccessible(true);
            Object srcObj = fLines.get(db3);
            if (!(srcObj instanceof java.util.List)) {
                return;
            }
            java.util.List<?> src = (java.util.List<?>) srcObj;
            int filled = 0;
            for (int i = 0; i < rows.size() && i < src.size(); i++) {
                Object row = rows.get(i);
                Object rich = src.get(i);
                if (row == null || rich == null) {
                    continue;
                }
                java.lang.reflect.Field fWords = rich.getClass().getDeclaredField("g");
                fWords.setAccessible(true);
                Object wObj = fWords.get(rich);
                if (!(wObj instanceof java.util.List)) {
                    continue;
                }
                java.util.List<?> words = (java.util.List<?>) wObj;
                if (words.isEmpty()) {
                    continue;
                }
                java.util.ArrayList<Object> out = new java.util.ArrayList<>(words.size());
                for (Object w : words) {
                    if (w == null) {
                        continue;
                    }
                    long start = 0L;
                    long end = 0L;
                    int longs = 0;
                    String text = null;
                    for (java.lang.reflect.Field f : w.getClass().getDeclaredFields()) {
                        f.setAccessible(true);
                        Class<?> t = f.getType();
                        if (t == long.class) {
                            long v = f.getLong(w);
                            if (longs == 0) {
                                start = v;
                            } else if (longs == 1) {
                                end = v;
                            }
                            longs++;
                        } else if (t == String.class && text == null) {
                            text = (String) f.get(w);
                        }
                    }
                    if (text == null) {
                        continue;
                    }
                    Object ne = neCtor != null
                            ? neCtor.newInstance(start, end, text)
                            : allocInstance(cNe);
                    if (neCtor == null) {
                        setField(ne, "a", start);
                        setField(ne, "b", end);
                        setField(ne, "c", text);
                    }
                    out.add(ne);
                }
                if (out.isEmpty()) {
                    continue;
                }
                java.lang.reflect.Field fRow = row.getClass().getField("f");
                fRow.setAccessible(true);
                fRow.set(row, out);
                filled++;
            }
            if (filled > 0) {
                XposedBridge.log(KaCore.TAG + ": words filled on " + filled + " lines");
            }
        } catch (Throwable t) {
            XposedBridge.log(KaCore.TAG + ": fillWords " + t);
        }
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        java.lang.reflect.Field f = target.getClass().getField(name);
        f.setAccessible(true);
        f.set(target, value);
    }

    /** ne 被 R8 删成了纯字段类，没有构造器，只能用 Unsafe 直接分配再填字段。 */
    private static Object allocInstance(Class<?> c) throws Exception {
        java.lang.reflect.Field f = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
        f.setAccessible(true);
        Object unsafe = f.get(null);
        return unsafe.getClass().getMethod("allocateInstance", Class.class).invoke(unsafe, c);
    }

    private static void hookPkg(ClassLoader cl, String name) {
        try {
            Class<?> c = XposedHelpers.findClass(name, cl);
            XposedHelpers.findAndHookMethod(c, "getPackageName", new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    try {
                        if (!KaCore.TARGET_PKG.equals(param.getResult())) {
                            return;
                        }
                        if (fromHmc()) {
                            param.setResult(FAKE_PKG);
                        }
                    } catch (Throwable ignored) {
                    }
                }
            });
        } catch (Throwable t) {
            XposedBridge.log(KaCore.TAG + ": hook " + name + " failed " + t);
        }
    }

    private static boolean fromHmc() {
        StackTraceElement[] st = new Throwable().getStackTrace();
        for (int i = 2; i < st.length; i++) {
            if (st[i].getClassName().startsWith(HMC_PREFIX)) {
                return true;
            }
        }
        return false;
    }
}