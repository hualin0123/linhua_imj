package com.linhua.plot;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** AxisScale 通用刻度引擎的合成数据单测（自定义步长/单位表，非时间量纲亦可复用）。 */
public class AxisScaleTest {

    @Test
    public void customLengthScale_picksNiceStepAndUnit() {
        AxisScale length = new AxisScale("Position",
            new double[]{1, 2, 5, 10, 20, 50, 100, 200, 500, 1000, 2000, 5000}, 3, 8,
            new AxisScale.Unit[]{
                new AxisScale.Unit(1, 1.0, "mm"),
                new AxisScale.Unit(100, 0.01, "cm"),
                new AxisScale.Unit(1000, 0.001, "m")
            });

        AxisScale.Scale shortSpan = length.forSpan(30);
        assertEquals("mm", shortSpan.unit);
        assertEquals(10, shortSpan.stepBase, 1e-9);
        assertEquals("Position / mm", shortSpan.axisLabel());
        assertEquals(10, shortSpan.scale(10), 1e-9);

        AxisScale.Scale midSpan = length.forSpan(300);
        assertEquals("cm", midSpan.unit);
        assertEquals(100, midSpan.stepBase, 1e-9);
        assertEquals("Position / cm", midSpan.axisLabel());
        assertEquals(3, midSpan.scale(300), 1e-9);

        AxisScale.Scale longSpan = length.forSpan(3000);
        assertEquals("m", longSpan.unit);
        assertEquals(1000, longSpan.stepBase, 1e-9);
        assertEquals("Position / m", longSpan.axisLabel());
        assertEquals(3, longSpan.scale(3000), 1e-9);
    }

    @Test
    public void invalidSpan_fallsBackToSmallestUnit() {
        assertEquals("fs", AxisScale.PULSE.forSpan(-1).unit);
        assertEquals("s", AxisScale.ELAPSED.forSpan(Double.NaN).unit);
    }
}
