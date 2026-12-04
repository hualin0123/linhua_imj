package com.linhua.kline;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.TreeMap;

/**
 * 按成交单价分档统计花费、计算价格箱状图五数概括的纯逻辑（不依赖 UI / Excel / 网络）。
 *
 * <p>分档规则：价 {@code p} 落入 {@code [floor(p/width)*width, +width)}，
 * 花费取操作记录的「金额」列，股数取「股数」列。返回的数组包含空档，
 * 便于从图上直接看出哪些价位没有买入。箱状图用线性插值四分位数，
 * 以 1.5×IQR 为围栏识别离群点。</p>
 *
 * @author Hua Lin
 * @since 0.1.0
 */
public final class PriceBucketCore {

    /** 单个价位档。区间为左闭右开：[low, high)。 */
    public static final class Bucket {
        public final double low;
        public final double high;
        public final double spent;
        public final double shares;
        public final int trades;

        Bucket(double low, double high, double spent, double shares, int trades) {
            this.low = low;
            this.high = high;
            this.spent = spent;
            this.shares = shares;
            this.trades = trades;
        }
    }

    /** 汇总结果：buckets 按价格从低到高排列。 */
    public static final class Result {
        public final Bucket[] buckets;
        public final double totalSpent;
        public final double totalShares;
        public final int trades;

        Result(Bucket[] buckets, double totalSpent, double totalShares, int trades) {
            this.buckets = buckets;
            this.totalSpent = totalSpent;
            this.totalShares = totalShares;
            this.trades = trades;
        }
    }

    /** 价格箱状图五数概括 + 加权平均成本；whisker 为 1.5×IQR 围栏内的极值。 */
    public static final class BoxSummary {
        public final double min;
        public final double q1;
        public final double median;
        public final double avgCost;
        public final double q3;
        public final double max;
        public final double lowerWhisker;
        public final double upperWhisker;
        public final double[] outliers;
        public final int count;

        BoxSummary(double min, double q1, double median, double avgCost, double q3, double max,
                   double lowerWhisker, double upperWhisker, double[] outliers, int count) {
            this.min = min;
            this.q1 = q1;
            this.median = median;
            this.avgCost = avgCost;
            this.q3 = q3;
            this.max = max;
            this.lowerWhisker = lowerWhisker;
            this.upperWhisker = upperWhisker;
            this.outliers = outliers;
            this.count = count;
        }
    }

    private static final class Acc {
        double spent;
        double shares;
        int trades;
    }

    private static final int MAX_BUCKETS = 10000;

    private PriceBucketCore() {
    }

    /** 返回价格所在档的左边界，例如 width=5 时 69.45 -> 65，70 -> 70，74.99 -> 70。 */
    public static double bucketStart(double price, double width) {
        checkWidth(width);
        if (!Double.isFinite(price)) {
            throw new IllegalArgumentException("price must be finite");
        }
        return Math.floor(price / width) * width;
    }

    /**
     * 把交易记录按单价分档并统计花费。无效价格/金额的行会被跳过；
     * 空档以 0 值保留，使价格分布中的缺口可见。
     */
    public static Result aggregate(List<KLineCore.Trade> trades, double width) {
        checkWidth(width);
        Result empty = new Result(new Bucket[0], 0, 0, 0);
        if (trades == null || trades.isEmpty()) {
            return empty;
        }

        TreeMap<Long, Acc> byBucket = new TreeMap<>();
        double totalSpent = 0;
        double totalShares = 0;
        int counted = 0;
        long min = Long.MAX_VALUE;
        long max = Long.MIN_VALUE;

        for (KLineCore.Trade t : trades) {
            if (t == null || !Double.isFinite(t.price) || !Double.isFinite(t.amount)) {
                continue;
            }
            long idx = (long) Math.floor(t.price / width);
            Acc a = byBucket.get(idx);
            if (a == null) {
                a = new Acc();
                byBucket.put(idx, a);
            }
            a.spent += t.amount;
            if (Double.isFinite(t.shares)) {
                a.shares += t.shares;
                totalShares += t.shares;
            }
            a.trades++;
            totalSpent += t.amount;
            counted++;
            if (idx < min) {
                min = idx;
            }
            if (idx > max) {
                max = idx;
            }
        }
        if (counted == 0) {
            return empty;
        }
        long count = max - min + 1;
        if (count > MAX_BUCKETS) {
            throw new IllegalArgumentException("价位档数量过多（" + count + "），请增大每档宽度。");
        }

        List<Bucket> buckets = new ArrayList<>((int) count);
        for (long i = min; i <= max; i++) {
            double low = i * width;
            Acc a = byBucket.get(i);
            buckets.add(new Bucket(low, low + width,
                    a == null ? 0 : a.spent,
                    a == null ? 0 : a.shares,
                    a == null ? 0 : a.trades));
        }
        return new Result(buckets.toArray(new Bucket[0]), totalSpent, totalShares, counted);
    }

