package com.linhua.plot;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Beam Pointing 的共用数据核心：CSV 解析 + 数据载体。
 * 单文件入口（BeamPointing_）与多文件对比入口（BeamPointingCompare_）共用，避免重复解析逻辑。
 */
public final class BeamPointingCore {

    /** 单个采样点。 */
    public static class Sample {
        double t;  // 距首个采样的秒数（相对时间）
        double x;  // 偏移X / μm
        double y;  // 偏移Y / μm
        double r;  // 偏移(合成) / μm
    }

    /** 汇总统计的一行（按轴）。 */
    public static class Stats {
        String axis;
        double max, mean, range, std, rms, pointing, position;
    }

    /** 一次测量解析后的结果。 */
    public static class Data {
        final List<Sample> samples;
        final List<Stats> stats;
        final double rms;
        /** 首个采样点的绝对时间（含日期的秒，与 {@code Sample.t} 同一坐标；{@code Sample.t} 是相对它的偏移）。 */
        final double absStart;
        Data(List<Sample> samples, List<Stats> stats, double rms, double absStart) {
            this.samples = samples;
            this.stats = stats;
            this.rms = rms;
            this.absStart = absStart;
        }
    }

    private BeamPointingCore() { }

    /** 解析一个 Beam Pointing CSV，返回采样点、汇总统计与计算得到的 RMS 偏移。 */
    public static Data load(String path) throws Exception {
        List<Sample> samples = new ArrayList<>();
        List<Stats> stats = new ArrayList<>();
        double t0 = Double.NaN;
        double sumR2 = 0.0;

        try (BufferedReader br = Files.newBufferedReader(Paths.get(path), StandardCharsets.UTF_8)) {
        String line;
        boolean firstLine = true;
        while ((line = br.readLine()) != null) {
            if (firstLine) {
                line = stripBom(line);
                firstLine = false;
            }
            line = line.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("\"")) {
                try {
                    Sample s = parseSample(line);
                    if (Double.isNaN(t0)) {
                        t0 = s.t;
                    }
                    s.t -= t0;
                    sumR2 += s.r * s.r;
                    samples.add(s);
                } catch (Exception ex) {
                    IJlog("跳过无法解析的数据行: " + line);
                }
                continue;
            }
            String[] p = line.split(",");
            if (p.length >= 8) {
                try {
                    Stats s = new Stats();
                    s.axis = p[0].trim();
                    s.max = Double.parseDouble(p[1].trim());
                    s.mean = Double.parseDouble(p[2].trim());
                    s.range = Double.parseDouble(p[3].trim());
                    s.std = Double.parseDouble(p[4].trim());
                    s.rms = Double.parseDouble(p[5].trim());
                    s.pointing = Double.parseDouble(p[6].trim());
                    s.position = Double.parseDouble(p[7].trim());
                    stats.add(s);
                } catch (NumberFormatException ignored) {
                    // 不是汇总统计行，忽略
                }
            }
        }
        }

