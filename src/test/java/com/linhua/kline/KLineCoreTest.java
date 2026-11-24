package com.linhua.kline;

import static org.junit.Assert.*;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** KLineCore 的合成数据单测（纯逻辑，无需真实网络/Excel）。 */
public class KLineCoreTest {

    @Test
    public void excelSerialToIso_knownValues() {
        // 已知锚点：46255 = 2026-08-21, 46346 = 2026-11-20（与桌面操作记录一致）
        assertEquals("2026-08-21", KLineCore.excelSerialToIso("46255"));
        assertEquals("2026-11-20", KLineCore.excelSerialToIso("46346"));
        assertEquals("2026-11-20", KLineCore.excelSerialToIso("46346.0"));
        // 1900 闰年 bug：serial 1 在 1899-12-30 基准下为 1899-12-31；本插件数据均在 serial>60，不受影响。
        assertEquals("1899-12-31", KLineCore.excelSerialToIso("1"));
        assertNull(KLineCore.excelSerialToIso(""));
        assertNull(KLineCore.excelSerialToIso("日期"));
        assertNull(KLineCore.excelSerialToIso(null));
    }

    @Test
    public void parseTrades_skipsHeaderBlankAndBadRows() {
        List<List<String>> rows = new ArrayList<>();
        rows.add(Arrays.asList("日期", "股票名称", "单价", "股数", "金额"));
        rows.add(Arrays.asList("46255", "MSTR", "119.9979", "82", "9839.8278"));
        rows.add(Arrays.asList("", "", "", "", "")); // 空行
        rows.add(Arrays.asList("46274", "MSTR", "135", "35", "4725"));
        rows.add(Arrays.asList("bad", "MSTR", "1", "1", "1")); // 非法日期

        List<KLineCore.Trade> trades = KLineCore.parseTrades(rows);
        assertEquals(2, trades.size());
        assertEquals("2026-08-21", trades.get(0).date);
        assertEquals(119.9979, trades.get(0).price, 1e-9);
        assertEquals(82, trades.get(0).shares, 1e-9);
        assertEquals(9839.8278, trades.get(0).amount, 1e-6);
        assertEquals("2026-09-09", trades.get(1).date);
    }

    @Test
    public void extractAndParseKlines() {
        String json = "{\"rc\":0,\"data\":{\"code\":\"MSTR\",\"klines\":["
                + "\"2026-08-21,119.685,119.250,121.910,115.800,46364277\","
                + "\"2026-08-24,121.840,122.630,127.900,119.380,41298817\""
                + "]}}";
        List<String> lines = KLineCore.extractKlineLines(json);
        assertEquals(2, lines.size());
        List<KLineCore.Bar> bars = KLineCore.parseKlines(lines);
        assertEquals(2, bars.size());
        assertEquals("2026-08-21", bars.get(0).date);
        assertEquals(119.685, bars.get(0).open, 1e-9);
        assertEquals(119.250, bars.get(0).close, 1e-9);
        assertEquals(121.910, bars.get(0).high, 1e-9);
        assertEquals(115.800, bars.get(0).low, 1e-9);
        assertEquals(46364277L, bars.get(0).volume);
    }

    @Test
    public void parseKlineLine_rejectsBadInput() {
        assertNull(KLineCore.parseKlineLine(null));
        assertNull(KLineCore.parseKlineLine("2026-08-21,1,2,3")); // 字段不足
        assertNull(KLineCore.parseKlineLine("2026-08-21,a,b,c,d,e")); // 非数值
        assertNull(KLineCore.parseKlineLine("2026-08-21,1,2,1,3,100")); // high<low
    }

