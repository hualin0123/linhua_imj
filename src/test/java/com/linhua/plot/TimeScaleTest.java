package com.linhua.plot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 时间轴自动单位的合成数据单测（nice-step 选择、单位切换、换算与边界）。 */
public class TimeScaleTest {

    @Test
    public void invalidSpan_fallsBackToSeconds() {
        for (double span : new double[]{0, -10, Double.NaN, Double.POSITIVE_INFINITY}) {
            TimeScale ts = TimeScale.forSpan(span);
            assertEquals("s", ts.unit);
            assertEquals(1.0, ts.factor, 1e-12);
            assertEquals(1.0, ts.tickStep, 1e-12);
            assertEquals(0, ts.decimals);
            assertEquals("Time / s", ts.axisLabel());
        }
    }

    @Test
    public void unitAndStep_bySpan() {
        assertScale(30, "s", 10, 0);
        assertScale(90, "s", 30, 0);
        assertScale(180, "min", 60, 0);
        assertScale(480, "min", 120, 0);
        assertScale(2700, "min", 900, 0);
        assertScale(10800, "h", 3600, 0);
        assertScale(36000, "h", 10800, 0);
        assertScale(259200, "d", 86400, 0);
    }

    private static void assertScale(double span, String unit, double stepSeconds, int decimals) {
        TimeScale ts = TimeScale.forSpan(span);
        assertEquals("span=" + span, unit, ts.unit);
        assertEquals("span=" + span, stepSeconds, ts.stepSeconds, 1e-9);
        assertEquals("span=" + span, decimals, ts.decimals);
        assertEquals("span=" + span, "Time / " + unit, ts.axisLabel());
        assertTrue("tickStep > 0", ts.tickStep > 0);
        assertTrue("tickCount within [3,8]",
                span / ts.stepSeconds >= 3 - 1e-9 && span / ts.stepSeconds <= 8 + 1e-9);
    }

    @Test
    public void scale_convertsSecondsToDisplayUnit() {
        assertEquals(30.0, TimeScale.forSpan(30).scale(30), 1e-9);
        assertEquals(10.0, TimeScale.forSpan(600).scale(600), 1e-9);
        assertEquals(3.0, TimeScale.forSpan(10800).scale(10800), 1e-9);
        assertEquals(1.0, TimeScale.forSpan(259200).scale(86400), 1e-9);
    }

    @Test
    public void chooseStep_isMonotoneWithSpan() {
        double prev = 0;
        for (double span = 10; span <= 400000; span *= 1.07) {
            double step = TimeScale.chooseStep(span);
            assertTrue("step must not decrease at span=" + span, step >= prev);
            prev = step;
        }
    }

    @Test
    public void decimalsFor_fractionalTickStep() {
        assertEquals(0, TimeScale.decimalsFor(2));
        assertEquals(1, TimeScale.decimalsFor(0.5));
        assertEquals(2, TimeScale.decimalsFor(0.25));
    }

    @Test
    public void pulseSpan_unitsAndScale() {
        assertPulse(1e-12, "fs", 2e-13);
        assertPulse(1e-11, "ps", 2e-12);
        assertPulse(2e-9, "ps", 5e-10);
        assertPulse(5e-9, "ns", 1e-9);
        assertEquals(1000.0, TimeScale.forPulseSpan(1e-12).scale(1e-12), 1e-6);
        assertEquals(5.0, TimeScale.forPulseSpan(5e-9).scale(5e-9), 1e-9);
        assertEquals("fs", TimeScale.forPulseSpan(0).unit);
        assertEquals("fs", TimeScale.forPulseSpan(Double.NaN).unit);
    }

    private static void assertPulse(double span, String unit, double stepSeconds) {
        TimeScale ts = TimeScale.forPulseSpan(span);
        assertEquals("span=" + span, unit, ts.unit);
        assertEquals("span=" + span, stepSeconds, ts.stepSeconds, 1e-18);
        assertEquals("span=" + span, "Time / " + unit, ts.axisLabel());
        assertTrue("tickStep > 0", ts.tickStep > 0);
    }
}
