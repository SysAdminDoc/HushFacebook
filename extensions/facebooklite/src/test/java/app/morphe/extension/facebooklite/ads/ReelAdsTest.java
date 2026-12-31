/*
 * Copyright 2026 Hushfacebook contributors
 * https://github.com/SysAdminDoc/Hushfacebook
 */
package app.morphe.extension.facebooklite.ads;

import static org.junit.Assert.assertEquals;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class ReelAdsTest {
    @Before
    @After
    public void aLiteThatJustOpened() {
        ReelAds.startOverForTests();
    }

    @Test
    public void eachReelCountsOnceHoweverOftenLiteReportsIt() {
        assertEquals(0, ReelAds.count());
        ReelAds.reported(new Object[] {new Object(), "one", "a", "b"});
        ReelAds.reported(new Object[] {new Object(), "one", "c", "d"});
        ReelAds.reported(new Object[] {new Object(), "two", "a", "b"});
        assertEquals(2, ReelAds.count());
    }

    @Test
    public void argumentsOfAnotherShapeCountNothing() {
        ReelAds.reported(null);
        ReelAds.reported(new Object[0]);
        ReelAds.reported(new Object[] {"one"});
        ReelAds.reported(new Object[] {new Object(), null});
        ReelAds.reported(new Object[] {new Object(), 7});
        ReelAds.reported(new Object[] {new Object(), ""});
        assertEquals(0, ReelAds.count());
    }

    @Test
    public void theCountStopsRatherThanGrowAllDay() {
        for (int ad = 0; ad < ReelAds.MOST + 5; ad++) ReelAds.reported(new Object[] {null, "ad " + ad});
        assertEquals(ReelAds.MOST, ReelAds.count());
    }
}
