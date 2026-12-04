package com.linhua.kline;

import com.linhua.io.Table;
import com.linhua.plot.Plot;
import com.linhua.plot.PlotUtil;
import ij.IJ;
import ij.gui.GenericDialog;
import ij.plugin.PlugIn;
import java.awt.Color;
import java.awt.Dimension;
import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.swing.JDialog;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.SwingConstants;
import javax.swing.SwingWorker;

/**
 * K 线 + 交易标记作图插件（菜单 Plugins>LinHua>Trade>K-Line Trades）。
 *
 * <p>读取 Excel 操作记录（日期/名称/单价/股数/金额），多数据源（东方财富 / Yahoo）抓取对应标的日 K，
 * 绘制蜡烛图 + 均线 + 买入点 B 标记，风格复用 plot/Plot.java，支持复原/缩放/平移/导出。
 * 抓取期间显示模态进度框，避免用户误以为卡死。</p>
 *
 * @author Hua Lin
 * @since 0.1.0
 */
public class KLineTrade_ implements PlugIn {

    private static final Color UP = new Color(0xD9, 0x3A, 0x3A);     // 阳线（A 股习惯红）
    private static final Color DOWN = new Color(0x1E, 0xA0, 0x5B);   // 阴线（绿）
    private static final Color MA5_COLOR = new Color(0xE6, 0x8A, 0x1A);
    private static final Color MA10_COLOR = new Color(0x3B, 0x7D, 0xC4);
    private static final Color MA20_COLOR = new Color(0x8E, 0x44, 0xAD);
    private static final Color MA60_COLOR = new Color(0x55, 0x55, 0x55);
    private static final Color BUY_BG = new Color(0xE8, 0x3A, 0x3A);
    private static final Color BUY_FG = Color.WHITE;

    private static String lastSymbol = "MSTR";
    private static String lastBeg = "20260801";
    private static String lastEnd = "20261130";
    private static boolean lastCacheOnly = false;

    @Override
    public void run(String arg) {
        File[] chosen = PlotUtil.chooseFiles("选择操作记录 Excel (xlsx)", "xlsx", "xlsm");
        if (chosen.length == 0) {
            return;
        }
        File excel = chosen[0];

        GenericDialog gd = new GenericDialog("K 线 + 交易标记");
        gd.addStringField("股票代码", lastSymbol);
        gd.addStringField("起始日期 (yyyyMMdd)", lastBeg);
        gd.addStringField("结束日期 (yyyyMMdd)", lastEnd);
        gd.addCheckbox("仅用缓存(断网)", lastCacheOnly);
        gd.showDialog();
        if (gd.wasCanceled()) {
            return;
        }
        String symbol = gd.getNextString().trim().toUpperCase();
        String beg = gd.getNextString().trim();
        String end = gd.getNextString().trim();
        boolean cacheOnly = gd.getNextBoolean();
        lastSymbol = symbol;
        lastBeg = beg;
        lastEnd = end;
        lastCacheOnly = cacheOnly;
        if (symbol.isEmpty() || beg.length() != 8 || end.length() != 8) {
            IJ.error("参数错误", "股票代码不能为空，日期须为 yyyyMMdd 8 位。");
            return;
        }

        // 抓取可能耗时数秒（含多源重试），显示模态进度框，避免用户以为卡死
        final JDialog progress = new JDialog();
        progress.setTitle("K 线数据抓取中");
        progress.setModal(true);
        JLabel msg = new JLabel("正在从多个数据源抓取 " + symbol + " 日 K 数据，请稍候…", SwingConstants.CENTER);
        msg.setPreferredSize(new Dimension(360, 60));
        progress.getContentPane().add(msg);
        progress.pack();
        progress.setLocationRelativeTo(null);
        progress.setDefaultCloseOperation(JDialog.DO_NOTHING_ON_CLOSE);

        IJ.showStatus("正在抓取 " + symbol + " 日 K 数据…");
        new SwingWorker<QuoteFetcher.Result, Void>() {
            @Override
            protected QuoteFetcher.Result doInBackground() throws Exception {
                return QuoteFetcher.fetch(symbol, beg, cacheOnly);
            }

            @Override
            protected void done() {
                progress.dispose();
                IJ.showStatus("");
                try {
                    QuoteFetcher.Result qr = get();
                    draw(excel, symbol, beg, end, qr);
                } catch (Exception e) {
                    Throwable cause = e.getCause() != null ? e.getCause() : e;
                    IJ.log("K线作图失败: " + cause.getMessage());
                    JOptionPane.showMessageDialog(null, String.valueOf(cause.getMessage()),
                            "K线作图失败", JOptionPane.ERROR_MESSAGE);
                }
            }
        }.execute();
        progress.setVisible(true);
    }

