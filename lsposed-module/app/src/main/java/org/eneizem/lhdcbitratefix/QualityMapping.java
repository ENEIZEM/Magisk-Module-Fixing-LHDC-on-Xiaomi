package org.eneizem.lhdcbitratefix;

/**
 * Pure mapping for the five Xiaomi Developer-options LHDC V5 menu rows.
 *
 * The stock Settings controller incorrectly treats the Preference row position
 * as the raw LHDC quality index. The setter therefore receives 0x8000..0x8004.
 */
public final class QualityMapping {
    public static final int NO_MAPPING = Integer.MIN_VALUE;
    private static final int LHDC_TAG_MASK = 0xC000;
    private static final int LHDC_TAG = 0x8000;
    private static final int INDEX_MASK = 0xFF;
    private static final int[] MENU_TO_LHDC = {3, 5, 6, 7, 9};

    private QualityMapping() {
    }

    /**
     * Converts the stock Preference value (0x8000 | menuPosition) to
     * the codec's expected tagged quality index. Unknown/non-LHDC values
     * are returned unchanged.
     */
    public static int toCodecSpecificValue(int preferenceValue) {
        if ((preferenceValue & LHDC_TAG_MASK) != LHDC_TAG) {
            return preferenceValue;
        }

        int menuPosition = preferenceValue & INDEX_MASK;
        if (menuPosition >= MENU_TO_LHDC.length) {
            return preferenceValue;
        }

        return (preferenceValue & ~INDEX_MASK) | MENU_TO_LHDC[menuPosition];
    }

    /**
     * Converts the tagged LHDC codec quality index back to the row position
     * expected by the Settings Preference. Returns NO_MAPPING for non-LHDC
     * values so the original controller result remains untouched.
     *
     * Indices 0-2 preserve row display for values saved by the buggy OEM
     * position-based mapper. Index 4 is accepted as a compatibility alias
     * for the second row in case an older 320-kbit/s preference was saved.
     */
    public static int toMenuPosition(long codecSpecific1) {
        if ((codecSpecific1 & LHDC_TAG_MASK) != LHDC_TAG) {
            return NO_MAPPING;
        }

        int qualityIndex = (int) (codecSpecific1 & INDEX_MASK);
        switch (qualityIndex) {
            // Preserve row display for values saved by the unpatched OEM mapper.
            case 0:
                return 0;
            case 1:
                return 1;
            case 2:
                return 2;
            case 3:
                return 0;
            case 4:
            case 5:
                return 1;
            case 6:
                return 2;
            case 7:
                return 3;
            case 9:
                return 4;
            default:
                // The controller's default index is the fifth (Auto) row.
                return 4;
        }
    }
}