        if (samples.isEmpty()) {
            throw new Exception("未从文件中解析到任何采样数据。");
        }
        double rms = Math.sqrt(sumR2 / samples.size());
        return new Data(samples, stats, rms, t0);
    }

    /**
     * 读取新 CCD 的 x.csv / y.csv 分开导出格式。
     * 表头为 {@code Date,时间,质心X轴坐标 μm} / {@code Date,时间,质心Y轴坐标 μm}；
     * 两文件按时间戳逐行配对。X/Y 各减自身质心得到相对偏移，时间以本次测量首帧为 0 秒，
     * 因此不同时刻、不同激光器的多次测量可直接叠加在同一相对时间轴上比较。
     */
    public static Data loadXY(String xPath, String yPath) throws Exception {
        List<String> lx = readUtf8Lines(xPath);
        List<String> ly = readUtf8Lines(yPath);
        if (lx.isEmpty() || ly.isEmpty()) {
            throw new Exception("CSV 文件为空。");
        }
        String hx = lx.get(0), hy = ly.get(0);
        if (!hx.contains("质心X轴坐标") || !hy.contains("质心Y轴坐标")) {
            throw new Exception("不是 x/y 分开导出的 CSV：表头应为 Date,时间,质心X轴坐标 μm / 质心Y轴坐标 μm。");
        }
        List<XyRow> rowsX = parseXyColumn(lx, "X");
        List<XyRow> rowsY = parseXyColumn(ly, "Y");
        int n = rowsX.size();
        if (n != rowsY.size()) {
            throw new Exception("x.csv 与 y.csv 数据行数不一致: " + n + " vs " + rowsY.size());
        }
        if (n == 0) {
            throw new Exception("CSV 中没有采样数据。");
        }
        double sx = 0, sy = 0;
        for (int i = 0; i < n; i++) {
            if (rowsX.get(i).absMs != rowsY.get(i).absMs) {
                throw new Exception("第 " + (i + 2) + " 行时间戳不一致: x=" + rowsX.get(i).stamp
                        + ", y=" + rowsY.get(i).stamp);
            }
            sx += rowsX.get(i).value;
            sy += rowsY.get(i).value;
        }
        double mx = sx / n, my = sy / n;
        long t0Ms = rowsX.get(0).absMs;
        List<Sample> samples = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            Sample s = new Sample();
            s.x = rowsX.get(i).value - mx;
            s.y = rowsY.get(i).value - my;
            s.r = Math.hypot(s.x, s.y);
            s.t = (rowsX.get(i).absMs - t0Ms) / 1000.0;
            samples.add(s);
        }
        return new Data(samples, new ArrayList<Stats>(), centroidRmsUm(samples), t0Ms / 1000.0);
    }

    /** x/y CSV 的一行：绝对毫秒（整数，避免浮点相减误差）、质心坐标、原始时间戳（用于报错）。 */
    private static class XyRow {
        long absMs;
        double value;
        String stamp;
    }

    /** 解析 x.csv 或 y.csv 的数据行（第 1 行为表头，已校验）。 */
    private static List<XyRow> parseXyColumn(List<String> lines, String axis) throws Exception {
        List<XyRow> rows = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) {
            String line = lines.get(i).trim();
            if (line.isEmpty()) {
                continue;
            }
            String[] p = line.split(",", -1);
            boolean placeholder = true;
            for (String s : p) {
                if (!s.trim().isEmpty()) {
                    placeholder = false;
                    break;
                }
            }
            if (placeholder) {
                continue; // 兜底：跳过 ,, 之类的空占位行（规范化阶段也会删尾部）
            }
            if (p.length < 3) {
                throw new Exception("第 " + (i + 1) + " 行数据列不足（应为 Date,时间,质心" + axis + "轴坐标 μm）。");
            }
            String date = p[0].trim();
            String time = p[1].trim();
            if (time.startsWith("'")) {
                time = time.substring(1).trim(); // Excel 文本标记，规范化写入时加上，解析时忽略
            }
            String stamp = date + "," + time;
            String[] d = date.split("[/\\-]");
            String[] hms = time.split(":");
            if (d.length < 3 || hms.length < 3) {
                throw new Exception("第 " + (i + 1) + " 行时间格式不符: " + stamp + "（应为 yyyy/MM/dd,HH:mm:ss.SSS）");
            }
            int Y = Integer.parseInt(d[0]), M = Integer.parseInt(d[1]), D = Integer.parseInt(d[2]);
            int hh = Integer.parseInt(hms[0]), mm = Integer.parseInt(hms[1]);
            String sec = hms[2];
            int dot = sec.indexOf('.');
            long ss = Long.parseLong(dot < 0 ? sec : sec.substring(0, dot));
            long fracMs = 0;
            if (dot >= 0) {
                String frac = sec.substring(dot + 1);
                if (frac.length() > 3) {
                    frac = frac.substring(0, 3);
                }
                while (frac.length() < 3) {
                    frac += "0";
                }
                fracMs = Long.parseLong(frac);
            }
            XyRow r = new XyRow();
            r.absMs = ymdToDays(Y, M, D) * 86400000L
                    + hh * 3600000L + mm * 60000L + ss * 1000L + fracMs;
            r.value = Double.parseDouble(p[2].trim());
            r.stamp = stamp;
            rows.add(r);
        }
        return rows;
    }

    /** 按 UTF-8 读取所有行，并去掉首行可能存在的 BOM。 */
    private static List<String> readUtf8Lines(String path) throws IOException {
        List<String> lines = new ArrayList<>(Files.readAllLines(Paths.get(path), StandardCharsets.UTF_8));
        if (!lines.isEmpty()) {
            lines.set(0, stripBom(lines.get(0)));
        }
        return lines;
    }

    private static String stripBom(String s) {
        return s.startsWith("\uFEFF") ? s.substring(1) : s;
    }

    // ---------------------------------------------------------------------
    // CSV 编码检查 / 修复（仅 X/Y 分文件插件在画图前调用）
    // ---------------------------------------------------------------------

    private static final byte[] UTF8_BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final Charset GB18030 = Charset.forName("GB18030");

    /**
     * 画图前规范化 x/y CSV：① UTF-8 带 BOM（修 Excel 中文乱码）；
     * ② 时间列加前导 {@code '} 让 Excel 显示完整 HH:MM:SS.mmm；③ 删除尾部空 / {@code ,,} 占位行
     * （Excel 删尾部数据常留下，解析端也会兜底跳过）。
     * 只有首行确认是 x/y 表头时才改文件；返回 {@code null} 表示无需改动，否则返回修复说明。
     * 无法识别的编码抛异常，调用方只记录、绝不覆盖原文件。
     */
    public static String normalizeXyCsv(File file) throws Exception {
        byte[] raw = Files.readAllBytes(file.toPath());
        if (raw.length == 0) {
            return null;
        }
        boolean hasBom = raw.length >= 3 && (raw[0] & 0xFF) == 0xEF
                && (raw[1] & 0xFF) == 0xBB && (raw[2] & 0xFF) == 0xBF;
        byte[] body = hasBom ? Arrays.copyOfRange(raw, 3, raw.length) : raw;

        String text;
        boolean converted = false;
        try {
            text = decodeStrict(body, StandardCharsets.UTF_8);
        } catch (CharacterCodingException ex) {
            String gbk;
            try {
                gbk = decodeStrict(body, GB18030);
            } catch (CharacterCodingException ex2) {
                throw new Exception("UTF-8 与 GB18030 均无法解码，未修改文件");
            }
            if (!isXyHeader(gbk)) {
                throw new Exception("无法识别的编码/表头，未修改文件");
            }
            text = gbk;
            converted = true;
        }

        if (!isXyHeader(text)) {
            // 其余情况（如 ?? / U+FFFD 等已丢失信息的乱码）不猜测、不覆盖
            return null;
        }
        String marked = markTimeAsText(text);
        boolean timeMarked = !marked.equals(text);
        String cleaned = stripTrailingEmptyRows(marked);
        boolean trimmed = !cleaned.equals(marked);
        if (!hasBom || converted || timeMarked || trimmed) {
            writeBomUtf8(file, cleaned);
            List<String> reasons = new ArrayList<>();
            if (converted) {
                reasons.add("GB18030 → UTF-8，中文表头已恢复");
            }
            if (!hasBom) {
                reasons.add("补加 UTF-8 BOM");
            }
            if (timeMarked) {
                reasons.add("时间列加 ' 文本标记（Excel 显示完整 HH:MM:SS.mmm）");
            }
            if (trimmed) {
                reasons.add("删除尾部空占位行");
            }
            return String.join("；", reasons);
        }
        return null;
    }

    /** 给数据行的时间字段加前导单引号；已是文本标记或格式不符的行不动。 */
    private static String markTimeAsText(String text) {
        String nl = text.contains("\r\n") ? "\r\n" : "\n";
        String[] lines = text.split("\\r?\\n", -1);
        boolean any = false;
        for (int i = 1; i < lines.length; i++) {
            String[] p = lines[i].split(",", -1);
            if (p.length < 2 || p[1].trim().startsWith("'")) {
                continue;
            }
            if (!p[1].trim().matches("\\d{1,2}:\\d{2}:\\d{2}(\\.\\d+)?")) {
                continue;
            }
            p[1] = "'" + p[1];
            lines[i] = String.join(",", p);
            any = true;
        }
        return any ? String.join(nl, lines) : text;
    }

    /** 删除末尾的空行 / {@code ,,} 占位行；只处理尾部，中间空行保留。 */
    private static String stripTrailingEmptyRows(String text) {
        String nl = text.contains("\r\n") ? "\r\n" : "\n";
        String[] lines = text.split("\\r?\\n", -1);
        int end = lines.length;
        boolean trailingNl = text.endsWith("\n") || text.endsWith("\r");
        if (trailingNl && end > 0 && lines[end - 1].isEmpty()) {
            end--; // split(-1) 产生的末尾空元素，不算占位行
        }
        while (end > 1 && isPlaceholderRow(lines[end - 1])) {
            end--;
        }
        if (end == lines.length) {
            return text;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < end; i++) {
            if (i > 0) {
                sb.append(nl);
            }
            sb.append(lines[i]);
        }
        if (trailingNl) {
            sb.append(nl);
        }
        return sb.toString();
    }

    /** 整行只有逗号和空白（或完全空白）视为 Excel 删除数据后留下的占位行。 */
    private static boolean isPlaceholderRow(String line) {
        if (line.trim().isEmpty()) {
            return true;
        }
        String[] p = line.split(",", -1);
        for (String s : p) {
            if (!s.trim().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /** 首行含「质心」才认为是 CCD 的 x/y 表头，避免误改其它 CSV。 */
    private static boolean isXyHeader(String text) {
        int nl = text.indexOf('\n');
        String first = nl >= 0 ? text.substring(0, nl) : text;
        return first.contains("质心");
    }

    private static String decodeStrict(byte[] bytes, Charset cs) throws CharacterCodingException {
        return cs.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString();
    }

    /** 同目录临时文件 + 原子替换，避免写一半损坏原文件；不保留备份。 */
    private static void writeBomUtf8(File file, String text) throws IOException {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        byte[] out = new byte[UTF8_BOM.length + body.length];
        System.arraycopy(UTF8_BOM, 0, out, 0, UTF8_BOM.length);
        System.arraycopy(body, 0, out, UTF8_BOM.length, body.length);

        Path target = file.toPath();
        Path dir = target.toAbsolutePath().getParent();
        Path tmp = Files.createTempFile(dir == null ? Paths.get(".") : dir, ".linhua-", ".csv.tmp");
        try {
            Files.write(tmp, out);
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    /** 质心位置偏移大小（μm）：hypot(meanX, meanY)。用于替代 CSV 中的 position 统计。 */
    public static double positionUm(List<Sample> samples) {
        double sx = 0, sy = 0;
        int m = samples.size();
        for (Sample s : samples) {
            sx += s.x;
            sy += s.y;
        }
        return Math.hypot(sx / m, sy / m);
    }

    /** 由质心位置（μm）与传播距离（mm）换算指向角（μrad）。距离 <= 0 时返回 NaN。 */
    public static double pointingUrad(double positionUm, double distMm) {
        return distMm > 0 ? positionUm * 1000.0 / distMm : Double.NaN;
    }

    /** 关于质心的二维 RMS 抖动（μm）：sqrt(mean((x-x̄)²+(y-ȳ)²))。即标准指向稳定性所用的空间 RMS。 */
    public static double centroidRmsUm(List<Sample> samples) {
        double sx = 0, sy = 0;
        int m = samples.size();
        for (Sample s : samples) {
            sx += s.x;
            sy += s.y;
        }
        double mx = sx / m, my = sy / m;
        double ss = 0;
        for (Sample s : samples) {
            double dx = s.x - mx, dy = s.y - my;
            ss += dx * dx + dy * dy;
        }
        return Math.sqrt(ss / m);
    }

    /**
     * 给定一组样本，返回 {xmean, ymean, rmean, crms}（绕质心的二维 RMS 抖动）。
     * 纯计算、无副作用，供「全部」与「分阶段」统计共用，也可被单测直接断言。
     */
    public static double[] centroidStats(List<Sample> samples) {
        int m = samples.size();
        if (m == 0) {
            return new double[]{0, 0, 0, 0};
        }
        double sx = 0, sy = 0, sr = 0;
        for (Sample s : samples) {
            sx += s.x;
            sy += s.y;
            sr += s.r;
        }
        double xm = sx / m, ym = sy / m, rm = sr / m;
        double ss = 0;
        for (Sample s : samples) {
            double dx = s.x - xm, dy = s.y - ym;
            ss += dx * dx + dy * dy;
        }
        double cr = Math.sqrt(ss / m);
        return new double[]{xm, ym, rm, cr};
    }

    /**
     * 按绝对时间窗口 [a, b) 切片：返回新样本列表，其 {@code t} 重基为相对窗口起点的
     * 「阶段相对时间」（便于阶段内从 0 起画时间轨迹）。样本本身（x/y/r）不被修改。
     * 纯计算、无副作用，可供单测直接断言。
     *
     * @param samples  相对时间样本（{@code Sample.t} = absStart + s.t 为绝对时间）
     * @param absStart 本文件首个采样的绝对时间
     * @param a, b     绝对时间窗口 [a, b)
     */
    public static List<Sample> slicePhase(List<Sample> samples, double absStart, double a, double b) {
        List<Sample> out = new ArrayList<>();
        for (Sample s : samples) {
            double abs = absStart + s.t;
            if (abs >= a && abs < b) {
                Sample c = new Sample();
                c.x = s.x;
                c.y = s.y;
                c.r = s.r;
                c.t = abs - a; // 重基为阶段相对时间
                out.add(c);
            }
        }
        return out;
    }

    /** 解析一行采样数据："日期, 时间",X,Y,偏移。 */
    private static Sample parseSample(String line) throws Exception {
        if (!line.startsWith("\"")) {
            throw new Exception("数据行格式不符（缺少引号时间字段）");
        }
        int end = line.indexOf('"', 1);
        if (end < 0) {
            throw new Exception("时间字段引号不匹配");
        }
        String timeField = line.substring(1, end);
        String rest = line.substring(end + 1);
        String[] v = rest.split(",");
        if (v.length < 4) {
            throw new Exception("数据列不足");
        }
        Sample s = new Sample();
        s.x = Double.parseDouble(v[1].trim());
        s.y = Double.parseDouble(v[2].trim());
        s.r = Double.parseDouble(v[3].trim());

        String[] tp = timeField.split(",");
        if (tp.length < 2) {
            throw new Exception("时间字段缺少日期或时间（应为 \"YYYY-MM-DD, HH:MM:SS\"）");
        }
        String[] d = tp[0].trim().split("-");
        if (d.length < 3) {
            throw new Exception("日期格式应为 YYYY-MM-DD");
        }
        int Y = Integer.parseInt(d[0]), M = Integer.parseInt(d[1]), D = Integer.parseInt(d[2]);
        String[] hms = tp[1].trim().split(":");
        if (hms.length < 3) {
            throw new Exception("时间格式应为 HH:MM:SS");
        }
        double tod = Integer.parseInt(hms[0]) * 3600
                   + Integer.parseInt(hms[1]) * 60
                   + Double.parseDouble(hms[2]);
        // 绝对秒(含日期)：跨午夜单调递增，避免"当天秒数"在午夜回绕导致 t 变负/乱序
        s.t = ymdToDays(Y, M, D) * 86400.0 + tod;
        return s;
    }

    /** 公历日期 -> 距 1970-01-01 的天数(Howard Hinnant 算法，单调且对跨午夜/跨日正确)。 */
    public static long ymdToDays(int y, int m, int d) {
        int yy = (m <= 2) ? y - 1 : y;
        int mm = (m <= 2) ? m + 12 : m;
        long era = (yy >= 0 ? yy : yy - 399) / 400;
        long yoe = yy - era * 400;                       // [0, 399]
        long doy = (153L * (mm - 3) + 2) / 5 + d - 1;    // [0, 365]
        long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy; // [0, 146096]
        return era * 146097L + doe - 719468L;             // 距 1970-01-01 的天数
    }

    private static void IJlog(String msg) {
        // 延迟到运行时再引用 ij.IJ，避免核心类与 UI 强耦合
        ij.IJ.log(msg);
    }
}
