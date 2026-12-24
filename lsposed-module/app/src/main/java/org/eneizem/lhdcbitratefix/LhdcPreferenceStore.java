package org.eneizem.lhdcbitratefix;

import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;

import de.robv.android.xposed.XposedHelpers;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/** Shared access to the device-protected LHDC preference provider. */
public final class LhdcPreferenceStore {
    private static final String TAG = "LHDC-V5-Bitrate-Fix";
    private static final Uri URI = LhdcPreferenceProvider.CONTENT_URI;
    private static final String HEX = "0123456789abcdef";

    private LhdcPreferenceStore() {
    }

    public static boolean saveConfig(Context context, Object device, Object codecConfig) {
        if (context == null || device == null || codecConfig == null) {
            return false;
        }
        String address = readAddress(device);
        String key = deviceKey(address);
        if (key == null) {
            return false;
        }
        try {
            Bundle data = new Bundle();
            data.putInt("codecType", number(codecConfig, "getCodecType").intValue());
            data.putInt("codecPriority", number(codecConfig, "getCodecPriority").intValue());
            data.putInt("sampleRate", number(codecConfig, "getSampleRate").intValue());
            data.putInt("bitsPerSample", number(codecConfig, "getBitsPerSample").intValue());
            data.putInt("channelMode", number(codecConfig, "getChannelMode").intValue());
            data.putLong("codecSpecific1", number(codecConfig, "getCodecSpecific1").longValue());
            data.putLong("codecSpecific2", number(codecConfig, "getCodecSpecific2").longValue());
            data.putLong("codecSpecific3", number(codecConfig, "getCodecSpecific3").longValue());
            data.putLong("codecSpecific4", number(codecConfig, "getCodecSpecific4").longValue());

            Bundle result = context.getContentResolver().call(
                    URI, "save", key, data);
            return result != null && result.getBoolean("ok", false);
        } catch (Throwable t) {
            Log.w(TAG, "Could not persist LHDC configuration: "
                    + t.getClass().getSimpleName());
            return false;
        }
    }

    public static Bundle loadConfig(Context context, Object device) {
        if (context == null || device == null) {
            return null;
        }
        String key = deviceKey(readAddress(device));
        if (key == null) {
            return null;
        }
        try {
            Bundle result = context.getContentResolver().call(
                    URI, "load", key, null);
            if (result == null || !result.getBoolean("ok", true)
                    || !result.getBoolean("found", false)) {
                return null;
            }
            if (result.getInt("codecType", -1) != 19) {
                return null;
            }
            return result;
        } catch (Throwable t) {
            Log.w(TAG, "Could not read saved LHDC configuration: "
                    + t.getClass().getSimpleName());
            return null;
        }
    }

    public static String deviceKey(String address) {
        if (address == null || address.trim().isEmpty()) {
            return null;
        }
        try {
            String normalized = address.trim().toLowerCase(Locale.ROOT);
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(normalized.getBytes(StandardCharsets.UTF_8));
            StringBuilder output = new StringBuilder(64);
            for (byte value : digest) {
                output.append(HEX.charAt((value >>> 4) & 0x0f));
                output.append(HEX.charAt(value & 0x0f));
            }
            return output.toString();
        } catch (Throwable t) {
            Log.w(TAG, "Could not hash Bluetooth address: "
                    + t.getClass().getSimpleName());
            return null;
        }
    }

    private static String readAddress(Object device) {
        try {
            Object value = XposedHelpers.callMethod(device, "getAddress");
            return value instanceof String ? (String) value : null;
        } catch (Throwable t) {
            Log.w(TAG, "Could not read Bluetooth peer address: "
                    + t.getClass().getSimpleName());
            return null;
        }
    }

    private static Number number(Object receiver, String method) {
        Object value = XposedHelpers.callMethod(receiver, method);
        if (!(value instanceof Number)) {
            throw new IllegalStateException(method + " did not return a number");
        }
        return (Number) value;
    }
}
