package com.gpsbt.transfer.ui;

import com.gpsbt.transfer.ui.view.SatelliteRadarView;

import java.util.Collections;
import java.util.Comparator;
import java.util.List;

public final class SatelliteOrder {

    public static final Comparator<SatelliteRadarView.Sat> BY_USED_THEN_SNR =
            new Comparator<SatelliteRadarView.Sat>() {
                @Override
                public int compare(SatelliteRadarView.Sat left, SatelliteRadarView.Sat right) {
                    if (left.used != right.used) {
                        return left.used ? -1 : 1;
                    }
                    return Integer.compare(right.snr, left.snr);
                }
            };

    private SatelliteOrder() {
    }

    public static void sort(List<SatelliteRadarView.Sat> satellites) {
        if (satellites == null || satellites.size() < 2) {
            return;
        }
        Collections.sort(satellites, BY_USED_THEN_SNR);
    }
}
