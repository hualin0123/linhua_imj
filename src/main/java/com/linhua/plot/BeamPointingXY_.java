package com.linhua.plot;

import ij.IJ;
import ij.plugin.PlugIn;
import java.awt.Color;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import javax.swing.JOptionPane;

/**
 * 新 CCD 的 x.csv / y.csv 分开导出格式的 Beam Pointing 入口。
 *
 * <p>一次多选所有 CSV，按表头区分 X/Y，再按「同一目录 + 文件名去轴标记后的键」自动配对；
 * 两文件按时间戳逐行配对，X/Y 各减自身质心得到相对偏移；时间以每次测量的首帧为 0 秒，
 * 因此先后测量的不同激光器可以直接叠加在同一相对时间轴上比较。</p>
 *
 * <p>单文件作图复用 {@link BeamPointing_} 的绘图方法；多激光器对比复用
 * {@link BeamPointingCompareRender}，不复用 Differential 的逐点差分
 * （共模抑制的前提是同步采集，先后测量不成立）。</p>
 *
 * @author Hua Lin
 * @since 0.1.0
 */
public class BeamPointingXY_ implements PlugIn {

    /** 一对已识别的 x/y 文件；key 为去轴标记后的文件名键（可能为空）。 */
    static final class FilePair {
        final File x, y;
        final String key;

        FilePair(File x, File y, String key) {
            this.x = x;
            this.y = y;
            this.key = key;
        }
    }

    /** 配对结果：成功配对的文件对 + 无法配对的原因（供 Log / 报错展示）。 */
    static final class Pairing {
        final List<FilePair> pairs = new ArrayList<>();
        final List<String> problems = new ArrayList<>();
    }

    @Override
    public void run(String arg) {
        Object[] options = {"单次测量作图", "多激光器对比"};
        int mode = JOptionPane.showOptionDialog(null, "",
                "Beam Pointing (X/Y 分文件)",
                JOptionPane.DEFAULT_OPTION, JOptionPane.PLAIN_MESSAGE, null, options, options[0]);
        if (mode != 0 && mode != 1) {
            return;
        }

        File[] selected = PlotUtil.chooseFiles(
                "一次选中所有 x.csv / y.csv（自动按表头与文件名配对）", "csv");
        if (selected.length == 0) {
            return;
        }
        // 先规范化 CSV 再配对：GB18030 文件若直接按 UTF-8 读表头会失败，导致配不上对
        for (File f : selected) {
            checkAndNormalizeCsv(f);
        }
        Pairing pairing = pairFiles(Arrays.asList(selected));
        if (pairing.pairs.isEmpty()) {
            IJ.error("Beam Pointing (X/Y 分文件)",
                    "没有找到可配对的 x/y 文件。\n\n" + String.join("\n", pairing.problems));
            return;
        }
        if (!pairing.problems.isEmpty()) {
            IJ.log("未配对的文件：" + String.join("; ", pairing.problems));
        }

        if (mode == 0) {
            singleRun(pairing.pairs);
        } else {
            compareRuns(pairing.pairs);
        }
    }

    /** 画图前检查单个 CSV：修编码 + 时间列文本标记；成功写回同名文件，失败只记 Log 不覆盖。 */
    private static void checkAndNormalizeCsv(File f) {
        try {
            String msg = BeamPointingCore.normalizeXyCsv(f);
            if (msg != null) {
                IJ.log("CSV 规范化 " + f.getName() + ": " + msg + "（原路径同名覆盖，无备份）");
            }
        } catch (Exception e) {
            IJ.log("CSV 检查失败 " + f.getName() + ": " + e.getMessage());
        }
    }

    /** 单次测量：取第一对 x/y，图例名从 x.csv 文件名推断，画时间轨迹与散点。 */
    private void singleRun(List<FilePair> pairs) {
        FilePair p = pairs.get(0);
        if (pairs.size() > 1) {
            IJ.log("单次测量只分析第一对（" + p.x.getName() + " / " + p.y.getName()
                    + "）；如需叠加请选择“多激光器对比”。");
        }
        String name = legendName(p);
        try {
            BeamPointingCore.Data d = BeamPointingCore.loadXY(
                    p.x.getAbsolutePath(), p.y.getAbsolutePath());
            BeamPointing_.plotTimeTrace(d.samples);
            BeamPointing_.plotScatter(d, name);
        } catch (Exception e) {
            IJ.error("解析失败: " + p.x.getName() + " / " + p.y.getName(), e.getMessage());
            e.printStackTrace();
        }
    }

