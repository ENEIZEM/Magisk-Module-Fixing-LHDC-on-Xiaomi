package org.eneizem.lhdcbitratefix;

import android.os.Build;
import android.os.Process;
import android.util.Log;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Runtime-only correction for the Xiaomi Android 13 Settings LHDC preference.
 * The module is scoped to com.android.settings in its Xposed metadata.
 *
 * Diagnostic strategy:
 *  - observe both ClassLoader.loadClass overloads;
 *  - proactively resolve known Settings Bluetooth classes through the app
 *    ClassLoader, following the pattern used by ExtA2DP's Android 13 module;
 *  - hook the raw ConfigStore setter, the controller reader, and the controller
 *    write method so logs show the full UI -> ConfigStore -> CodecConfig path.
 */
public final class LhdcBitrateHook implements IXposedHookLoadPackage {
    private static final String TAG = "[LHDC-V5-Bitrate-Fix]";
    private static final String LOG_TAG = "LHDC-V5-Bitrate-Fix";
    private static final String SETTINGS_PACKAGE = "com.android.settings";
    private static final String SETTINGS_BT_PREFIX =
            "com.android.settings.development.bluetooth.";
    private static final String TARGET_DEVICE = "sweet";
    private static final String TARGET_MODEL = "2209116AG";
    private static final String TARGET_BUILD = "V816.0.34.0.THGMIXM";
    private static final int TARGET_SDK = 33;
    private static final String CONFIG_STORE_SUFFIX = "BluetoothA2dpConfigStore";
    private static final String CONTROLLER_SUFFIX =
            "BluetoothLHDCAudioQualityPreferenceController";
    private static final String CODEC_CONFIG_CLASS = "android.bluetooth.BluetoothCodecConfig";

    private static final String[] DIRECT_CLASS_CANDIDATES = {
            SETTINGS_BT_PREFIX + "AbstractBluetoothDialogPreferenceController",
            SETTINGS_BT_PREFIX + "BluetoothQualityDialogPreferenceController",
            SETTINGS_BT_PREFIX + "BluetoothLHDCAudioQualityPreferenceController",
            SETTINGS_BT_PREFIX + "BluetoothA2dpConfigStore"
    };

    private static final Set<Method> HOOKED_METHODS =
            Collections.synchronizedSet(new HashSet<Method>());

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (!SETTINGS_PACKAGE.equals(lpparam.packageName)) {
            return;
        }

        log("load package: package=" + lpparam.packageName
                + ", process=" + lpparam.processName
                + ", pid=" + Process.myPid()
                + ", uid=" + Process.myUid());
        log("runtime: device=" + Build.DEVICE
                + ", model=" + Build.MODEL
                + ", incremental=" + Build.VERSION.INCREMENTAL
                + ", sdk=" + Build.VERSION.SDK_INT);
        log("app ClassLoader: " + describeLoader(lpparam.classLoader));

        if (!isSupportedBuild()) {
            log("unsupported device/ROM; hook disabled");
            return;
        }

