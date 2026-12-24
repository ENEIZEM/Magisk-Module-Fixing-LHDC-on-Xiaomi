package org.eneizem.lhdcbitratefix;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Binder;
import android.os.Bundle;
import android.os.Process;

/**
 * Small, device-protected store shared by the Settings and Bluetooth processes.
 * It persists only codec configuration numbers and a one-way hash of the
 * Bluetooth address. The provider accepts calls only from system, Bluetooth,
 * or this module's own application UID.
 */
public final class LhdcPreferenceProvider extends ContentProvider {
    public static final String AUTHORITY =
            "org.eneizem.lhdcbitratefix.preferences";
    public static final Uri CONTENT_URI =
            Uri.parse("content://" + AUTHORITY);
    private static final String PREFS_NAME = "lhdc_v5_device_preferences";
    private static final String PREFIX = "peer.";
    private static final int LHDC_V5_CODEC_TYPE = 19;
    private static final long AUTO_VALUE = 0x8009L;

    private SharedPreferences preferences;

    @Override
    public boolean onCreate() {
        Context context = getContext();
        if (context == null) {
            return false;
        }
        Context deviceProtected = context.createDeviceProtectedStorageContext();
        preferences = deviceProtected.getSharedPreferences(
                PREFS_NAME, Context.MODE_PRIVATE);
        return preferences != null;
    }

    @Override
    public Bundle call(String method, String arg, Bundle extras) {
        enforceCaller();
        if (preferences == null || !isValidDeviceKey(arg)) {
            return result(false, false);
        }

        String prefix = PREFIX + arg + ".";
        if ("load".equals(method)) {
            if (!preferences.contains(prefix + "codecSpecific1")) {
                return result(true, false);
            }
            Bundle data = new Bundle();
            data.putBoolean("found", true);
            data.putInt("codecType", preferences.getInt(prefix + "codecType", -1));
            data.putInt("codecPriority", preferences.getInt(prefix + "codecPriority", 0));
            data.putInt("sampleRate", preferences.getInt(prefix + "sampleRate", 0));
            data.putInt("bitsPerSample", preferences.getInt(prefix + "bitsPerSample", 0));
            data.putInt("channelMode", preferences.getInt(prefix + "channelMode", 0));
            data.putLong("codecSpecific1", preferences.getLong(prefix + "codecSpecific1", 0L));
            data.putLong("codecSpecific2", preferences.getLong(prefix + "codecSpecific2", 0L));
            data.putLong("codecSpecific3", preferences.getLong(prefix + "codecSpecific3", 0L));
            data.putLong("codecSpecific4", preferences.getLong(prefix + "codecSpecific4", 0L));
            return data;
        }

        if ("save".equals(method)) {
            if (extras == null) {
                return result(false, false);
            }
            int codecType = extras.getInt("codecType", -1);
            long specific1 = extras.getLong("codecSpecific1", 0L);
            if (codecType != LHDC_V5_CODEC_TYPE) {
                return result(false, false);
            }

            SharedPreferences.Editor editor = preferences.edit();
            if (specific1 == AUTO_VALUE) {
                removeConfig(editor, prefix);
                return result(editor.commit(), true);
            }
            if (!isSupportedManualValue(specific1)) {
                return result(false, false);
            }

            editor.putInt(prefix + "codecType", codecType);
            editor.putInt(prefix + "codecPriority", extras.getInt("codecPriority", 1000000));
            editor.putInt(prefix + "sampleRate", extras.getInt("sampleRate", 0));
            editor.putInt(prefix + "bitsPerSample", extras.getInt("bitsPerSample", 0));
            editor.putInt(prefix + "channelMode", extras.getInt("channelMode", 0));
            editor.putLong(prefix + "codecSpecific1", specific1);
            editor.putLong(prefix + "codecSpecific2", extras.getLong("codecSpecific2", 0L));
            editor.putLong(prefix + "codecSpecific3", extras.getLong("codecSpecific3", 0L));
            editor.putLong(prefix + "codecSpecific4", extras.getLong("codecSpecific4", 0L));
            return result(editor.commit(), true);
        }

        return result(false, false);
    }

    private static void removeConfig(SharedPreferences.Editor editor, String prefix) {
        editor.remove(prefix + "codecType");
        editor.remove(prefix + "codecPriority");
        editor.remove(prefix + "sampleRate");
        editor.remove(prefix + "bitsPerSample");
        editor.remove(prefix + "channelMode");
        editor.remove(prefix + "codecSpecific1");
        editor.remove(prefix + "codecSpecific2");
        editor.remove(prefix + "codecSpecific3");
        editor.remove(prefix + "codecSpecific4");
    }

    private static boolean isSupportedManualValue(long value) {
        return value == 0x8003L || value == 0x8005L
                || value == 0x8006L || value == 0x8007L;
    }

    private static boolean isValidDeviceKey(String key) {
        if (key == null || key.length() != 64) {
            return false;
        }
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) {
                return false;
            }
        }
        return true;
    }

    private static Bundle result(boolean ok, boolean found) {
        Bundle bundle = new Bundle();
        bundle.putBoolean("ok", ok);
        bundle.putBoolean("found", found);
        return bundle;
    }

    private static void enforceCaller() {
        int uid = Binder.getCallingUid();
        int appId = uid % 100000;
        int ownAppId = Process.myUid() % 100000;
        if (appId != 1000 && appId != 1002 && appId != ownAppId) {
            throw new SecurityException("Caller is not allowed to access LHDC preferences");
        }
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection,
            String[] selectionArgs, String sortOrder) {
        return null;
    }

    @Override
    public String getType(Uri uri) {
        return null;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("Use ContentResolver.call()");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("Use ContentResolver.call()");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection,
            String[] selectionArgs) {
        throw new UnsupportedOperationException("Use ContentResolver.call()");
    }
}
