package com.linhua.kline;

import com.linhua.io.Table;
import com.linhua.plot.Plot;
import com.linhua.plot.PlotUtil;
import ij.IJ;
import ij.gui.GenericDialog;
import ij.plugin.PlugIn;
import java.awt.Color;
import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 交易花费按价位分布作图（菜单 Plugins>LinHua>Trade>Price Bucket Spend）。
 *
 * <p>读取 Excel 操作记录（日期/名称/单价/股数/金额），按成交单价每 N 美元一档
 * 汇总「金额」，画成柱状图；空档保留，精确金额在 I/O 日志中给出。</p>
 *
 * @author Hua Lin
 * @since 0.1.0
 */
public class PriceBucketSpend_ implements PlugIn {

    private static final Color BAR_COLOR = new Color(0x3B, 0x7D, 0xC4);
    private static double lastWidth = 5.0;
    private static double lastDollarsPerPoint = 3000.0;

    @Override
    public void run(String arg) {
        File[] chosen = PlotUtil.chooseFiles("选择交易记录 Excel (xlsx)", "xlsx", "xlsm");
        if (chosen.length == 0) {
            return;
        }
        File excel = chosen[0];

        GenericDialog gd = new GenericDialog("价位花费分布");
        gd.addNumericField("每档宽度 (USD)", lastWidth, 2);
        gd.addNumericField("每点代表金额 (USD, 0=每笔1点)", lastDollarsPerPoint, 0);
        gd.showDialog();
        if (gd.wasCanceled()) {
            return;
        }
        double width = gd.getNextNumber();
        double dollarsPerPoint = gd.getNextNumber();
        if (!Double.isFinite(width) || width <= 0) {
            IJ.error("参数错误", "每档宽度必须是正数。");
            return;
        }
        lastWidth = width;
        if (!Double.isFinite(dollarsPerPoint)) {
            dollarsPerPoint = 0;
        }
        lastDollarsPerPoint = dollarsPerPoint;

        try {
            Table table = Table.read(excel);
            List<KLineCore.Trade> trades = KLineCore.parseTrades(table.rows());
            if (trades.isEmpty()) {
                IJ.error("未解析到有效交易记录", "需列：日期/股票名称/单价/股数/金额。");
                return;
            }
            PriceBucketCore.Result result = PriceBucketCore.aggregate(trades, width);
            show(table, excel, width, result);
            showBoxPlot(table, excel, trades, dollarsPerPoint);
            log(excel, width, result);
        } catch (Exception e) {
            IJ.log("价位分布作图失败: " + e.getMessage());
            IJ.error("价位分布作图失败", String.valueOf(e.getMessage()));
        }
    }

    private static void show(Table table, File excel, double width,
                             PriceBucketCore.Result result) {
        String xLabel = "Buy Price (USD/share)";
        String yLabel = "Spent (USD)";
        Plot plot = new Plot(stockName(table, excel), xLabel, yLabel);
        PlotUtil.applyStyle(plot, xLabel, yLabel, 0, 0,
                Plot.LEGEND_UPPER_RIGHT, false, false, true);
        plot.setDrawTitle(true);
        plot.setLegend(false);
        plot.setSaveName("price-bucket-spend");
        plot.setLeftMargin(95);
        plot.setTopMargin(30);

        PriceBucketCore.Bucket[] buckets = result.buckets;
        double first = buckets[0].low;
        double last = buckets[buckets.length - 1].high;
        double max = 0;
        for (PriceBucketCore.Bucket b : buckets) {
            if (b.spent > max) {
                max = b.spent;
            }
        }
        plot.setXLim(first, last);
        plot.setYLim(0.0, Math.max(max * 1.18, 1.0));

        int stride = Math.max(1, (int) Math.ceil(buckets.length / 12.0));
        List<Double> tickList = new ArrayList<>();
        Map<Double, String> labels = new HashMap<>();
        double barWidth = width * 0.72;
        for (int i = 0; i < buckets.length; i++) {
            PriceBucketCore.Bucket b = buckets[i];
            double center = b.low + width / 2;
            if (b.spent > 0) {
                plot.addRect(center - barWidth / 2, 0, barWidth, b.spent, BAR_COLOR);
            }
            if (i % stride == 0) {
                tickList.add(b.low);
                labels.put(b.low, tickLabel(b.low));
            }
        }
        tickList.add(last);
        double[] ticks = new double[tickList.size()];
        for (int i = 0; i < tickList.size(); i++) {
            ticks[i] = tickList.get(i);
        }
        plot.setXTicks(ticks);
        plot.setXTickLabels(labels);
        plot.setXEndLabel(tickLabel(last));
        plot.showPlot();
    }