    /**
     * 计算买入单价的箱状图统计量：线性插值四分位数 + 1.5×IQR 围栏。
     * 无效价格行被跳过；无有效价格时返回全 NaN 且 outliers 为空的摘要。
     */
    public static BoxSummary boxSummary(List<KLineCore.Trade> trades) {
        double[] values = new double[trades == null ? 0 : trades.size()];
        int n = 0;
        if (trades != null) {
            for (KLineCore.Trade t : trades) {
                if (t != null && Double.isFinite(t.price)) {
                    values[n++] = t.price;
                }
            }
        }
        if (n == 0) {
            return new BoxSummary(Double.NaN, Double.NaN, Double.NaN, Double.NaN,
                    Double.NaN, Double.NaN, Double.NaN, Double.NaN, new double[0], 0);
        }
        double[] sorted = Arrays.copyOf(values, n);
        Arrays.sort(sorted);
        double totalAmount = 0;
        double totalShares = 0;
        if (trades != null) {
            for (KLineCore.Trade t : trades) {
                if (t == null || !Double.isFinite(t.price) || !Double.isFinite(t.amount)
                        || !Double.isFinite(t.shares) || t.shares <= 0) {
                    continue;
                }
                totalAmount += t.amount;
                totalShares += t.shares;
            }
        }
        double priceSum = 0;
        for (double v : sorted) {
            priceSum += v;
        }
        double avgCost = totalShares > 0 ? totalAmount / totalShares : priceSum / n;
        double q1 = quantile(sorted, 0.25);
        double median = quantile(sorted, 0.50);
        double q3 = quantile(sorted, 0.75);
        double iqr = q3 - q1;
        double lowFence = q1 - 1.5 * iqr;
        double highFence = q3 + 1.5 * iqr;
        double lowerWhisker = sorted[0];
        double upperWhisker = sorted[n - 1];
        for (double v : sorted) {
            if (v >= lowFence) {
                lowerWhisker = v;
                break;
            }
        }
        for (int i = n - 1; i >= 0; i--) {
            if (sorted[i] <= highFence) {
                upperWhisker = sorted[i];
                break;
            }
        }
        List<Double> outliers = new ArrayList<>();
        for (double v : sorted) {
            if (v < lowFence || v > highFence) {
                outliers.add(v);
            }
        }
        double[] out = new double[outliers.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = outliers.get(i);
        }
        return new BoxSummary(sorted[0], q1, median, avgCost, q3, sorted[n - 1],
                lowerWhisker, upperWhisker, out, n);
    }

    private static double quantile(double[] sorted, double p) {
        double pos = (sorted.length - 1) * p;
        int lo = (int) Math.floor(pos);
        int hi = (int) Math.ceil(pos);
        if (lo == hi) {
            return sorted[lo];
        }
        return sorted[lo] + (sorted[hi] - sorted[lo]) * (pos - lo);
    }

    /** Silverman 经验法则估计高斯核带宽；无有效价格时返回 NaN。 */
    public static double suggestBandwidth(List<KLineCore.Trade> trades) {
        double[] values = finitePrices(trades);
        int n = values.length;
        if (n == 0) {
            return Double.NaN;
        }
        double[] sorted = Arrays.copyOf(values, n);
        Arrays.sort(sorted);
        double mean = 0;
        for (double v : values) {
            mean += v;
        }
        mean /= n;
        double variance = 0;
        for (double v : values) {
            variance += (v - mean) * (v - mean);
        }
        double sd = n > 1 ? Math.sqrt(variance / (n - 1)) : 0;
        double iqr = quantile(sorted, 0.75) - quantile(sorted, 0.25);
        double spread = iqr > 0 ? iqr / 1.349 : sd;
        if (!(spread > 0)) {
            spread = Math.abs(mean) > 0 ? Math.abs(mean) * 0.01 : 1.0;
        }
        return 0.9 * spread * Math.pow(n, -0.2);
    }

    /**
     * 高斯核密度估计，返回每个 grid 点的概率密度（积分约为 1）。
     * bandwidth 非正或无有效价格时返回全 0。
     */
    public static double[] density(List<KLineCore.Trade> trades, double[] grid, double bandwidth) {
        double[] out = new double[grid == null ? 0 : grid.length];
        if (grid == null || !Double.isFinite(bandwidth) || bandwidth <= 0) {
            return out;
        }
        double[] values = finitePrices(trades);
        if (values.length == 0) {
            return out;
        }
        double norm = 1.0 / (values.length * bandwidth * Math.sqrt(2 * Math.PI));
        for (int i = 0; i < grid.length; i++) {
            double sum = 0;
            for (double v : values) {
                double u = (grid[i] - v) / bandwidth;
                sum += Math.exp(-0.5 * u * u);
            }
            out[i] = norm * sum;
        }
        return out;
    }

    /**
     * 一笔交易生成多少个散点：amount/dollarsPerPoint 四舍五入，至少 1 个，最多 100 个；
     * dollarsPerPoint 非正时表示「每笔交易 1 个点」。
     */
    public static int pointCount(double amount, double dollarsPerPoint) {
        if (!Double.isFinite(amount) || amount <= 0) {
            return 0;
        }
        if (!Double.isFinite(dollarsPerPoint) || dollarsPerPoint <= 0) {
            return 1;
        }
        long raw = Math.round(amount / dollarsPerPoint);
        if (raw < 1) {
            raw = 1;
        }
        return (int) Math.min(raw, 100);
    }

    private static double[] finitePrices(List<KLineCore.Trade> trades) {
        double[] values = new double[trades == null ? 0 : trades.size()];
        int n = 0;
        if (trades != null) {
            for (KLineCore.Trade t : trades) {
                if (t != null && Double.isFinite(t.price)) {
                    values[n++] = t.price;
                }
            }
        }
        return Arrays.copyOf(values, n);
    }

    /** 档位标签，例如 $65–$70。 */
    public static String bucketLabel(double low, double width) {
        return money(low) + "–" + money(low + width);
    }

    /** 金额标签（整数美元），例如 $30,347。 */
    public static String money(double value) {
        return String.format(Locale.US, "$%,.0f", value);
    }

    /** 精确金额（两位小数），用于文字日志。 */
    public static String money2(double value) {
        return String.format(Locale.US, "$%,.2f", value);
    }

    private static void checkWidth(double width) {
        if (!Double.isFinite(width) || width <= 0) {
            throw new IllegalArgumentException("每档宽度必须为正数，当前为 " + width);
        }
    }
}
