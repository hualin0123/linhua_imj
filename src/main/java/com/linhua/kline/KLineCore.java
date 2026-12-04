package com.linhua.kline;

import com.linhua.io.Table;
import java.io.File;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * K 线图插件的纯逻辑核心：Excel 日期序列号换算、操作记录解析、日K数据解析、均线计算与日期匹配。
 *
 * <p>本类不依赖任何 UI / 网络 / 第三方库，所有方法为纯函数，便于合成数据单测（见 KLineCoreTest）。
 * 渲染与网络抓取分别放在 KLineTrade_ 与 QuoteFetcher 中。</p>
 *
 * @author Hua Lin
 * @since 0.1.0
 */
public final class KLineCore {

    private KLineCore() {
    }

    /** Excel（1900 日期系统）序列号基准：serial 1 = 1900-01-01，因 Lotus 闰年 bug 实际基准为 1899-12-30。 */
    private static final LocalDate EXCEL_EPOCH = LocalDate.of(1899, 12, 30);

    /** 一根日K线。字段顺序依照东方财富 fields2=f51..f56：日期,开盘,收盘,最高,最低,成交量。 */
    public static final class Bar {
        public final String date;   // yyyy-MM-dd
        public final double open;
        public final double close;
        public final double high;
        public final double low;
        public final long volume;

        public Bar(String date, double open, double close, double high, double low, long volume) {
            this.date = date;
            this.open = open;
            this.close = close;
            this.high = high;
            this.low = low;
            this.volume = volume;
        }
    }

    /** 一笔买入操作。 */
    public static final class Trade {
        public final String date;   // yyyy-MM-dd
        public final double price;
        public final double shares;
        public final double amount;

        public Trade(String date, double price, double shares, double amount) {
            this.date = date;
            this.price = price;
            this.shares = shares;
            this.amount = amount;
        }
    }

    /** 均线结果：x 与 y 等长，仅包含有效区间（前 period-1 个点不产生值，故不返回 NaN）。 */
    public static final class MaResult {
        public final int[] x;
        public final double[] y;

        public MaResult(int[] x, double[] y) {
            this.x = x;
            this.y = y;
        }
    }

