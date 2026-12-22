package com.newtube.mobile.ui.playback;

import androidx.annotation.Nullable;

/**
 * NEWTUBE(ear detection): reads the Bluetooth LE advertisement that AirPods and Beats send all the
 * time they are out of the case ("proximity pairing", Apple's manufacturer id {@link #APPLE_ID},
 * message type {@link #TYPE_PROXIMITY_PAIRING}). An iPhone uses it to pause when a bud leaves the
 * ear; on Android AirPods never send a pause of their own, so this is the only way to know.
 *
 * <p>The format is not published by Apple. What is relied on here is what OpenPods, CAPod and
 * LibrePods have all read the same way for years: byte 5 (counting the type byte as 0) is a status
 * byte whose bits 1 and 3 say that a bud is in an ear. Which bit is the left bud depends on which
 * bud sent the message, so only the number of buds in ears is used, never which one.</p>
 *
 * <p>Pure parsing, no Android types: unit-tested in {@code AirPodsAdvertTest}.</p>
 */
public final class AirPodsAdvert {
    public static final int APPLE_ID = 0x004C;
    public static final int TYPE_PROXIMITY_PAIRING = 0x07;

    private static final int INDEX_TYPE = 0;
    private static final int INDEX_MODEL_HI = 3;
    private static final int INDEX_MODEL_LO = 4;
    private static final int INDEX_STATUS = 5;
    private static final int INDEX_COLOR = 9;
    /** The shortest message that has the status byte and the colour. */
    private static final int MIN_LENGTH = INDEX_COLOR + 1;

    private static final int BIT_IN_EAR_A = 0x02;
    private static final int BIT_IN_EAR_B = 0x08;

    /** Model and colour: the same pair of buds keeps it while its Bluetooth address rotates. */
    public final int deviceKey;
    /** 0, 1 or 2. */
    public final int budsInEars;

    private AirPodsAdvert(int deviceKey, int budsInEars) {
        this.deviceKey = deviceKey;
        this.budsInEars = budsInEars;
    }

    /**
     * @param data the manufacturer-specific data for {@link #APPLE_ID}, without the id itself
     *             ({@code ScanRecord.getManufacturerSpecificData(0x004C)})
     * @return null when it isn't an AirPods/Beats status message
     */
    @Nullable
    public static AirPodsAdvert parse(@Nullable byte[] data) {
        if (data == null || data.length < MIN_LENGTH || (data[INDEX_TYPE] & 0xFF) != TYPE_PROXIMITY_PAIRING) {
            return null;
        }
        int status = data[INDEX_STATUS] & 0xFF;
        int inEars = ((status & BIT_IN_EAR_A) != 0 ? 1 : 0) + ((status & BIT_IN_EAR_B) != 0 ? 1 : 0);
        int key = ((data[INDEX_MODEL_HI] & 0xFF) << 16) | ((data[INDEX_MODEL_LO] & 0xFF) << 8)
                | (data[INDEX_COLOR] & 0xFF);
        return new AirPodsAdvert(key, inEars);
    }
}
