package com.linhua.plot;

import static org.junit.Assert.assertEquals;

import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

/** Plot 刻度格式化的合成数据单测（VERIFICATION.md §9：改动旧代码须补测试）。 */
public class PlotTest {

    private static String formatTick(double v, double step, Integer decimals) throws Exception {
        Method m = Plot.class.getDeclaredMethod("formatTick", double.class, double.class, Integer.class);
        m.setAccessible(true);
        return (String) m.invoke(null, v, step, decimals);
    }

    @Test
    public void formatTick_negativeZeroBecomesZero() throws Exception {
        assertEquals("0", formatTick(-0.0, 10, 0));
        assertEquals("0", formatTick(0.0, 10, 0));
    }

    @Test
    public void formatTick_decimals() throws Exception {
        assertEquals("1.5", formatTick(1.5, 1, 1));
        assertEquals("12", formatTick(12.3, 10, 0));
    }

    @Test
    public void defaultSaveName_isGeneric() throws Exception {
        Plot p = new Plot("t", "x", "y");
        java.lang.reflect.Field f = Plot.class.getDeclaredField("saveName");
        f.setAccessible(true);
        assertEquals("figure", f.get(p));
        p.setSaveName("MSTR");
        assertEquals("MSTR", f.get(p));
        p.setSaveName("  ");
        assertEquals("MSTR", f.get(p)); // 空白输入不覆盖
    }

    @Test
    public void lookupXTickLabel_firstAndBeyond() throws Exception {
        Plot p = new Plot("t", "x", "y");
        Map<Double, String> labels = new HashMap<>();
        labels.put(0.0, "2026-06-01");
        labels.put(1.0, "06-02");
        labels.put(2.0, "06-03");
        p.setXTickLabels(labels);
        Method m = Plot.class.getDeclaredMethod("lookupXTickLabel", double.class, double.class);
        m.setAccessible(true);
        // 首刻度 0.0 命中日期
        assertEquals("2026-06-01", m.invoke(p, 0.0, 1.0));
        // 末端越界刻度（如 2 之后）钳制到最近的 key
        assertEquals("06-03", m.invoke(p, 5.0, 1.0));
    }
}
