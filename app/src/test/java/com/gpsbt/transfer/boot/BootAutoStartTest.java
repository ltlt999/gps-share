package com.gpsbt.transfer.boot;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class BootAutoStartTest {

    @Test
    public void startsWhenSwitchOnAndEverythingReady() {
        assertTrue(BootAutoStart.shouldAutoStart(true, false, false, true));
    }

    @Test
    public void doesNothingWhenSwitchOff() {
        assertFalse(BootAutoStart.shouldAutoStart(false, false, false, true));
        assertFalse(BootAutoStart.shouldAutoStart(false, false, true, false));
    }

    @Test
    public void doesNotStartWhenPrerequisitesMissing() {
        assertFalse(BootAutoStart.shouldAutoStart(true, false, false, false));
    }

    @Test
    public void onlyOncePerProcess() {
        assertTrue(BootAutoStart.shouldAutoStart(true, false, false, true));
        assertFalse(BootAutoStart.shouldAutoStart(true, true, false, true));
    }

    @Test
    public void doesNotDuplicateWhenServiceAlreadyRunning() {
        assertFalse(BootAutoStart.shouldAutoStart(true, false, true, true));
        assertFalse(BootAutoStart.shouldAutoStart(true, true, true, true));
    }
}