        log("supported sweet build detected");
        installClassLoadObservers();
        probeSettingsClasses(lpparam.classLoader, "handleLoadPackage");
    }

    private static boolean isSupportedBuild() {
        return TARGET_DEVICE.equals(Build.DEVICE)
                && TARGET_MODEL.equals(Build.MODEL)
                && TARGET_BUILD.equals(Build.VERSION.INCREMENTAL)
                && Build.VERSION.SDK_INT == TARGET_SDK;
    }

    private static String describeLoader(ClassLoader loader) {
        if (loader == null) {
            return "null";
        }
        return loader.getClass().getName() + "@" + Integer.toHexString(
                System.identityHashCode(loader)) + " (" + loader + ")";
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

    private static void probeSettingsClasses(ClassLoader loader, String stage) {
        if (loader == null) {
            log("direct class probe skipped: null ClassLoader at " + stage);
            return;
        }

        log("direct class probe started at " + stage);
        for (String className : DIRECT_CLASS_CANDIDATES) {
            try {
                Class<?> clazz = loader.loadClass(className);
                log("direct class load OK: " + clazz.getName()
                        + "; definingLoader=" + describeLoader(clazz.getClassLoader()));
                dispatchTargetClass(clazz, "direct:" + stage);

                if (className.endsWith("AbstractBluetoothDialogPreferenceController")) {
                    probeConfigStoreField(clazz, stage);
                }
            } catch (ClassNotFoundException e) {
                log("direct class not present: " + className);
            } catch (Throwable t) {
                log("direct class probe failed: " + className + ": " + t);
            }
        }
        log("direct class probe finished at " + stage);
    }

    private static void probeConfigStoreField(Class<?> controllerClass, String stage) {
        for (Class<?> current = controllerClass; current != null; current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                Class<?> fieldType = field.getType();
                if ("mBluetoothA2dpConfigStore".equals(field.getName())
                        || fieldType.getSimpleName().endsWith(CONFIG_STORE_SUFFIX)) {
                    log("ConfigStore field found: " + current.getName() + "."
                            + field.getName() + " -> " + fieldType.getName()
                            + " at " + stage);
                    installConfigStoreHook(fieldType);
                }
            }
        }
    }

    private static void onClassLoaded(
            String className, Class<?> loadedClass, String overload) {
        String lowerName = className.toLowerCase(java.util.Locale.ROOT);
        if (className.endsWith(CONFIG_STORE_SUFFIX)
                || className.endsWith(CONTROLLER_SUFFIX)
                || lowerName.contains("bluetoothqualitydialogpreferencecontroller")) {
            log("target Settings class detected: " + className + " via " + overload
                    + "; definingLoader=" + describeLoader(loadedClass.getClassLoader()));
            dispatchTargetClass(loadedClass, "loadClass:" + overload);
            return;
        }

        if (lowerName.contains("lhdc") || lowerName.contains("a2dpconfigstore")) {
            log("related class observed: " + className
                    + "; definingLoader=" + describeLoader(loadedClass.getClassLoader()));
        }
    }

    private static void dispatchTargetClass(Class<?> targetClass, String stage) {
        String name = targetClass.getName();
        if (name.endsWith(CONFIG_STORE_SUFFIX)) {
            installConfigStoreHook(targetClass);
        }

        if (name.endsWith(CONTROLLER_SUFFIX)
                || name.endsWith("BluetoothQualityDialogPreferenceController")) {
            installControllerHook(targetClass);
            installWriteConfigurationDiagnostics(targetClass);
        }
    }

    private static void installConfigStoreHook(Class<?> targetClass) {
        boolean foundSetter = false;
        for (Class<?> current = targetClass; current != null; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (!"setLhdcSpecificValue".equals(method.getName())) {
                    continue;
                }

                Class<?>[] params = method.getParameterTypes();
                if (params.length != 1 || params[0] != int.class) {
                    continue;
                }

                foundSetter = true;
                if (!markHooked(method)) {
                    continue;
                }

                try {
                    XposedBridge.hookMethod(method, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            if (param.args == null || param.args.length != 1
                                    || !(param.args[0] instanceof Integer)) {
                                log("setter called with unexpected args");
                                return;
                            }

                            int original = (Integer) param.args[0];
                            int corrected = QualityMapping.toCodecSpecificValue(original);
                            log("setLhdcSpecificValue BEFORE: input=0x" + hex(original)
                                    + " (" + original + "), mapped=0x" + hex(corrected)
                                    + " (" + corrected + ")");
                            if (corrected != original) {
                                param.args[0] = corrected;
                            }
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Object value = (param.args != null && param.args.length > 0)
                                    ? param.args[0] : null;
                            log("setLhdcSpecificValue AFTER: finalArg=" + value
                                    + (value instanceof Integer
                                    ? " (0x" + hex((Integer) value) + ")" : ""));
                        }
                    });
                    log("HOOK INSTALLED: " + method.toGenericString());
                } catch (Throwable t) {
                    unmarkHooked(method);
                    log("failed to hook ConfigStore setter " + method + ": " + t);
                }
            }
        }

        if (!foundSetter) {
            log("ConfigStore setter not found in hierarchy of " + targetClass.getName());
        }
        installCreateCodecConfigDiagnostics(targetClass);
    }

    private static void installCreateCodecConfigDiagnostics(Class<?> targetClass) {
        for (Class<?> current = targetClass; current != null; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (!"createCodecConfig".equals(method.getName())
                        || method.getParameterTypes().length != 0) {
                    continue;
                }
                if (!markHooked(method)) {
                    continue;
                }

                try {
                    XposedBridge.hookMethod(method, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            Object config = param.getResult();
                            if (config == null) {
                                log("createCodecConfig AFTER: result=null; throwable="
                                        + param.getThrowable());
                                return;
                            }
                            try {
                                Object codecType = XposedHelpers.callMethod(config, "getCodecType");
                                Object specific1 = XposedHelpers.callMethod(
                                        config, "getCodecSpecific1");
                                log("createCodecConfig AFTER: codecType=" + codecType
                                        + ", codecSpecific1=" + specific1
                                        + " (0x" + Long.toHexString(
                                        ((Number) specific1).longValue()) + ")");
                            } catch (Throwable t) {
                                log("createCodecConfig result inspect failed: " + t
                                        + "; resultClass=" + config.getClass().getName());
                            }
                        }
                    });
                    log("HOOK INSTALLED: " + method.toGenericString());
                } catch (Throwable t) {
                    unmarkHooked(method);
                    log("failed to hook createCodecConfig " + method + ": " + t);
                }
            }
        }
    }

    private static void installControllerHook(Class<?> targetClass) {
        boolean foundReader = false;
        for (Class<?> current = targetClass; current != null; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (!"getCurrentA2dpSettingIndex".equals(method.getName())
                        || method.getReturnType() != int.class) {
                    continue;
                }

                Class<?>[] params = method.getParameterTypes();
                if (params.length != 1 || !CODEC_CONFIG_CLASS.equals(params[0].getName())) {
                    continue;
                }

                foundReader = true;
                if (!markHooked(method)) {
                    continue;
                }

                try {
                    XposedBridge.hookMethod(method, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.args == null || param.args.length != 1
                                    || param.args[0] == null) {
                                log("getCurrentA2dpSettingIndex AFTER: null codec config");
                                return;
                            }

                            try {
                                Object raw = XposedHelpers.callMethod(
                                        param.args[0], "getCodecSpecific1");
                                Object codecType = XposedHelpers.callMethod(
                                        param.args[0], "getCodecType");
                                if (!(raw instanceof Number)) {
                                    log("readback: unexpected codecSpecific1 type " + raw);
                                    return;
                                }

                                long codecSpecific1 = ((Number) raw).longValue();
                                Object original = param.getResult();
                                int menuPosition =
                                        QualityMapping.toMenuPosition(codecSpecific1);
                                if (menuPosition != QualityMapping.NO_MAPPING) {
                                    param.setResult(menuPosition);
                                }
                                log("getCurrentA2dpSettingIndex AFTER: codecType=" + codecType
                                        + ", codecSpecific1=0x" + Long.toHexString(codecSpecific1)
                                        + ", originalRow=" + original
                                        + ", mappedRow=" + (menuPosition == QualityMapping.NO_MAPPING
                                        ? "unchanged" : String.valueOf(menuPosition)));
                            } catch (Throwable t) {
                                log("reverse mapping failed: " + t);
                            }
                        }
                    });
                    log("HOOK INSTALLED: " + method.toGenericString());
                } catch (Throwable t) {
                    unmarkHooked(method);
                    log("failed to hook controller reader " + method + ": " + t);
                }
            }
        }

        if (!foundReader) {
            log("controller reader not found in hierarchy of " + targetClass.getName());
        }
    }

    private static void installWriteConfigurationDiagnostics(Class<?> targetClass) {
        boolean found = false;
        for (Class<?> current = targetClass; current != null; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (!"writeConfigurationValues".equals(method.getName())) {
                    continue;
                }

                Class<?>[] params = method.getParameterTypes();
                if (params.length > 1
                        || (params.length == 1 && params[0] != int.class)) {
                    continue;
                }

                found = true;
                if (!markHooked(method)) {
                    continue;
                }

                try {
                    XposedBridge.hookMethod(method, new XC_MethodHook() {
                        @Override
                        protected void beforeHookedMethod(MethodHookParam param) {
                            log("writeConfigurationValues BEFORE: method="
                                    + method.toGenericString()
                                    + ", args=" + Arrays.toString(param.args)
                                    + ", receiver=" + param.thisObject.getClass().getName());
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            log("writeConfigurationValues AFTER: method="
                                    + method.getName()
                                    + ", args=" + Arrays.toString(param.args)
                                    + ", throwable=" + param.getThrowable());
                        }
                    });
                    log("HOOK INSTALLED: " + method.toGenericString());
                } catch (Throwable t) {
                    unmarkHooked(method);
                    log("failed to hook writeConfigurationValues " + method + ": " + t);
                }
            }
        }

        if (!found) {
            log("writeConfigurationValues not found in " + targetClass.getName()
                    + " hierarchy");
        }
    }

    private static boolean markHooked(Method method) {
        synchronized (HOOKED_METHODS) {
            if (HOOKED_METHODS.contains(method)) {
                return false;
            }
            HOOKED_METHODS.add(method);
            return true;
        }
    }

    private static void unmarkHooked(Method method) {
        synchronized (HOOKED_METHODS) {
            HOOKED_METHODS.remove(method);
        }
    }

    private static String hex(int value) {
        return String.format("%04X", value & 0xFFFF);
    }

    private static void log(String message) {
        XposedBridge.log(TAG + " " + message);
        Log.i(LOG_TAG, message);
    }
}