    private static void showBoxPlot(Table table, File excel, List<KLineCore.Trade> trades,
                                    double dollarsPerPoint) {
        PriceBucketCore.BoxSummary s = PriceBucketCore.boxSummary(trades);
        if (Double.isNaN(s.median)) {
            return;
        }
        String xLabel = "All Trades";
        String yLabel = "Buy Price (USD/share)";
        Plot plot = new Plot(stockName(table, excel), xLabel, yLabel);
        PlotUtil.applyStyle(plot, xLabel, yLabel, 0, 0,
                Plot.LEGEND_UPPER_RIGHT, false, false, true);
        plot.setDrawTitle(true);
        plot.setLegend(false);
        plot.setSaveName("price-box-plot");
        plot.setLeftMargin(95);
        plot.setTopMargin(30);
        plot.setXLim(0.0, 1.6);

        double yMin = s.lowerWhisker;
        double yMax = s.upperWhisker;
        for (double v : s.outliers) {
            yMin = Math.min(yMin, v);
            yMax = Math.max(yMax, v);
        }
        double span = Math.max(yMax - yMin, 1.0);
        double pad = span * 0.12;
        double plotMin = Math.max(0, yMin - pad);
        double plotMax = yMax + pad;
        plot.setYLim(plotMin, plotMax);

        double bandwidth = PriceBucketCore.suggestBandwidth(trades);
        if (!Double.isFinite(bandwidth) || bandwidth <= 0) {
            bandwidth = Math.max(span * 0.1, 0.01);
        }
        int gridN = 240;
        double[] grid = new double[gridN];
        for (int i = 0; i < gridN; i++) {
            grid[i] = plotMin + (plotMax - plotMin) * i / (gridN - 1);
        }
        double[] density = PriceBucketCore.density(trades, grid, bandwidth);
        double maxDensity = 0;
        for (double d : density) {
            if (d > maxDensity) {
                maxDensity = d;
            }
        }
        if (maxDensity > 0) {
            double[] dx = new double[gridN + 2];
            double[] dy = new double[gridN + 2];
            dx[0] = 0.75;
            dy[0] = plotMin;
            for (int i = 0; i < gridN; i++) {
                dx[i + 1] = 0.75 - 0.65 * density[i] / maxDensity;
                dy[i + 1] = grid[i];
            }
            dx[gridN + 1] = 0.75;
            dy[gridN + 1] = plotMax;
            plot.addLine(dx, dy, BAR_COLOR, null, 1.2f);
        }

        List<Double> scatterX = new ArrayList<>();
        List<Double> scatterY = new ArrayList<>();
        for (int i = 0; i < trades.size(); i++) {
            KLineCore.Trade t = trades.get(i);
            if (t == null || !Double.isFinite(t.price)) {
                continue;
            }
            int count = PriceBucketCore.pointCount(t.amount, dollarsPerPoint);
            if (count == 0) {
                continue;
            }
            double d = PriceBucketCore.density(trades, new double[]{t.price}, bandwidth)[0];
            double width = maxDensity > 0 ? Math.min(0.65, 0.65 * d / maxDensity) : 0;
            for (int j = 0; j < count; j++) {
                double frac = (((i * 17 + j * 37) % 101) + 1) / 102.0;
                scatterX.add(0.75 - width * frac);
                scatterY.add(t.price);
            }
        }
        if (!scatterX.isEmpty()) {
            double[] xs = new double[scatterX.size()];
            double[] ys = new double[scatterY.size()];
            for (int i = 0; i < xs.length; i++) {
                xs[i] = scatterX.get(i);
                ys[i] = scatterY.get(i);
            }
            plot.addScatter(xs, ys, BAR_COLOR, null,
                    Plot.MARKER_CIRCLE, false, 3f, 0.8f);
        }

        plot.addLine(new double[]{0.75, 1.25, 1.25, 0.75, 0.75},
                new double[]{s.q1, s.q1, s.q3, s.q3, s.q1}, BAR_COLOR, null, 1.5f);
        plot.addLine(new double[]{0.75, 1.25}, new double[]{s.median, s.median},
                BAR_COLOR, null, 2.5f);
        plot.addScatter(new double[]{1}, new double[]{s.avgCost}, BAR_COLOR, null,
                Plot.MARKER_DIAMOND, false, 5f, 1f);
        plot.addTextLabel(1.0, s.avgCost, "avg cost " + PriceBucketCore.money2(s.avgCost),
                new Color(255, 255, 255, 230), BAR_COLOR, 0, -18);
        plot.addLine(new double[]{1, 1}, new double[]{s.lowerWhisker, s.q1},
                BAR_COLOR, null, 1.5f);
        plot.addLine(new double[]{1, 1}, new double[]{s.q3, s.upperWhisker},
                BAR_COLOR, null, 1.5f);
        plot.addLine(new double[]{0.88, 1.12}, new double[]{s.lowerWhisker, s.lowerWhisker},
                BAR_COLOR, null, 1.5f);
        plot.addLine(new double[]{0.88, 1.12}, new double[]{s.upperWhisker, s.upperWhisker},
                BAR_COLOR, null, 1.5f);

        if (s.outliers.length > 0) {
            double[] ox = new double[s.outliers.length];
            double[] oy = new double[s.outliers.length];
            for (int i = 0; i < s.outliers.length; i++) {
                ox[i] = 1 + (i - (s.outliers.length - 1) / 2.0) * 0.05;
                oy[i] = s.outliers[i];
            }
            plot.addScatter(ox, oy, BAR_COLOR, null,
                    Plot.MARKER_CIRCLE, true, 5f, 1f);
        }

        plot.setXTicks(new double[]{1});
        Map<Double, String> labels = new HashMap<>();
        labels.put(1.0, "Prices");
        plot.setXTickLabels(labels);
        plot.showPlot();

        IJ.log("价格箱状图: min=" + PriceBucketCore.money2(s.min)
                + ", Q1=" + PriceBucketCore.money2(s.q1)
                + ", median=" + PriceBucketCore.money2(s.median)
                + ", avgCost=" + PriceBucketCore.money2(s.avgCost)
                + ", Q3=" + PriceBucketCore.money2(s.q3)
                + ", max=" + PriceBucketCore.money2(s.max)
                + ", outliers=" + s.outliers.length
                + ", dots=" + scatterX.size()
                + ", per-dot=" + (dollarsPerPoint > 0 ? PriceBucketCore.money(dollarsPerPoint) : "1 trade"));
    }

    private static String stockName(Table table, File excel) {
        for (int r = 1; r < table.rowCount(); r++) {
            String name = table.cell(r, 1).trim();
            if (!name.isEmpty()) {
                return name;
            }
        }
        String name = excel.getName();
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static String tickLabel(double value) {
        if (Math.abs(value - Math.rint(value)) < 1e-9) {
            return String.format(Locale.US, "%.0f", value);
        }
        return String.format(Locale.US, "%.2f", value);
    }

    private static void log(File excel, double width, PriceBucketCore.Result result) {
        IJ.log("价位花费分布: " + excel.getName() + "，每档 " + PriceBucketCore.money(width)
                + "，共 " + result.trades + " 笔，总花费 " + PriceBucketCore.money2(result.totalSpent));
        for (PriceBucketCore.Bucket b : result.buckets) {
            if (b.spent > 0) {
                IJ.log("  " + PriceBucketCore.bucketLabel(b.low, width) + ": "
                        + PriceBucketCore.money2(b.spent) + " (" + b.trades + " 笔, "
                        + PriceBucketCore.money2(b.shares) + " 股)");
            }
        }
    }
}