    /** 将 Excel 日期序列号（文本或数值）转成 yyyy-MM-dd；非法输入返回 null。 */
    public static String excelSerialToIso(String cell) {
        if (cell == null) {
            return null;
        }
        String s = cell.trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            double serial = Double.parseDouble(s);
            if (serial < 1 || serial > 3000000 || Double.isNaN(serial)) {
                return null;
            }
            return EXCEL_EPOCH.plusDays((long) Math.floor(serial)).toString();
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * 从二维表格解析买入记录（已知列顺序：日期/名称/单价/股数/金额）。
     * 跳过表头、空行与日期解析失败的行；金额列仅作校验参考，不参与计算。
     */
    public static List<Trade> parseTrades(List<List<String>> rows) {
        List<Trade> out = new ArrayList<>();
        if (rows == null || rows.size() < 2) {
            return out;
        }
        for (int r = 1; r < rows.size(); r++) {
            List<String> row = rows.get(r);
            if (row == null || row.isEmpty()) {
                continue;
            }
            String c0 = cell(row, 0);
            if (c0.isEmpty()) {
                continue; // 空行
            }
            String date = excelSerialToIso(c0);
            if (date == null) {
                continue; // 表头或无法解析
            }
            double price = parseNum(cell(row, 2));
            double shares = parseNum(cell(row, 3));
            if (Double.isNaN(price) || Double.isNaN(shares) || shares == 0) {
                continue;
            }
            double amount = parseNum(cell(row, 4));
            if (Double.isNaN(amount)) {
                amount = price * shares;
            }
            out.add(new Trade(date, price, shares, amount));
        }
        return out;
    }

    /** 从表格「股票名称」列取标的名；缺失时退回 Excel 文件名（去扩展名）。 */
    public static String stockName(Table table, File excel) {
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

    /**
     * 从东方财富 JSON 响应中提取 klines 字符串数组（不依赖 JSON 库，仅做字符串切分）。
     * 形如 {@code "klines":["2026-08-21,119.685,...","..."]}。
     */
    public static List<String> extractKlineLines(String json) {
        List<String> out = new ArrayList<>();
        if (json == null) {
            return out;
        }
        int key = json.indexOf("\"klines\"");
        if (key < 0) {
            return out;
        }
        int lb = json.indexOf('[', key);
        int rb = json.indexOf(']', lb < 0 ? key : lb);
        if (lb < 0 || rb < 0 || rb <= lb) {
            return out;
        }
        String body = json.substring(lb + 1, rb);
        // 每条 K 线是一个带引号的字符串，内部含逗号：按引号对逐条提取，不能整体按逗号切分。
        int i = 0;
        while (i < body.length()) {
            int q1 = body.indexOf('"', i);
            if (q1 < 0) {
                break;
            }
            int q2 = body.indexOf('"', q1 + 1);
            if (q2 < 0) {
                break;
            }
            String line = body.substring(q1 + 1, q2).trim();
            if (!line.isEmpty()) {
                out.add(line);
            }
            i = q2 + 1;
        }
        return out;
    }

    /** 解析单行 K 线文本：日期,开盘,收盘,最高,最低,成交量（东方财富 f51..f56 顺序）。非法行返回 null。 */
    public static Bar parseKlineLine(String line) {
        if (line == null) {
            return null;
        }
        String[] f = line.trim().split(",");
        if (f.length < 6) {
            return null;
        }
        try {
            String date = f[0].trim();
            double open = Double.parseDouble(f[1].trim());
            double close = Double.parseDouble(f[2].trim());
            double high = Double.parseDouble(f[3].trim());
            double low = Double.parseDouble(f[4].trim());
            long volume = Long.parseLong(f[5].trim());
            if (date.isEmpty() || Double.isNaN(open) || Double.isNaN(close)
                    || Double.isNaN(high) || Double.isNaN(low) || high < low) {
                return null;
            }
            return new Bar(date, open, close, high, low, volume);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** 解析多行 K 线文本，跳过非法行。 */
    public static List<Bar> parseKlines(List<String> lines) {
        List<Bar> out = new ArrayList<>();
        if (lines == null) {
            return out;
        }
        for (String line : lines) {
            Bar b = parseKlineLine(line);
            if (b != null) {
                out.add(b);
            }
        }
        return out;
    }

    /**
     * 在完整历史（含预热数据）上计算均线，再截取与显示窗口 bars 对应的 MA 值。
     * 这样窗口中第一根 K 线也有 MA 值（均值用了窗口之前的真实历史），
     * 对应雪球/COIN 等行情软件"均线布满全图"的效果。
     *
     * @param allBars 完整历史（含显示窗口之前的预热数据，按日期升序）
     * @param bars    当前显示窗口（allBars 的连续子段）
     * @param period  均线周期
     * @return x 为显示窗口内的 0..n-1 索引，y 为对应 MA 值；预热不足时相应点不返回
     */
    public static MaResult maWithWarmup(List<Bar> allBars, List<Bar> bars, int period) {
        if (allBars == null || bars == null || bars.isEmpty() || period < 1) {
            return new MaResult(new int[0], new double[0]);
        }
        double[] allCloses = closes(allBars);
        MaResult full = movingAverage(allCloses, period);
        // 建立 日期 -> 全序列索引 的映射
        Map<String, Integer> idxByDate = new HashMap<>();
        for (int i = 0; i < allBars.size(); i++) {
            idxByDate.put(allBars.get(i).date, i);
        }
        // full.x 是全序列中有效的索引；转成 显示索引 -> MA 值
        Map<Integer, Double> maByFullIdx = new HashMap<>();
        for (int i = 0; i < full.x.length; i++) {
            maByFullIdx.put(full.x[i], full.y[i]);
        }
        List<Integer> xx = new ArrayList<>();
        List<Double> yy = new ArrayList<>();
        for (int i = 0; i < bars.size(); i++) {
            Integer fullIdx = idxByDate.get(bars.get(i).date);
            Double v = fullIdx == null ? null : maByFullIdx.get(fullIdx);
            if (v != null) {
                xx.add(i);
                yy.add(v);
            }
        }
        int[] x = new int[xx.size()];
        double[] y = new double[yy.size()];
        for (int i = 0; i < x.length; i++) {
            x[i] = xx.get(i);
            y[i] = yy.get(i);
        }
        return new MaResult(x, y);
    }

    /**
     * 计算简单移动平均（SMA）。对每个位置 i，取 [i-period+1, i] 窗口内的有效值求均值；
     * 窗口内含 NaN 或有效值不足 period 时该点不输出（对应 Plot 遇 NaN 断线）。
     * 返回值已压缩为有效点序列，x 为原始索引。
     */
    public static MaResult movingAverage(double[] values, int period) {
        if (values == null || period < 1 || values.length < period) {
            return new MaResult(new int[0], new double[0]);
        }
        List<Integer> xx = new ArrayList<>();
        List<Double> yy = new ArrayList<>();
        for (int i = period - 1; i < values.length; i++) {
            double sum = 0;
            boolean valid = true;
            for (int j = i - period + 1; j <= i; j++) {
                if (Double.isNaN(values[j])) {
                    valid = false;
                    break;
                }
                sum += values[j];
            }
            if (valid) {
                xx.add(i);
                yy.add(sum / period);
            }
        }
        int[] x = new int[xx.size()];
        double[] y = new double[yy.size()];
        for (int i = 0; i < x.length; i++) {
            x[i] = xx.get(i);
            y[i] = yy.get(i);
        }
        return new MaResult(x, y);
    }

    /** 在 K 线数组中按日期查找索引；未找到返回 -1。 */
    public static int findBarIndex(List<Bar> bars, String date) {
        if (bars == null || date == null) {
            return -1;
        }
        for (int i = 0; i < bars.size(); i++) {
            if (date.equals(bars.get(i).date)) {
                return i;
            }
        }
        return -1;
    }

    /**
     * 解析 Yahoo Finance v8 chart JSON 为 K 线列表（纯字符串解析，不依赖 JSON 库）。
     * 结构：chart.result[0].timestamp[] 与 .indicators.quote[0].{open,high,low,close,volume}[]。
     * 任一数组缺失/长度不符时返回已解析的前缀；null 值按无效跳过该根。
     */
    public static List<Bar> parseYahooChart(String json) {
        List<Bar> out = new ArrayList<>();
        if (json == null) {
            return out;
        }
        int resultIdx = json.indexOf("\"result\"");
        int quoteIdx = json.indexOf("\"quote\"");
        if (resultIdx < 0 || quoteIdx < 0) {
            return out;
        }
        // timestamp 在 result 段、quote 之前
        double[] ts = extractNumberArray(json.substring(resultIdx, quoteIdx), "timestamp");
        String qs = json.substring(quoteIdx);
        double[] op = extractNumberArray(qs, "open");
        double[] hi = extractNumberArray(qs, "high");
        double[] lo = extractNumberArray(qs, "low");
        double[] cl = extractNumberArray(qs, "close");
        double[] vol = extractNumberArray(qs, "volume");
        int n = Math.min(ts.length, Math.min(op.length, Math.min(hi.length,
                Math.min(lo.length, Math.min(cl.length, vol.length)))));
        for (int i = 0; i < n; i++) {
            if (Double.isNaN(op[i]) || Double.isNaN(hi[i]) || Double.isNaN(lo[i])
                    || Double.isNaN(cl[i]) || hi[i] < lo[i] || ts[i] <= 0) {
                continue;
            }
            String date = java.time.Instant.ofEpochSecond((long) ts[i])
                    .atZone(java.time.ZoneOffset.UTC).toLocalDate().toString();
            out.add(new Bar(date, op[i], cl[i], hi[i], lo[i], (long) vol[i]));
        }
        return out;
    }

    /** 从 JSON 文本中提取 key 对应的数字数组（元素可为 null → NaN）。仅支持一层数字数组。 */
    private static double[] extractNumberArray(String text, String key) {
        String k = "\"" + key + "\"";
        int p = text.indexOf(k);
        if (p < 0) {
            return new double[0];
        }
        int lb = text.indexOf('[', p + k.length());
        int rb = lb < 0 ? -1 : text.indexOf(']', lb);
        if (lb < 0 || rb < 0) {
            return new double[0];
        }
        String body = text.substring(lb + 1, rb);
        String[] parts = body.split(",");
        double[] out = new double[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String s = parts[i].trim();
            if (s.isEmpty() || "null".equals(s)) {
                out[i] = Double.NaN;
            } else {
                try {
                    out[i] = Double.parseDouble(s);
                } catch (NumberFormatException e) {
                    out[i] = Double.NaN;
                }
            }
        }
        return out;
    }

    /**
     * 按 yyyyMMdd 范围过滤 K 线（含边界）。beg/end 为 null 或空表示该侧不限。
     * 用于从全量缓存中截取用户所选日期范围。
     */
    public static List<Bar> filterBars(List<Bar> bars, String beg, String end) {
        List<Bar> out = new ArrayList<>();
        if (bars == null) {
            return out;
        }
        String lo = (beg == null || beg.trim().isEmpty()) ? "" : toIso(beg);
        String hi = (end == null || end.trim().isEmpty()) ? "" : toIso(end);
        for (Bar b : bars) {
            if (!lo.isEmpty() && b.date.compareTo(lo) < 0) {
                continue;
            }
            if (!hi.isEmpty() && b.date.compareTo(hi) > 0) {
                continue;
            }
            out.add(b);
        }
        return out;
    }

    /** 月份刻度：位置（K线索引）与标签。跨年或首月用 YYYY/MM，其余用 MM。 */
    public static final class MonthTicks {
        public final double[] positions;
        public final String[] labels;

        public MonthTicks(double[] positions, String[] labels) {
            this.positions = positions;
            this.labels = labels;
        }
    }

    /**
     * 计算每月开头的 K 线索引与标签（参考雪球 COIN 图横轴样式）：
     * 每个自然月的第一个交易日放一个刻度；首月与跨年（1 月）标签为 YYYY/MM，其余为 MM。
     */
    public static MonthTicks monthTicks(List<Bar> bars) {
        List<Double> pos = new ArrayList<>();
        List<String> lab = new ArrayList<>();
        if (bars == null || bars.isEmpty()) {
            return new MonthTicks(new double[0], new String[0]);
        }
        String prevKey = "";
        for (int i = 0; i < bars.size(); i++) {
            String d = bars.get(i).date; // yyyy-MM-dd
            if (d.length() < 7) {
                continue;
            }
            String ym = d.substring(0, 7);       // yyyy-MM
            if (ym.equals(prevKey)) {
                continue;
            }
            prevKey = ym;
            String year = ym.substring(0, 4);
            String month = ym.substring(5, 7);
            boolean first = pos.isEmpty();
            boolean january = "01".equals(month);
            String label = (first || january) ? year + "/" + month : month;
            pos.add((double) i);
            lab.add(label);
        }
        double[] p = new double[pos.size()];
        String[] l = new String[lab.size()];
        for (int i = 0; i < p.length; i++) {
            p[i] = pos.get(i);
            l[i] = lab.get(i);
        }
        return new MonthTicks(p, l);
    }

    /** yyyyMMdd → yyyy-MM-dd；非法输入返回空串。 */
    private static String toIso(String ymd) {
        if (ymd == null || ymd.length() != 8) {
            return "";
        }
        return ymd.substring(0, 4) + "-" + ymd.substring(4, 6) + "-" + ymd.substring(6, 8);
    }

    /** 将 x 索引数组转成 double[]（Plot.addLine / addScatter 需要）。 */
    public static double[] toDouble(int[] a) {
        double[] out = new double[a.length];
        for (int i = 0; i < a.length; i++) {
            out[i] = a[i];
        }
        return out;
    }

    /** 从 K 线数组抽取收盘价序列。 */
    public static double[] closes(List<Bar> bars) {
        double[] c = new double[bars.size()];
        for (int i = 0; i < bars.size(); i++) {
            c[i] = bars.get(i).close;
        }
        return c;
    }

    private static String cell(List<String> row, int i) {
        return i < row.size() && row.get(i) != null ? row.get(i).trim() : "";
    }

    private static double parseNum(String s) {
        if (s == null || s.trim().isEmpty()) {
            return Double.NaN;
        }
        try {
            return Double.parseDouble(s.trim());
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }
}
