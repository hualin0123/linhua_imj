package com.linhua.kline;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** PriceBucketCore 的合成数据单测：分档边界、闭式求和、空档保留。 */
public class PriceBucketCoreTest {

    private static List<KLineCore.Trade> trades(double[] prices, double[] amounts, double[] shares) {
        List<KLineCore.Trade> out = new ArrayList<>();
        for (int i = 0; i < prices.length; i++) {
            out.add(new KLineCore.Trade("2026-01-01", prices[i], shares[i], amounts[i]));
        }
        return out;
    }

    @Test
    public void bucketStart_floorsToWidthBoundary() {
        assertEquals(65, PriceBucketCore.bucketStart(69.45, 5), 1e-9);
        assertEquals(70, PriceBucketCore.bucketStart(70, 5), 1e-9);
        assertEquals(70, PriceBucketCore.bucketStart(74.99, 5), 1e-9);
        assertEquals(75, PriceBucketCore.bucketStart(75, 5), 1e-9);
        assertEquals(-5, PriceBucketCore.bucketStart(-0.01, 5), 1e-9); // floor 而非截断
    }

    @Test
    public void aggregate_closedFormSumsKeepEmptyBuckets() {
        double[] prices = {69, 70, 74.99, 75, 79.99, 85};
        double[] amounts = {100, 200, 300, 400, 500, 600};
        double[] shares = {1, 2, 3, 4, 5, 6};
        PriceBucketCore.Result r = PriceBucketCore.aggregate(trades(prices, amounts, shares), 5);

        assertEquals(5, r.buckets.length); // 65,70,75,80,85（80 为空档）
        assertEquals(65, r.buckets[0].low, 1e-9);
        assertEquals(100, r.buckets[0].spent, 1e-9);
        assertEquals(500, r.buckets[1].spent, 1e-9); // 200+300
        assertEquals(2, r.buckets[1].trades);
        assertEquals(5, r.buckets[1].shares, 1e-9);
        assertEquals(900, r.buckets[2].spent, 1e-9); // 400+500
        assertEquals(0, r.buckets[3].spent, 1e-9);   // 空档补 0
        assertEquals(0, r.buckets[3].trades);
        assertEquals(600, r.buckets[4].spent, 1e-9);
        assertEquals(2100, r.totalSpent, 1e-9); // 100+200+300+400+500+600
        assertEquals(21, r.totalShares, 1e-9);
        assertEquals(6, r.trades);
        assertEquals("$65–$70", PriceBucketCore.bucketLabel(65, 5));
        assertEquals("$30,347", PriceBucketCore.money(30347));
    }

    @Test
    public void aggregate_skipsInvalidRowsAndHandlesEmptyInput() {
        List<KLineCore.Trade> rows = new ArrayList<>();
        rows.add(new KLineCore.Trade("2026-01-01", Double.NaN, 1, 100));
        rows.add(new KLineCore.Trade("2026-01-01", 72, 1, Double.NaN));
        rows.add(new KLineCore.Trade("2026-01-01", 72, 2, 144));
        PriceBucketCore.Result r = PriceBucketCore.aggregate(rows, 5);
        assertEquals(1, r.buckets.length);
        assertEquals(70, r.buckets[0].low, 1e-9);
        assertEquals(144, r.buckets[0].spent, 1e-9);
        assertEquals(1, r.trades);

        assertEquals(0, PriceBucketCore.aggregate(null, 5).buckets.length);
        assertEquals(0, PriceBucketCore.aggregate(new ArrayList<KLineCore.Trade>(), 5).buckets.length);
    }