    /** 多激光器对比：配对好的每组直接沿用文件名图例；距离不弹窗，在散点图右上角逐组输入。 */
    private void compareRuns(List<FilePair> pairs) {
        List<BeamPointingCore.Data> datas = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (FilePair p : pairs) {
            String name = legendName(p);
            try {
                datas.add(BeamPointingCore.loadXY(
                        p.x.getAbsolutePath(), p.y.getAbsolutePath()));
                names.add(name);
            } catch (Exception e) {
                IJ.error("解析失败: " + p.x.getName() + " / " + p.y.getName(), e.getMessage());
            }
        }
        if (datas.isEmpty()) {
            return;
        }
        int n = datas.size();
        Color[] colors = PlotUtil.assignColors(n);
        List<BeamPointingCompareRender.SeriesView> views = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            List<BeamPointingCore.Sample> s = datas.get(i).samples;
            double[] st = BeamPointingCore.centroidStats(s);
            views.add(new BeamPointingCompareRender.SeriesView(
                    names.get(i), colors[i], s, st[0], st[1], st[2], st[3]));
        }
        BeamPointingCompareRender render = new BeamPointingCompareRender(views);
        File outDir = pairs.get(0).x.getParentFile();
        render.setExport(outDir, "BeamPointing_XY");
        render.setPerSeriesDistances(names.toArray(new String[0]), new double[n]);
        IJ.log("提示：各组传播距离(mm)就在散点图右上角控制组里逐组输入；留空/0 = μm，全部填正数 = μrad。");
        render.show(null);
    }

    private static String stripCsv(String fileName) {
        return fileName.replaceAll("(?i)\\.csv$", "");
    }

    // ---------------------------------------------------------------------
    // 自动配对（纯逻辑 + 只读表头；可合成数据单测）
    // ---------------------------------------------------------------------

    /** 由 CSV 首行表头判断轴：1=X，2=Y，0=无法识别。 */
    static int axisFromHeader(String header) {
        if (header == null) {
            return 0;
        }
        String h = header.startsWith("\uFEFF") ? header.substring(1) : header;
        h = h.toLowerCase(Locale.ROOT);
        boolean x = h.contains("质心x轴坐标") || h.contains("x轴坐标");
        boolean y = h.contains("质心y轴坐标") || h.contains("y轴坐标");
        return x != y ? (x ? 1 : 2) : 0;
    }

    /** 去掉文件名中的轴标记（大小写不敏感，保留原始大小写），供配对键与图例名共用。 */
    private static String stripAxisMarker(String fileName, int axis) {
        String n = stripCsv(fileName);
        String a = axis == 1 ? "x" : "y";
        n = n.replace("质心", "").replace("轴坐标", "").replace("轴", "");
        String boundary = "(^|[^a-z0-9\\u4e00-\\u9fff])" + a + "(?![a-z0-9\\u4e00-\\u9fff])";
        if (n.matches("(?is).*" + boundary + ".*")) {
            n = n.replaceAll("(?i)" + boundary, "$1");
        } else if (n.toLowerCase(Locale.ROOT).startsWith(a)) {
            n = n.substring(1);
        } else if (n.toLowerCase(Locale.ROOT).endsWith(a)) {
            n = n.substring(0, n.length() - 1);
        }
        return n.replaceAll("^[\\s_\\-]+|[\\s_\\-]+$", "").trim();
    }

    /**
     * 配对键：统一转小写后去轴标记，保证 X/Y 两侧文件名大小写不一致也能配对：
     * {@code x.csv}/{@code y.csv} → 空串；{@code run01_x.csv}/{@code run01_y.csv} → {@code run01}；
     * 也接受 {@code x_run01.csv}、{@code x1.csv}、{@code run01x.csv} 等常见写法。
     */
    static String pairKey(String fileName, int axis) {
        return stripAxisMarker(fileName.toLowerCase(Locale.ROOT), axis);
    }

    /**
     * 图例名：从 x 文件名去掉 {@code _x}/ {@code -x} 等轴标记（保留原始大小写）；
     * 裸 {@code x.csv}/{@code y.csv} 没有文件名信息时回退到父目录名，
     * 与旧「这次测量的名称」对话框的默认值一致。
     */
    static String legendName(FilePair p) {
        String n = stripAxisMarker(p.x.getName(), 1);
        if (!n.isEmpty()) {
            return n;
        }
        File dir = p.x.getParentFile();
        return dir != null && !dir.getName().isEmpty() ? dir.getName() : stripCsv(p.x.getName());
    }

    /**
     * 按表头区分 X/Y 后配对，优先级：
     * 1) 同目录 + 同键一一对应；2) 同目录仅剩一对 X/Y（文件名不含轴标记）；
     * 3) 跨目录同键且唯一（如 X 与 Y 分文件夹存放）。无法唯一配对的文件写入 problems。
     */
    static Pairing pairFiles(List<File> files) {
        Pairing out = new Pairing();
        Map<String, List<File>> xByKey = new HashMap<>();
        Map<String, List<File>> yByKey = new HashMap<>();
        for (File f : files) {
            int axis;
            try {
                axis = axisFromHeader(readHeader(f));
            } catch (IOException e) {
                out.problems.add(f.getName() + "：读取表头失败（" + e.getMessage() + "）");
                continue;
            }
            if (axis == 0) {
                out.problems.add(f.getName() + "：表头不是 x/y 分文件 CSV");
                continue;
            }
            String key = pairKey(f.getName(), axis);
            String group = f.getAbsoluteFile().getParent() + "|" + key;
            (axis == 1 ? xByKey : yByKey).computeIfAbsent(group, k -> new ArrayList<>()).add(f);
        }

        List<File> remX = new ArrayList<>(), remY = new ArrayList<>();
        for (Map.Entry<String, List<File>> e : xByKey.entrySet()) {
            List<File> ys = yByKey.get(e.getKey());
            if (ys != null && e.getValue().size() == 1 && ys.size() == 1) {
                File xf = e.getValue().get(0);
                out.pairs.add(new FilePair(xf, ys.get(0), pairKey(xf.getName(), 1)));
            } else {
                remX.addAll(e.getValue());
            }
        }
        for (Map.Entry<String, List<File>> e : yByKey.entrySet()) {
            List<File> xs = xByKey.get(e.getKey());
            if (xs == null || xs.size() != 1 || e.getValue().size() != 1) {
                remY.addAll(e.getValue());
            }
        }

        Map<String, List<File>> rxDir = groupBy(remX, f -> f.getAbsoluteFile().getParent());
        Map<String, List<File>> ryDir = groupBy(remY, f -> f.getAbsoluteFile().getParent());
        List<File> remX2 = new ArrayList<>(), remY2 = new ArrayList<>();
        for (Map.Entry<String, List<File>> e : rxDir.entrySet()) {
            List<File> ys = ryDir.get(e.getKey());
            if (ys != null && e.getValue().size() == 1 && ys.size() == 1) {
                out.pairs.add(new FilePair(e.getValue().get(0), ys.get(0), ""));
            } else {
                remX2.addAll(e.getValue());
            }
        }
        for (Map.Entry<String, List<File>> e : ryDir.entrySet()) {
            List<File> xs = rxDir.get(e.getKey());
            if (xs == null || xs.size() != 1 || e.getValue().size() != 1) {
                remY2.addAll(e.getValue());
            }
        }

        Map<String, List<File>> kx = groupBy(remX2, f -> pairKey(f.getName(), 1));
        Map<String, List<File>> ky = groupBy(remY2, f -> pairKey(f.getName(), 2));
        List<File> leftX = new ArrayList<>(), leftY = new ArrayList<>();
        for (Map.Entry<String, List<File>> e : kx.entrySet()) {
            List<File> ys = e.getKey().isEmpty() ? null : ky.get(e.getKey());
            if (ys != null && e.getValue().size() == 1 && ys.size() == 1) {
                out.pairs.add(new FilePair(e.getValue().get(0), ys.get(0), e.getKey()));
            } else {
                leftX.addAll(e.getValue());
            }
        }
        for (Map.Entry<String, List<File>> e : ky.entrySet()) {
            List<File> xs = e.getKey().isEmpty() ? null : kx.get(e.getKey());
            if (xs == null || xs.size() != 1 || e.getValue().size() != 1) {
                leftY.addAll(e.getValue());
            }
        }
        for (File f : leftX) {
            out.problems.add(f.getName() + "：找不到唯一对应的 y.csv");
        }
        for (File f : leftY) {
            out.problems.add(f.getName() + "：找不到唯一对应的 x.csv");
        }

        out.pairs.sort(Comparator.comparing(p -> p.x.getAbsolutePath()));
        return out;
    }

    private static Map<String, List<File>> groupBy(List<File> files, Function<File, String> keyFn) {
        Map<String, List<File>> m = new HashMap<>();
        for (File f : files) {
            m.computeIfAbsent(keyFn.apply(f), k -> new ArrayList<>()).add(f);
        }
        return m;
    }

    /** 只读首行表头；BOM 由 axisFromHeader 处理。 */
    private static String readHeader(File f) throws IOException {
        try (BufferedReader br = Files.newBufferedReader(f.toPath(), StandardCharsets.UTF_8)) {
            return br.readLine();
        }
    }
}