    private static void draw(File excel, String symbol, String beg, String end,
                             QuoteFetcher.Result qr) throws Exception {
        // 1. 解析操作记录
        Table table = Table.read(excel);
        List<KLineCore.Trade> trades = KLineCore.parseTrades(table.rows());
        if (trades.isEmpty()) {
            throw new Exception("操作记录中未解析到有效买入记录（需列：日期/名称/单价/股数/金额）。");
        }

        // 2. 解析已抓取的全量日 K（缓存与日期解耦），再按用户所选日期本地过滤
        List<KLineCore.Bar> allBars = KLineCore.parseKlines(java.util.Arrays.asList(qr.csv.split("\\R")));
        List<KLineCore.Bar> bars = KLineCore.filterBars(allBars, beg, end);
        if (bars.isEmpty()) {
            throw new Exception("所选日期范围内无日 K 数据（来源: " + qr.source
                    + "，全量 " + allBars.size() + " 根）。请检查日期范围或先联网更新缓存。");
        }

        // 3. 组装图形
        int n = bars.size();
        double[] x = new double[n];
        double[] open = new double[n], close = new double[n], high = new double[n], low = new double[n];
        for (int i = 0; i < n; i++) {
            KLineCore.Bar b = bars.get(i);
            x[i] = i;
            open[i] = b.open;
            close[i] = b.close;
            high[i] = b.high;
            low[i] = b.low;
        }

        // 横轴刻度参考雪球 COIN：每月开头一个刻度，首月/跨年 YYYY/MM，其余 MM
        KLineCore.MonthTicks mt = KLineCore.monthTicks(bars);
        Map<Double, String> tickLabels = new HashMap<>();
        for (int i = 0; i < mt.positions.length; i++) {
            tickLabels.put(mt.positions[i], mt.labels[i]);
        }

        Plot plot = new Plot(symbol, "Date", "USD");
        PlotUtil.applyStyle(plot, "Date", "USD", 0, 2, Plot.LEGEND_UPPER_LEFT, false, true, true);
        plot.setSaveName(KLineCore.stockName(table, excel) + "_kline-trade"); // 默认保存名：股票名称_图片名称
        plot.setDrawTitle(true);              // 标题显示股票名
        plot.setLeftMargin(92);               // 两位小数刻度 + 轴标题留足空间，避免重叠
        plot.setTopMargin(30);                // 标题字号与轴标题一致(18pt)，留足顶部空间
        plot.setXLim(-0.5, n - 0.5);          // X 轴边界落在两K线之间
        plot.setXTicks(mt.positions);         // 自定义刻度：每月开头
        plot.setXTickLabels(tickLabels);

        plot.addCandlestick(x, open, close, high, low, UP, DOWN, 0.6, null); // 不显示 K 线图例
        // 用完整历史（含前一年预热）算均线，使 MA 从第一根 K 线就有值，布满全图（COIN 效果）
        addMa(plot, allBars, bars, 5, MA5_COLOR);
        addMa(plot, allBars, bars, 10, MA10_COLOR);
        addMa(plot, allBars, bars, 20, MA20_COLOR);
        addMa(plot, allBars, bars, 60, MA60_COLOR);

        // 4. B 标记 + 校验诊断
        int matched = 0;
        for (KLineCore.Trade t : trades) {
            int idx = KLineCore.findBarIndex(bars, t.date);
            if (idx < 0) {
                IJ.log("【B标记跳过】" + t.date + " 无对应交易日 K 线（可能为非交易日）。");
                continue;
            }
            matched++;
            KLineCore.Bar b = bars.get(idx);
            if (t.price < b.low || t.price > b.high) {
                IJ.log("【价格越界】" + t.date + " 成交价 " + t.price
                        + " 不在 [" + b.low + ", " + b.high + "]，可能盘前盘后或数据源差异；仍标记。");
            }
            // B 标记：方块+倒三角，三角尖端精确指向成交价位置
            plot.addTradeMarker(x[idx], t.price, "B", BUY_BG, BUY_FG);
        }
        plot.setLegend(true);
        plot.setLegendFontSize(10f);
        plot.showPlot();
        IJ.log("K线作图完成: " + symbol + "，" + n + " 根日K，买入匹配 " + matched + "/" + trades.size()
                + "，来源 " + qr.source);
    }

    private static void addMa(Plot plot, List<KLineCore.Bar> allBars,
                              List<KLineCore.Bar> bars, int period, Color color) {
        KLineCore.MaResult ma = KLineCore.maWithWarmup(allBars, bars, period);
        if (ma.x.length == 0) {
            return;
        }
        plot.addLine(KLineCore.toDouble(ma.x), ma.y, color, "MA" + period, 1.8f);
    }
}
