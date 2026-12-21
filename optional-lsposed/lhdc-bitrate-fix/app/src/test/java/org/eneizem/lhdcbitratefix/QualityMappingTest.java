package org.eneizem.lhdcbitratefix;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class QualityMappingTest {
    @Test
    public void mapsAllFivePreferenceRowsToLhdcQualityIndices() {
        assertEquals(0x8003, QualityMapping.toCodecSpecificValue(0x8000));
        assertEquals(0x8005, QualityMapping.toCodecSpecificValue(0x8001));
        assertEquals(0x8006, QualityMapping.toCodecSpecificValue(0x8002));
        assertEquals(0x8007, QualityMapping.toCodecSpecificValue(0x8003));
        assertEquals(0x8009, QualityMapping.toCodecSpecificValue(0x8004));
    }

    @Test
    public void leavesUnknownOrNonLhdcPreferenceValuesUntouched() {
        assertEquals(0x4003, QualityMapping.toCodecSpecificValue(0x4003));
        assertEquals(0x800A, QualityMapping.toCodecSpecificValue(0x800A));
        assertEquals(0x0003, QualityMapping.toCodecSpecificValue(0x0003));
    }

    @Test
    public void mapsCodecQualityIndicesBackToPreferenceRows() {
        assertEquals(0, QualityMapping.toMenuPosition(0x8000));
        assertEquals(1, QualityMapping.toMenuPosition(0x8001));
        assertEquals(2, QualityMapping.toMenuPosition(0x8002));
        assertEquals(0, QualityMapping.toMenuPosition(0x8003));
        assertEquals(1, QualityMapping.toMenuPosition(0x8004));
        assertEquals(1, QualityMapping.toMenuPosition(0x8005));
        assertEquals(2, QualityMapping.toMenuPosition(0x8006));
        assertEquals(3, QualityMapping.toMenuPosition(0x8007));
        assertEquals(4, QualityMapping.toMenuPosition(0x8009));
    }

    @Test
    public void unknownTaggedIndexFallsBackToDefaultRow() {
        assertEquals(4, QualityMapping.toMenuPosition(0x800A));
        assertEquals(QualityMapping.NO_MAPPING,
                QualityMapping.toMenuPosition(0x4007));
    }
}