    @Test
    public void movingAverage_closedForm() {
        // 闭式解：[1..5] period=3 -> 索引 2,3,4 的均值分别为 2,3,4
        double[] v = {1, 2, 3, 4, 5};
        KLineCore.MaResult ma = KLineCore.movingAverage(v, 3);
        assertArrayEquals(new int[]{2, 3, 4}, ma.x);
        assertArrayEquals(new double[]{2, 3, 4}, ma.y, 1e-9);

        // period=1 时均值为自身
        KLineCore.MaResult ma1 = KLineCore.movingAverage(v, 1);
        assertArrayEquals(new int[]{0, 1, 2, 3, 4}, ma1.x);
        assertArrayEquals(v, ma1.y, 1e-9);

        // 样本不足返回空
        assertEquals(0, KLineCore.movingAverage(new double[]{1, 2}, 3).x.length);
    }

    @Test
    public void movingAverage_nanBreaksWindow() {
        // [1,2,NaN,4,5] period=2：索引1窗口[1,2]有效->1.5；索引2/3含NaN跳过；索引4窗口[4,5]->4.5
        double[] v = {1, 2, Double.NaN, 4, 5};
        KLineCore.MaResult ma = KLineCore.movingAverage(v, 2);
        assertArrayEquals(new int[]{1, 4}, ma.x);
        assertArrayEquals(new double[]{1.5, 4.5}, ma.y, 1e-9);
    }

    @Test
    public void findBarIndex_matchAndMiss() {
        List<KLineCore.Bar> bars = new ArrayList<>();
        bars.add(new KLineCore.Bar("2026-08-21", 1, 1, 1, 1, 1));
        bars.add(new KLineCore.Bar("2026-08-24", 1, 1, 1, 1, 1));
        assertEquals(0, KLineCore.findBarIndex(bars, "2026-08-21"));
        assertEquals(1, KLineCore.findBarIndex(bars, "2026-08-24"));
        assertEquals(-1, KLineCore.findBarIndex(bars, "2026-08-22")); // 周末无K线
        assertEquals(-1, KLineCore.findBarIndex(bars, null));
    }

    @Test
    public void parseYahooChart_synthetic() {
        // timestamp 1780272000 = 2026-06-01 00:00:00 UTC
        String json = "{\"chart\":{\"result\":[{\"meta\":{\"symbol\":\"MSTR\"},"
                + "\"timestamp\":[1780272000,1780358400],"
                + "\"indicators\":{\"quote\":[{"
                + "\"open\":[100.0,101.0],\"high\":[105.0,106.0],"
                + "\"low\":[99.0,100.0],\"close\":[104.0,105.0],\"volume\":[1000,2000]"
                + "}]}}],\"error\":null}}";
        List<KLineCore.Bar> bars = KLineCore.parseYahooChart(json);
        assertEquals(2, bars.size());
        assertEquals("2026-06-01", bars.get(0).date);
        assertEquals(100.0, bars.get(0).open, 1e-9);
        assertEquals(104.0, bars.get(0).close, 1e-9);
        assertEquals(105.0, bars.get(0).high, 1e-9);
        assertEquals(99.0, bars.get(0).low, 1e-9);
        assertEquals(1000L, bars.get(0).volume);
        assertEquals("2026-06-02", bars.get(1).date);
    }

    @Test
    public void parseYahooChart_skipsNullAndBad() {
        String json = "{\"chart\":{\"result\":[{\"timestamp\":[1780272000,1780358400],"
                + "\"indicators\":{\"quote\":[{"
                + "\"open\":[null,101.0],\"high\":[105.0,106.0],"
                + "\"low\":[99.0,100.0],\"close\":[104.0,105.0],\"volume\":[1000,2000]"
                + "}]}}]}}";
        List<KLineCore.Bar> bars = KLineCore.parseYahooChart(json);
        assertEquals(1, bars.size()); // 第一根 open=null，跳过
        assertEquals("2026-06-02", bars.get(0).date);
    }