    @Test
    public void aggregate_rejectsNonPositiveWidth() {
        try {
            PriceBucketCore.aggregate(trades(new double[]{70}, new double[]{1}, new double[]{1}), 0);
            fail("width=0 should be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("正数"));
        }
    }

    @Test
    public void parseTradesThenAggregate_matchesRealFileLayout() {
        List<List<String>> rows = new ArrayList<>();
        rows.add(Arrays.asList("日期", "股票名称", "单价", "股数", "金额"));
        rows.add(Arrays.asList("46255", "MSTR", "69.45", "42", "2916.9"));
        rows.add(Arrays.asList("46274", "MSTR", "70.6", "58", "2964.8"));
        rows.add(Arrays.asList("46275", "MSTR", "74.36", "39", "2900.04"));
        rows.add(Arrays.asList("", "", "", "", ""));

        PriceBucketCore.Result r = PriceBucketCore.aggregate(KLineCore.parseTrades(rows), 5);
        assertEquals(2, r.buckets.length); // 65-70, 70-75
        assertEquals(2916.9, r.buckets[0].spent, 1e-6);
        assertEquals(5864.84, r.buckets[1].spent, 1e-6);
        assertArrayEquals(new double[]{65, 70},
                new double[]{r.buckets[0].low, r.buckets[1].low}, 1e-9);
    }

    @Test
    public void boxSummary_linearQuartilesClosedForm() {
        double[] prices = {9, 1, 8, 2, 7, 3, 6, 4, 5};
        double[] shares = new double[prices.length];
        Arrays.fill(shares, 1.0);
        PriceBucketCore.BoxSummary s = PriceBucketCore.boxSummary(trades(prices, prices, shares));

        assertEquals(9, s.count);
        assertEquals(1, s.min, 1e-9);
        assertEquals(3, s.q1, 1e-9);      // (n-1)*0.25 = 2 -> 第3个数
        assertEquals(5, s.median, 1e-9);
        assertEquals(5, s.avgCost, 1e-9);    // 1..9 的闭式均值
        assertEquals(7, s.q3, 1e-9);      // (n-1)*0.75 = 6 -> 第7个数
        assertEquals(9, s.max, 1e-9);
        assertEquals(1, s.lowerWhisker, 1e-9);
        assertEquals(9, s.upperWhisker, 1e-9);
        assertEquals(0, s.outliers.length);
    }

    @Test
    public void boxSummary_avgCostIsShareWeighted() {
        double[] prices = {10, 20};
        double[] amounts = {10, 180};
        double[] shares = {1, 9};
        PriceBucketCore.BoxSummary s = PriceBucketCore.boxSummary(trades(prices, amounts, shares));

        assertEquals(19, s.avgCost, 1e-9); // (10+180)/(1+9)，不是简单均值 15
    }

    @Test
    public void boxSummary_iqrOutliersAndEmptyInput() {
        double[] prices = {1, 2, 3, 4, 5, 6, 7, 8, 100};
        double[] ones = new double[prices.length];
        Arrays.fill(ones, 1.0);
        PriceBucketCore.BoxSummary s = PriceBucketCore.boxSummary(trades(prices, ones, ones));

        assertEquals(3, s.q1, 1e-9);
        assertEquals(7, s.q3, 1e-9);
        assertEquals(1, s.lowerWhisker, 1e-9);
        assertEquals(8, s.upperWhisker, 1e-9); // 100 超过上围栏 13，须为离群点
        assertArrayEquals(new double[]{100}, s.outliers, 1e-9);

        PriceBucketCore.BoxSummary empty = PriceBucketCore.boxSummary(new ArrayList<KLineCore.Trade>());
        assertTrue(Double.isNaN(empty.median));
        assertTrue(Double.isNaN(empty.avgCost));
        assertEquals(0, empty.outliers.length);
        assertEquals(0, empty.count);
    }

    @Test
    public void density_matchesGaussianKernelAtKnownPoint() {
        double[] ones = {1, 1};
        double[] d = PriceBucketCore.density(
                trades(new double[]{0, 0}, ones, ones), new double[]{0}, 1.0);
        // 归一化 KDE：两点均在 0，h=1 时密度 = (φ(0)+φ(0))/2 = φ(0)
        assertEquals(1.0 / Math.sqrt(2 * Math.PI), d[0], 1e-9);
    }

    @Test
    public void density_integratesToAboutOne() {
        double[] prices = {0, 10, 10};
        double[] ones = new double[prices.length];
        Arrays.fill(ones, 1.0);
        int n = 4000;
        double lo = -5, hi = 15;
        double step = (hi - lo) / (n - 1);
        double[] grid = new double[n];
        for (int i = 0; i < n; i++) {
            grid[i] = lo + step * i;
        }
        double[] d = PriceBucketCore.density(trades(prices, ones, ones), grid, 1.0);
        double integral = 0;
        for (int i = 1; i < n; i++) {
            integral += 0.5 * (d[i - 1] + d[i]) * step;
        }
        assertEquals(1.0, integral, 1e-3);
        assertTrue(PriceBucketCore.suggestBandwidth(trades(prices, ones, ones)) > 0);
    }

    @Test
    public void pointCount_scalesWithAmount() {
        assertEquals(1, PriceBucketCore.pointCount(5000, 5000));
        assertEquals(3, PriceBucketCore.pointCount(12500, 5000));
        assertEquals(1, PriceBucketCore.pointCount(1000, 5000)); // 小额仍保留 1 点
        assertEquals(1, PriceBucketCore.pointCount(5000, 0));   // 0 = 每笔 1 点
        assertEquals(0, PriceBucketCore.pointCount(Double.NaN, 5000));
        assertEquals(100, PriceBucketCore.pointCount(1e9, 5000)); // 上限保护
    }
}
