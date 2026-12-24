package org.eneizem.lhdcbitratefix;

import android.content.Context;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;


import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Runtime-only correction for the Xiaomi Android 13 Settings LHDC preference.
 * The module scopes itself to Settings and Bluetooth on the supported build.
 *
 * Settings mapping and persistence:
 *  - translate the selected LHDC V5 menu row before the OEM ConfigStore stores it;
 *  - persist the resulting codec configuration per paired A2DP device;
 *  - restore the selected row when the developer-options dialog is reopened.
 *
 * Bluetooth-process integration:
 *  - load the guarded QTI native helper;
 *  - after A2DP codec negotiation, reapply a saved LHDC V5 configuration for
 *    that same device, but only when LHDC V5 is the active codec and the
 *    stored configuration is selectable.
 *
 * The provider stores a hash of the Bluetooth address, never the address itself.
 */
public final class LhdcBitrateHook implements IXposedHookLoadPackage {
    private static final String TAG = "[LHDC-V5-Bitrate-Fix]";
    private static final String LOG_TAG = "LHDC-V5-Bitrate-Fix";
    // Set true only when collecting a focused diagnostic log.
    private static final boolean VERBOSE_LOGGING = false;
    private static final String SETTINGS_PACKAGE = "com.android.settings";
    private static final String BLUETOOTH_PACKAGE = "com.android.bluetooth";
    private static final String SETTINGS_BT_PREFIX =
            "com.android.settings.development.bluetooth.";
    private static final String TARGET_DEVICE = "sweet";
    private static final String TARGET_MODEL = "2209116AG";
    private static final String TARGET_BUILD = "V816.0.34.0.THGMIXM";
    private static final int TARGET_SDK = 33;
    private static final String CONFIG_STORE_SUFFIX = "BluetoothA2dpConfigStore";
    private static final String CONTROLLER_SUFFIX =
            "BluetoothLHDCAudioQualityPreferenceController";
    private static final String ABSTRACT_DIALOG_CONTROLLER_SUFFIX =
            "AbstractBluetoothDialogPreferenceController";
    private static final String CODEC_CONFIG_CLASS = "android.bluetooth.BluetoothCodecConfig";
    private static final String CODEC_STATUS_CLASS = "android.bluetooth.BluetoothCodecStatus";
    private static final String A2DP_STATE_MACHINE_CLASS =
            "com.android.bluetooth.a2dp.A2dpStateMachine";
    private static final String A2DP_SERVICE_CLASS =
            "com.android.bluetooth.a2dp.A2dpService";
    private static final int LHDC_V5_CODEC_TYPE = 19;
    private static final long REAPPLY_DELAY_MS = 400L;
    private static final long REAPPLY_COOLDOWN_MS = 3000L;

    private static final String[] DIRECT_CLASS_CANDIDATES = {
            SETTINGS_BT_PREFIX + "AbstractBluetoothDialogPreferenceController",
            SETTINGS_BT_PREFIX + "BluetoothQualityDialogPreferenceController",
            SETTINGS_BT_PREFIX + "BluetoothLHDCAudioQualityPreferenceController",
            SETTINGS_BT_PREFIX + "BluetoothA2dpConfigStore"
    };

    private static final Set<Method> HOOKED_METHODS =
            Collections.synchronizedSet(new HashSet<Method>());
    private static final Set<String> PENDING_REAPPLY =
            ConcurrentHashMap.newKeySet();
    private static final ConcurrentHashMap<String, Long> LAST_REAPPLY =
            new ConcurrentHashMap<>();

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        boolean isSettings = SETTINGS_PACKAGE.equals(lpparam.packageName);
        boolean isBluetooth = BLUETOOTH_PACKAGE.equals(lpparam.packageName);
        if (!isSettings && !isBluetooth) {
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

        if (isSettings) {
            logAlways("Settings mapping enabled for the supported ROM");
            installClassLoadObservers();
            probeSettingsClasses(lpparam.classLoader, "handleLoadPackage");
            installSettingsA2dpRequestHook(lpparam.classLoader);
        } else {
            logAlways("Bluetooth native helper startup");
            loadNativeHelper();
            installBluetoothPreferenceReapply(lpparam.classLoader);
            if (VERBOSE_LOGGING) {
                installBluetoothDiagnostics(lpparam.classLoader);
            }
        }
    }

