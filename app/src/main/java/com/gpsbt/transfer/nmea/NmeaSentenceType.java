package com.gpsbt.transfer.nmea;

import java.util.EnumSet;
import java.util.Set;

public enum NmeaSentenceType {
    GGA, RMC, GSA, GSV, VTG;

    public static Set<NmeaSentenceType> all() {
        return EnumSet.allOf(NmeaSentenceType.class);
    }
}