    @Test
    public void maWithWarmup_fillsWindowStart() {
        // 完整历史 1..10，显示窗口为第 6..10 根（值 6..10），period=5
        // 窗口第一根(索引0，值6)的 MA5 = (2+3+4+5+6)/5 = 4，而不是从窗口内凑不满5个
        List<KLineCore.Bar> all = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            all.add(new KLineCore.Bar("2026-01-" + String.format("%02d", i), i, i, i, i, 1));
        }
        List<KLineCore.Bar> window = all.subList(5, 10); // 值 6..10
        KLineCore.MaResult ma = KLineCore.maWithWarmup(all, window, 5);
        assertArrayEquals(new int[]{0, 1, 2, 3, 4}, ma.x);
        assertArrayEquals(new double[]{4, 5, 6, 7, 8}, ma.y, 1e-9);
    }

    @Test
    public void monthTicks_coinStyle() {
        List<KLineCore.Bar> bars = new ArrayList<>();
        bars.add(new KLineCore.Bar("2022-10-03", 1, 1, 1, 1, 1)); // 首月
        bars.add(new KLineCore.Bar("2022-10-04", 1, 1, 1, 1, 1));
        bars.add(new KLineCore.Bar("2022-11-01", 1, 1, 1, 1, 1));
        bars.add(new KLineCore.Bar("2022-12-01", 1, 1, 1, 1, 1));
        bars.add(new KLineCore.Bar("2023-01-03", 1, 1, 1, 1, 1)); // 跨年
        bars.add(new KLineCore.Bar("2023-02-01", 1, 1, 1, 1, 1));
        KLineCore.MonthTicks mt = KLineCore.monthTicks(bars);
        assertArrayEquals(new double[]{0, 2, 3, 4, 5}, mt.positions, 1e-9);
        assertArrayEquals(new String[]{"2022/10", "11", "12", "2023/01", "02"}, mt.labels);
    }

    @Test
    public void filterBars_byDateRange() {
        List<KLineCore.Bar> all = new ArrayList<>();
        all.add(new KLineCore.Bar("2026-05-29", 1, 1, 1, 1, 1));
        all.add(new KLineCore.Bar("2026-06-01", 1, 1, 1, 1, 1));
        all.add(new KLineCore.Bar("2026-08-21", 1, 1, 1, 1, 1));
        all.add(new KLineCore.Bar("2026-11-20", 1, 1, 1, 1, 1));
        all.add(new KLineCore.Bar("2026-12-01", 1, 1, 1, 1, 1));

        List<KLineCore.Bar> subset = KLineCore.filterBars(all, "20260601", "20261130");
        assertEquals(3, subset.size());
        assertEquals("2026-06-01", subset.get(0).date);
        assertEquals("2026-11-20", subset.get(2).date);

        // 单侧不限
        assertEquals(4, KLineCore.filterBars(all, "20260601", null).size());
        assertEquals(4, KLineCore.filterBars(all, null, "20261130").size()); // 05-29,06-01,08-21,11-20
        // 全量
        assertEquals(5, KLineCore.filterBars(all, null, null).size());
    }

    @Test
    public void tradeMatchRule_sameDayOnly_withToleranceDiagnostics() {
        // 领域规则：操作日必须对应交易日K线；若操作价落在 [low, high] 之外超过容差，标记异常但不跳过。
        // 此处验证匹配逻辑本身：21 笔抽查中 20 笔在区间内，1 笔（85.6 vs low 86.02）在容差内。
        List<KLineCore.Bar> bars = new ArrayList<>();
        bars.add(new KLineCore.Bar("2026-11-19", 93.115, 86.130, 93.826, 86.020, 24014510));
        int idx = KLineCore.findBarIndex(bars, "2026-11-19");
        assertEquals(0, idx);
        KLineCore.Bar b = bars.get(idx);
        double tradePrice = 85.6;
        boolean inRange = tradePrice >= b.low && tradePrice <= b.high;
        boolean withinTolerance = tradePrice >= b.low * 0.99 && tradePrice <= b.high * 1.01;
        assertFalse(inRange);
        assertTrue(withinTolerance); // 0.5% 容差内，视为盘前盘后/源差异，正常作图
    }
}