    private static void loadNativeHelper() {
        try {
            System.loadLibrary("lhdc_qti_native");
            logAlways("Native helper library loaded; QTI patch waits for the guarded target library");
        } catch (Throwable t) {
            logAlways("Native helper load failed closed: " + t.getClass().getSimpleName()
                    + ": " + String.valueOf(t.getMessage()));
        }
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
        return loader.getClass().getName() + "@"
                + Integer.toHexString(System.identityHashCode(loader))
                + " (" + loader + ")";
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
                || className.endsWith(ABSTRACT_DIALOG_CONTROLLER_SUFFIX)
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
        if (name.endsWith(ABSTRACT_DIALOG_CONTROLLER_SUFFIX)) {
            installDialogPreferenceReadbackHook(targetClass);
        }
        if (name.endsWith(CONTROLLER_SUFFIX)) {
            installDialogPreferenceReadbackHook(targetClass);
        }

        if (VERBOSE_LOGGING && (name.endsWith(CONTROLLER_SUFFIX)
                || name.endsWith("BluetoothQualityDialogPreferenceController"))) {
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
        if (VERBOSE_LOGGING) {
            installCreateCodecConfigDiagnostics(targetClass);
        }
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
                            log("createCodecConfig AFTER: " + describeCodecConfig(config));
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


    /**
     * Persists the exact codec configuration produced by the OEM LHDC quality
     * controller. This hook is on the concrete writeConfigurationValues(int)
     * method, which is reached only for an explicit dialog selection.
     */
    private static void installWriteConfigurationPersistence(Class<?> targetClass) {
        boolean found = false;
        for (Class<?> current = targetClass; current != null; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (!"writeConfigurationValues".equals(method.getName())) {
                    continue;
                }
                Class<?>[] params = method.getParameterTypes();
                if (params.length != 1 || params[0] != int.class) {
                    continue;
                }

                found = true;
                if (!markHooked(method)) {
                    continue;
                }
                try {
                    XposedBridge.hookMethod(method, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.hasThrowable()) {
                                return;
                            }
                            try {
                                Object device = safeCall(param.thisObject, "getA2dpActiveDevice");
                                Object store = safeGetField(
                                        param.thisObject, "mBluetoothA2dpConfigStore");
                                Object config = safeCall(store, "createCodecConfig");
                                Context context = currentApplicationContext();
                                if (device == null || config == null || context == null) {
                                    logAlways("LHDC preference was not persisted: device, ConfigStore, or context unavailable");
                                    return;
                                }

                                Object codecType = safeCall(config, "getCodecType");
                                if (!(codecType instanceof Number)
                                        || ((Number) codecType).intValue() != LHDC_V5_CODEC_TYPE) {
                                    return;
                                }

                                Object specific1 = safeCall(config, "getCodecSpecific1");
                                if (!(specific1 instanceof Number)) {
                                    logAlways("LHDC preference was not persisted: codecSpecific1 unavailable");
                                    return;
                                }

                                long target = ((Number) specific1).longValue();
                                boolean saved = LhdcPreferenceStore.saveConfig(
                                        context, device, config);
                                if (saved && target == 0x8009L) {
                                    logAlways("Auto selected; cleared the saved LHDC V5 override");
                                } else if (saved) {
                                    logAlways("Saved LHDC V5 preference: codecSpecific1=0x"
                                            + Long.toHexString(target));
                                } else {
                                    logAlways("LHDC preference persistence rejected the ConfigStore value");
                                }
                            } catch (Throwable t) {
                                logAlways("LHDC preference persistence failed closed: "
                                        + t.getClass().getSimpleName());
                            }
                        }
                    });
                    logAlways("Settings LHDC preference persistence hook installed");
                } catch (Throwable t) {
                    unmarkHooked(method);
                    logAlways("Settings preference persistence hook failed: "
                            + t.getClass().getSimpleName());
                }
            }
        }

        if (!found) {
            logAlways("Settings writeConfigurationValues(int) not found; persistent selection hook unavailable");
        }
    }

    /**
     * The dialog's callback asks getCurrentConfigIndex() when it opens. Return
     * the persisted menu row for this paired device, rather than the OEM
     * controller's transient/default row.
     */
    private static void installDialogPreferenceReadbackHook(Class<?> targetClass) {
        boolean found = false;
        for (Class<?> current = targetClass; current != null; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (!"getCurrentConfigIndex".equals(method.getName())
                        || method.getParameterTypes().length != 0
                        || method.getReturnType() != int.class) {
                    continue;
                }
                found = true;
                if (!markHooked(method)) {
                    continue;
                }
                try {
                    XposedBridge.hookMethod(method, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.hasThrowable()) {
                                return;
                            }
                            try {
                                Context context = currentApplicationContext();
                                Object device = safeCall(param.thisObject, "getA2dpActiveDevice");
                                Bundle saved = LhdcPreferenceStore.loadConfig(context, device);
                                if (saved == null) {
                                    return;
                                }
                                long specific1 = saved.getLong("codecSpecific1", 0L);
                                int menuPosition = QualityMapping.toMenuPosition(specific1);
                                if (menuPosition != QualityMapping.NO_MAPPING) {
                                    param.setResult(menuPosition);
                                }
                            } catch (Throwable t) {
                                log("LHDC preference readback failed: " + t);
                            }
                        }
                    });
                    logAlways("Settings LHDC dialog readback hook installed");
                } catch (Throwable t) {
                    unmarkHooked(method);
                    logAlways("Settings preference readback hook failed: "
                            + t.getClass().getSimpleName());
                }
            }
        }
        if (!found) {
            logAlways("Abstract dialog getCurrentConfigIndex() not found; OEM readback remains unchanged");
        }
    }

    private static Object safeGetField(Object receiver, String fieldName) {
        if (receiver == null) {
            return null;
        }
        for (Class<?> current = receiver.getClass(); current != null;
             current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(fieldName);
                field.setAccessible(true);
                return field.get(receiver);
            } catch (NoSuchFieldException ignored) {
                // Continue through the superclass chain.
            } catch (Throwable t) {
                log("read field " + fieldName + " failed: " + t);
                return null;
            }
        }
        return null;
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


    /**
     * Observes the actual framework API that submits a codec preference.
     * Creating a BluetoothCodecConfig in Settings is not proof that this API
     * was called, so this is the decisive Settings-side boundary.
     */
    private static void installSettingsA2dpRequestHook(ClassLoader loader) {
        try {
            Class<?> a2dpClass = loader.loadClass("android.bluetooth.BluetoothA2dp");
            Class<?> deviceClass = loader.loadClass("android.bluetooth.BluetoothDevice");
            Class<?> configClass = loader.loadClass(CODEC_CONFIG_CLASS);
            boolean found = false;

            for (Method method : a2dpClass.getDeclaredMethods()) {
                if (!"setCodecConfigPreference".equals(method.getName())) {
                    continue;
                }
                Class<?>[] params = method.getParameterTypes();
                if (params.length != 2 || !deviceClass.equals(params[0])
                        || !configClass.equals(params[1])) {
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
                            log("Settings BluetoothA2dp.setCodecConfigPreference BEFORE: config="
                                    + describeCodecConfig(param.args[1]));
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (param.hasThrowable()) {
                                logAlways("Settings A2DP codec preference request failed; not persisted");
                                return;
                            }

                            try {
                                Object device = param.args[0];
                                Object requested = param.args[1];
                                Object codecType = safeCall(requested, "getCodecType");
                                if (!(codecType instanceof Number)
                                        || ((Number) codecType).intValue() != LHDC_V5_CODEC_TYPE) {
                                    return;
                                }

                                Object specific1 = safeCall(requested, "getCodecSpecific1");
                                if (!(specific1 instanceof Number)) {
                                    logAlways("LHDC V5 API request has no codecSpecific1; not persisted");
                                    return;
                                }

                                long target = ((Number) specific1).longValue();
                                Context context = currentApplicationContext();
                                boolean saved = LhdcPreferenceStore.saveConfig(
                                        context, device, requested);
                                if (saved && target == 0x8009L) {
                                    logAlways("Saved explicit LHDC V5 Auto selection; cleared manual override");
                                } else if (saved) {
                                    logAlways("Saved explicit LHDC V5 preference from BluetoothA2dp API: codecSpecific1=0x"
                                            + Long.toHexString(target));
                                } else {
                                    logAlways("BluetoothA2dp API request observed, but persistence failed");
                                }
                            } catch (Throwable t) {
                                logAlways("BluetoothA2dp preference persistence failed closed: "
                                        + t.getClass().getSimpleName());
                            }
                        }
                    });
                    logAlways("Settings BluetoothA2dp.setCodecConfigPreference persistence hook installed");
                } catch (Throwable t) {
                    unmarkHooked(method);
                    logAlways("Settings BluetoothA2dp preference hook failed: "
                            + t.getClass().getSimpleName());
                }
            }

            if (!found) {
                logAlways("Settings BluetoothA2dp.setCodecConfigPreference(BluetoothDevice, BluetoothCodecConfig) not found");
            }
        } catch (Throwable t) {
            logAlways("Settings A2DP API persistence setup failed: "
                    + t.getClass().getSimpleName());
        }
    }

    private static String shortStackTrace() {
        StackTraceElement[] stack = Thread.currentThread().getStackTrace();
        StringBuilder out = new StringBuilder();
        int appended = 0;
        for (StackTraceElement element : stack) {
            String name = element.getClassName();
            if (name.startsWith("org.eneizem.lhdcbitratefix.")
                    || name.startsWith("java.lang.Thread")) {
                continue;
            }
            if (appended++ >= 8) {
                break;
            }
            if (out.length() > 0) {
                out.append(" <- ");
            }
            out.append(name).append("#").append(element.getMethodName());
        }
        return out.toString();
    }


    /**
     * Reapplies the last explicitly selected LHDC V5 configuration after the
     * peer's codec capabilities have been negotiated. A2dpService emits this
     * callback for the newly negotiated status, so the retry is deferred
     * slightly and then re-reads the live status before sending the request.
     */
    private static void installBluetoothPreferenceReapply(ClassLoader loader) {
        if (loader == null) {
            logAlways("Bluetooth preference restoration skipped: null ClassLoader");
            return;
        }
        try {
            Class<?> serviceClass = loader.loadClass(A2DP_SERVICE_CLASS);
            Class<?> deviceClass = loader.loadClass("android.bluetooth.BluetoothDevice");
            Class<?> statusClass = loader.loadClass(CODEC_STATUS_CLASS);
            boolean found = false;

            for (Method method : serviceClass.getDeclaredMethods()) {
                if (!"codecConfigUpdated".equals(method.getName())) {
                    continue;
                }
                Class<?>[] params = method.getParameterTypes();
                if (params.length != 3 || !deviceClass.equals(params[0])
                        || !statusClass.equals(params[1]) || params[2] != boolean.class) {
                    continue;
                }
                found = true;
                if (!markHooked(method)) {
                    continue;
                }
                try {
                    XposedBridge.hookMethod(method, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            if (!param.hasThrowable()) {
                                scheduleSavedPreferenceReapply(
                                        param.thisObject, param.args[0], param.args[1]);
                            }
                        }
                    });
                    logAlways("Bluetooth saved-preference restoration hook installed");
                } catch (Throwable t) {
                    unmarkHooked(method);
                    logAlways("Bluetooth restoration hook failed: "
                            + t.getClass().getSimpleName());
                }
            }

            if (!found) {
                logAlways("A2dpService.codecConfigUpdated callback not found; automatic restoration unavailable");
            }
        } catch (Throwable t) {
            logAlways("Bluetooth preference restoration setup failed closed: "
                    + t.getClass().getSimpleName());
        }
    }

    private static void scheduleSavedPreferenceReapply(
            Object service, Object device, Object callbackStatus) {
        try {
            Context context = currentApplicationContext();
            String address = getBluetoothAddress(device);
            if (context == null || address == null) {
                return;
            }
            Bundle saved = LhdcPreferenceStore.loadConfig(context, device);
            if (saved == null) {
                return;
            }

            Object config = safeCall(callbackStatus, "getCodecConfig");
            Object codecType = safeCall(config, "getCodecType");
            if (!(codecType instanceof Number)
                    || ((Number) codecType).intValue() != LHDC_V5_CODEC_TYPE) {
                return;
            }
            long target = saved.getLong("codecSpecific1", 0L);
            Object activeValue = safeCall(config, "getCodecSpecific1");
            if (!(activeValue instanceof Number)) {
                return;
            }
            long active = ((Number) activeValue).longValue();
            String deviceKey = LhdcPreferenceStore.deviceKey(address);
            if (deviceKey == null) {
                return;
            }
            String token = deviceKey + ":" + Long.toHexString(target);
            if (active == target) {
                LAST_REAPPLY.remove(token);
                return;
            }

            long now = SystemClock.elapsedRealtime();
            Long last = LAST_REAPPLY.get(token);
            if (last != null && now - last < REAPPLY_COOLDOWN_MS) {
                return;
            }
            if (!PENDING_REAPPLY.add(token)) {
                return;
            }
            LAST_REAPPLY.put(token, now);

            Handler handler = new Handler(Looper.getMainLooper());
            handler.postDelayed(() -> {
                try {
                    applySavedPreference(service, device, token);
                } finally {
                    PENDING_REAPPLY.remove(token);
                }
            }, REAPPLY_DELAY_MS);
        } catch (Throwable t) {
            log("schedule saved LHDC preference failed: " + t);
        }
    }

    private static void applySavedPreference(Object service, Object device, String token) {
        try {
            Context context = currentApplicationContext();
            Bundle saved = LhdcPreferenceStore.loadConfig(context, device);
            if (saved == null) {
                return;
            }

            Object status = safeCallWithArg(service, "getCodecStatus", device);
            if (status == null) {
                return;
            }
            Object current = safeCall(status, "getCodecConfig");
            Object codecType = safeCall(current, "getCodecType");
            if (!(codecType instanceof Number)
                    || ((Number) codecType).intValue() != LHDC_V5_CODEC_TYPE) {
                return;
            }
            Object activeValue = safeCall(current, "getCodecSpecific1");
            if (!(activeValue instanceof Number)) {
                return;
            }
            long target = saved.getLong("codecSpecific1", 0L);
            if (((Number) activeValue).longValue() == target) {
                LAST_REAPPLY.remove(token);
                return;
            }

            Class<?> configClass = current.getClass();
            Constructor<?> constructor = configClass.getDeclaredConstructor(
                    int.class, int.class, int.class, int.class, int.class,
                    long.class, long.class, long.class, long.class);
            constructor.setAccessible(true);
            Object requested = constructor.newInstance(
                    saved.getInt("codecType"),
                    saved.getInt("codecPriority"),
                    saved.getInt("sampleRate"),
                    saved.getInt("bitsPerSample"),
                    saved.getInt("channelMode"),
                    saved.getLong("codecSpecific1"),
                    saved.getLong("codecSpecific2"),
                    saved.getLong("codecSpecific3"),
                    saved.getLong("codecSpecific4"));

            Object selectable = safeCallWithArg(status, "isCodecConfigSelectable", requested);
            if (!(selectable instanceof Boolean) || !((Boolean) selectable)) {
                logAlways("Saved LHDC V5 configuration is not selectable for the connected peer; not applying it");
                return;
            }

            XposedHelpers.callMethod(service, "setCodecConfigPreference", device, requested);
            logAlways("Reapply request submitted for saved LHDC V5 preference: codecSpecific1=0x"
                    + Long.toHexString(target));
        } catch (Throwable t) {
            logAlways("Saved LHDC V5 reapply failed closed: "
                    + t.getClass().getSimpleName());
        }
    }

    private static String getBluetoothAddress(Object device) {
        Object value = safeCall(device, "getAddress");
        return value instanceof String ? (String) value : null;
    }

    private static void installBluetoothDiagnostics(ClassLoader loader) {
        if (loader == null) {
            log("Bluetooth diagnostics skipped: null ClassLoader");
            return;
        }

        try {
            Class<?> stateMachine = loader.loadClass(A2DP_STATE_MACHINE_CLASS);
            Class<?> codecStatus = loader.loadClass(CODEC_STATUS_CLASS);
            Class<?> codecConfig = loader.loadClass(CODEC_CONFIG_CLASS);
            Class<?> bluetoothDevice = loader.loadClass("android.bluetooth.BluetoothDevice");
            log("Bluetooth classes loaded: stateMachine=" + stateMachine.getName()
                    + ", status=" + codecStatus.getName()
                    + ", config=" + codecConfig.getName()
                    + ", device=" + bluetoothDevice.getName()
                    + "; stateMachineLoader=" + describeLoader(stateMachine.getClassLoader()));

            installA2dpStateMachineHook(stateMachine, codecStatus);
            installA2dpServiceHook(stateMachine, codecStatus, codecConfig, bluetoothDevice);
            installA2dpCodecConfigHook(loader, codecStatus, codecConfig, bluetoothDevice);
            installA2dpNativeInterfaceHook(loader, codecConfig, bluetoothDevice);
        } catch (Throwable t) {
            log("Bluetooth diagnostic class setup failed: " + t);
        }
    }

    private static void installA2dpStateMachineHook(
            Class<?> stateMachine, Class<?> codecStatus) {
        boolean found = false;
        for (Method method : stateMachine.getDeclaredMethods()) {
            if (!"processCodecConfigEvent".equals(method.getName())) {
                continue;
            }

            Class<?>[] params = method.getParameterTypes();
            if (params.length != 1 || !codecStatus.equals(params[0])) {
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
                        Object incomingStatus = param.args[0];
                        Object incomingConfig = safeCall(incomingStatus, "getCodecConfig");
                        Object currentStatus = safeCall(param.thisObject, "getCodecStatus");
                        Object currentConfig = safeCall(currentStatus, "getCodecConfig");
                        log("A2dpStateMachine.processCodecConfigEvent BEFORE: incoming="
                                + describeCodecConfig(incomingConfig)
                                + "; currentBefore=" + describeCodecConfig(currentConfig));
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        Object currentStatus = safeCall(param.thisObject, "getCodecStatus");
                        Object currentConfig = safeCall(currentStatus, "getCodecConfig");
                        log("A2dpStateMachine.processCodecConfigEvent AFTER: current="
                                + describeCodecConfig(currentConfig)
                                + "; throwable=" + param.getThrowable());
                    }
                });
                log("HOOK INSTALLED: " + method.toGenericString());
            } catch (Throwable t) {
                unmarkHooked(method);
                log("failed to hook A2dpStateMachine.processCodecConfigEvent: " + t);
            }
        }

        if (!found) {
            log("A2dpStateMachine.processCodecConfigEvent(BluetoothCodecStatus) not found");
        }
    }

    private static void installA2dpServiceHook(Class<?> stateMachine, Class<?> codecStatus,
            Class<?> codecConfig, Class<?> bluetoothDevice) {
        Class<?> serviceClass = null;
        for (Class<?> current = stateMachine; current != null && serviceClass == null;
             current = current.getSuperclass()) {
            for (Field field : current.getDeclaredFields()) {
                if ("mA2dpService".equals(field.getName())) {
                    serviceClass = field.getType();
                    log("A2DP service field found: " + current.getName()
                            + ".mA2dpService -> " + serviceClass.getName());
                    break;
                }
            }
        }

        if (serviceClass == null) {
            log("A2DP service field mA2dpService not found; state-machine hook remains active");
            return;
        }

        boolean found = false;
        for (Method method : serviceClass.getDeclaredMethods()) {
            if (!"codecConfigUpdated".equals(method.getName())) {
                continue;
            }

            Class<?>[] params = method.getParameterTypes();
            if (params.length != 3 || !codecStatus.equals(params[1])) {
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
                        Object config = safeCall(param.args[1], "getCodecConfig");
                        log("A2dpService.codecConfigUpdated BEFORE: config="
                                + describeCodecConfig(config)
                                + ", broadcast=" + param.args[2]);
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        log("A2dpService.codecConfigUpdated AFTER: throwable="
                                + param.getThrowable());
                    }
                });
                log("HOOK INSTALLED: " + method.toGenericString());
            } catch (Throwable t) {
                unmarkHooked(method);
                log("failed to hook A2dpService.codecConfigUpdated: " + t);
            }
        }

        if (!found) {
            log("A2dpService.codecConfigUpdated(BluetoothDevice, BluetoothCodecStatus, boolean) not found");
        }


        boolean foundRequest = false;
        for (Method method : serviceClass.getDeclaredMethods()) {
            if (!"setCodecConfigPreference".equals(method.getName())) {
                continue;
            }

            Class<?>[] params = method.getParameterTypes();
            if (params.length != 2 || !bluetoothDevice.equals(params[0])
                    || !codecConfig.equals(params[1])) {
                continue;
            }

            foundRequest = true;
            if (!markHooked(method)) {
                continue;
            }

            try {
                XposedBridge.hookMethod(method, new XC_MethodHook() {
                    @Override
                    protected void beforeHookedMethod(MethodHookParam param) {
                        log("A2dpService.setCodecConfigPreference BEFORE: config="
                                + describeCodecConfig(param.args[1]));
                    }

                    @Override
                    protected void afterHookedMethod(MethodHookParam param) {
                        log("A2dpService.setCodecConfigPreference AFTER: throwable="
                                + param.getThrowable());
                    }
                });
                log("HOOK INSTALLED: " + method.toGenericString());
            } catch (Throwable t) {
                unmarkHooked(method);
                log("failed to hook A2dpService.setCodecConfigPreference: " + t);
            }
        }

        if (!foundRequest) {
            log("A2dpService.setCodecConfigPreference(BluetoothDevice, BluetoothCodecConfig) not found");
        }

    }


    private static void installA2dpCodecConfigHook(
            ClassLoader loader, Class<?> codecStatus, Class<?> codecConfig,
            Class<?> bluetoothDevice) {
        try {
            Class<?> targetClass = loader.loadClass("com.android.bluetooth.a2dp.A2dpCodecConfig");
            boolean found = false;

            for (Method method : targetClass.getDeclaredMethods()) {
                if (!"setCodecConfigPreference".equals(method.getName())) {
                    continue;
                }

                Class<?>[] params = method.getParameterTypes();
                if (params.length != 3 || !bluetoothDevice.equals(params[0])
                        || !codecStatus.equals(params[1]) || !codecConfig.equals(params[2])) {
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
                            Object status = param.args[1];
                            Object requested = param.args[2];
                            Object current = safeCall(status, "getCodecConfig");
                            Object selectable = safeCall(status, "getCodecsSelectableCapabilities");
                            Object selectableResult = safeCallWithArg(
                                    status, "isCodecConfigSelectable", requested);

                            log("A2dpCodecConfig.setCodecConfigPreference BEFORE: requested="
                                    + describeCodecConfig(requested)
                                    + "; current=" + describeCodecConfig(current)
                                    + "; isSelectable=" + selectableResult
                                    + "; selectableCapabilities=" + selectable);
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            log("A2dpCodecConfig.setCodecConfigPreference AFTER: throwable="
                                    + param.getThrowable());
                        }
                    });
                    log("HOOK INSTALLED: " + method.toGenericString());
                } catch (Throwable t) {
                    unmarkHooked(method);
                    log("failed to hook A2dpCodecConfig.setCodecConfigPreference: " + t);
                }
            }

            if (!found) {
                log("A2dpCodecConfig.setCodecConfigPreference(BluetoothDevice, BluetoothCodecStatus, BluetoothCodecConfig) not found");
            }
        } catch (Throwable t) {
            log("A2dpCodecConfig diagnostic setup failed: " + t);
        }
    }

    private static void installA2dpNativeInterfaceHook(
            ClassLoader loader, Class<?> codecConfig, Class<?> bluetoothDevice) {
        try {
            Class<?> targetClass = loader.loadClass(
                    "com.android.bluetooth.a2dp.A2dpNativeInterface");
            boolean found = false;

            for (Method method : targetClass.getDeclaredMethods()) {
                if (!"setCodecConfigPreference".equals(method.getName())) {
                    continue;
                }

                Class<?>[] params = method.getParameterTypes();
                if (params.length != 2 || !bluetoothDevice.equals(params[0])
                        || !params[1].isArray()
                        || !codecConfig.equals(params[1].getComponentType())) {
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
                            log("A2dpNativeInterface.setCodecConfigPreference BEFORE: configs="
                                    + Arrays.toString((Object[]) param.args[1]));
                        }

                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            log("A2dpNativeInterface.setCodecConfigPreference AFTER: result="
                                    + param.getResult() + "; throwable=" + param.getThrowable());
                        }
                    });
                    log("HOOK INSTALLED: " + method.toGenericString());
                } catch (Throwable t) {
                    unmarkHooked(method);
                    log("failed to hook A2dpNativeInterface.setCodecConfigPreference: " + t);
                }
            }

            if (!found) {
                log("A2dpNativeInterface.setCodecConfigPreference(BluetoothDevice, BluetoothCodecConfig[]) not found");
            }
        } catch (Throwable t) {
            log("A2dpNativeInterface diagnostic setup failed: " + t);
        }
    }

    private static Context currentApplicationContext() {
        try {
            Class<?> activityThread = Class.forName("android.app.ActivityThread");
            Object application = XposedHelpers.callStaticMethod(
                    activityThread, "currentApplication");
            return application instanceof Context ? (Context) application : null;
        } catch (Throwable t) {
            log("current Application lookup failed: " + t);
            return null;
        }
    }

    private static Object safeCallWithArg(Object receiver, String methodName, Object arg) {
        if (receiver == null) {
            return null;
        }
        try {
            return XposedHelpers.callMethod(receiver, methodName, arg);
        } catch (Throwable t) {
            log("call " + methodName + "(arg) failed on "
                    + receiver.getClass().getName() + ": " + t);
            return null;
        }
    }

    private static Object safeCall(Object receiver, String methodName) {
        if (receiver == null) {
            return null;
        }
        try {
            return XposedHelpers.callMethod(receiver, methodName);
        } catch (Throwable t) {
            log("call " + methodName + " failed on "
                    + receiver.getClass().getName() + ": " + t);
            return null;
        }
    }

    private static String describeCodecConfig(Object config) {
        if (config == null) {
            return "null";
        }
        Object codecType = safeCall(config, "getCodecType");
        Object specific1 = safeCall(config, "getCodecSpecific1");
        Object sampleRate = safeCall(config, "getSampleRate");
        Object bitsPerSample = safeCall(config, "getBitsPerSample");
        Object channelMode = safeCall(config, "getChannelMode");
        String specific1Text = String.valueOf(specific1);
        if (specific1 instanceof Number) {
            specific1Text += "/0x" + Long.toHexString(((Number) specific1).longValue());
        }
        return "{codecType=" + codecType
                + ", codecSpecific1=" + specific1Text
                + ", sampleRate=" + sampleRate
                + ", bitsPerSample=" + bitsPerSample
                + ", channelMode=" + channelMode + "}";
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
        if (!VERBOSE_LOGGING) {
            return;
        }
        logAlways(message);
    }

    private static void logAlways(String message) {
        XposedBridge.log(TAG + " " + message);
        Log.i(LOG_TAG, message);
    }
}
