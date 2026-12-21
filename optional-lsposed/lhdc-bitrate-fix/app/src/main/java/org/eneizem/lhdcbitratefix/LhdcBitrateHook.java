package org.eneizem.lhdcbitratefix;

import android.os.Build;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Runtime-only correction for the Xiaomi Android 13 Settings LHDC preference.
 * The module is scoped to com.android.settings in its Xposed metadata.
 */
public final class LhdcBitrateHook implements IXposedHookLoadPackage {
    private static final String TAG = "[LHDC-V5-Bitrate-Fix]";
    private static final String SETTINGS_PACKAGE = "com.android.settings";
    private static final String TARGET_DEVICE = "sweet";
    private static final String TARGET_MODEL = "2209116AG";
    private static final String TARGET_BUILD = "V816.0.34.0.THGMIXM";
    private static final int TARGET_SDK = 33;
    private static final String CONFIG_STORE_SUFFIX = "BluetoothA2dpConfigStore";
    private static final String CONTROLLER_SUFFIX =
            "BluetoothLHDCAudioQualityPreferenceController";
    private static final String CODEC_CONFIG_CLASS = "android.bluetooth.BluetoothCodecConfig";

    private static final Map<Class<?>, Boolean> HOOKED_CLASSES =
            Collections.synchronizedMap(new WeakHashMap<Class<?>, Boolean>());

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!SETTINGS_PACKAGE.equals(lpparam.packageName)) {
            return;
        }

        if (!isSupportedBuild()) {
            log("unsupported device/ROM; hook disabled");
            return;
        }

        log("supported sweet build detected; waiting for LHDC classes");
        installClassLoadObservers();
    }

    private static boolean isSupportedBuild() {
        return TARGET_DEVICE.equals(Build.DEVICE)
                && TARGET_MODEL.equals(Build.MODEL)
                && TARGET_BUILD.equals(Build.VERSION.INCREMENTAL)
                && Build.VERSION.SDK_INT == TARGET_SDK;
    }

    private static void installClassLoadObservers() {
        boolean oneArgInstalled = installClassLoadObserver(
                "loadClass(String)", new Class<?>[]{String.class});
        boolean twoArgInstalled = installClassLoadObserver(
                "loadClass(String, boolean)", new Class<?>[]{String.class, boolean.class});

        log("class-load observers status: loadClass(String)=" + oneArgInstalled
                + ", loadClass(String, boolean)=" + twoArgInstalled);
        if (!oneArgInstalled && !twoArgInstalled) {
            log("ERROR: no ClassLoader loadClass observer could be installed");
        }
    }

    private static boolean installClassLoadObserver(
            final String overload, Class<?>[] parameterTypes) {
        try {
            Object[] hookArgs = new Object[parameterTypes.length + 1];
            for (int i = 0; i < parameterTypes.length; i++) {
                hookArgs[i] = parameterTypes[i];
            }
            hookArgs[parameterTypes.length] = new XC_MethodHook() {
                @Override
                protected void afterHookedMethod(MethodHookParam param) {
                    if (param.hasThrowable()) {
                        return;
                    }

                    Object nameArg = param.args[0];
                    Object result = param.getResult();
                    if (!(nameArg instanceof String) || !(result instanceof Class<?>)) {
                        return;
                    }

                    String className = (String) nameArg;
                    Class<?> loadedClass = (Class<?>) result;
                    onClassLoaded(className, loadedClass, overload);
                }
            };

            XposedHelpers.findAndHookMethod(
                    ClassLoader.class, "loadClass", hookArgs);
            log("observer installed for ClassLoader." + overload);
            return true;
        } catch (Throwable t) {
            log("failed to install observer for ClassLoader." + overload + ": " + t);
            return false;
        }
    }

    private static void onClassLoaded(
            String className, Class<?> loadedClass, String overload) {
        if (className.endsWith(CONFIG_STORE_SUFFIX)) {
            log("target class detected: " + className + " via " + overload);
            installConfigStoreHook(loadedClass);
            return;
        }

        if (className.endsWith(CONTROLLER_SUFFIX)) {
            log("target class detected: " + className + " via " + overload);
            installControllerHook(loadedClass);
            return;
        }

        String lowerName = className.toLowerCase(java.util.Locale.ROOT);
        if (lowerName.contains("lhdc") || lowerName.contains("a2dpconfigstore")) {
            ClassLoader loader = loadedClass.getClassLoader();
            log("LHDC-related class observed: " + className
                    + "; loader=" + (loader == null ? "bootstrap" : loader.getClass().getName()));
        }
    }

    private static void installConfigStoreHook(Class<?> targetClass) {
        if (alreadyHooked(targetClass)) {
            return;
        }

        for (Method method : targetClass.getDeclaredMethods()) {
            if (!"setLhdcSpecificValue".equals(method.getName())) {
                continue;
            }

            Class<?>[] params = method.getParameterTypes();
            if (params.length != 1 || params[0] != int.class) {
                continue;
            }

            try {
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        if (param.args == null || param.args.length != 1
                                || !(param.args[0] instanceof Integer)) {
                            return;
                        }

                        int original = (Integer) param.args[0];
                        int corrected = QualityMapping.toCodecSpecificValue(original);
                        if (corrected != original) {
                            param.args[0] = corrected;
                            log("forward map: 0x" + hex(original)
                                    + " -> 0x" + hex(corrected));
                        }
                    }
                });
                markHooked(targetClass);
                log("hooked " + targetClass.getName() + ".setLhdcSpecificValue(int)");
                return;
            } catch (Throwable t) {
                log("failed to hook ConfigStore setter: " + t);
                return;
            }
        }

        log("ConfigStore setter not found in " + targetClass.getName());
    }

    private static void installControllerHook(Class<?> targetClass) {
        if (alreadyHooked(targetClass)) {
            return;
        }

        for (Method method : targetClass.getDeclaredMethods()) {
            if (!"getCurrentA2dpSettingIndex".equals(method.getName())
                    || method.getReturnType() != int.class) {
                continue;
            }

            Class<?>[] params = method.getParameterTypes();
            if (params.length != 1 || !CODEC_CONFIG_CLASS.equals(params[0].getName())) {
                continue;
            }

            try {
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        if (param.args == null || param.args.length != 1
                                || param.args[0] == null) {
                            return;
                        }

                        try {
                            Object raw = XposedHelpers.callMethod(
                                    param.args[0], "getCodecSpecific1");
                            if (!(raw instanceof Number)) {
                                return;
                            }

                            long codecSpecific1 = ((Number) raw).longValue();
                            int menuPosition =
                                    QualityMapping.toMenuPosition(codecSpecific1);
                            if (menuPosition != QualityMapping.NO_MAPPING) {
                                Object original = param.getResult();
                                param.setResult(menuPosition);
                                if (!(original instanceof Integer)
                                        || ((Integer) original) != menuPosition) {
                                    log("reverse map: codecSpecific1=0x"
                                            + Long.toHexString(codecSpecific1)
                                            + " -> menu row " + menuPosition);
                                }
                            }
                        } catch (Throwable t) {
                            log("reverse mapping failed: " + t);
                        }
                    }
                });
                markHooked(targetClass);
                log("hooked " + targetClass.getName()
                        + ".getCurrentA2dpSettingIndex(BluetoothCodecConfig)");
                return;
            } catch (Throwable t) {
                log("failed to hook controller reader: " + t);
                return;
            }
        }

        log("controller reader not found in " + targetClass.getName());
    }

    private static boolean alreadyHooked(Class<?> clazz) {
        synchronized (HOOKED_CLASSES) {
            return HOOKED_CLASSES.containsKey(clazz);
        }
    }

    private static void markHooked(Class<?> clazz) {
        synchronized (HOOKED_CLASSES) {
            HOOKED_CLASSES.put(clazz, Boolean.TRUE);
        }
    }

    private static String hex(int value) {
        return String.format("%04X", value & 0xFFFF);
    }

    private static void log(String message) {
        XposedBridge.log(TAG + " " + message);
    }
}
