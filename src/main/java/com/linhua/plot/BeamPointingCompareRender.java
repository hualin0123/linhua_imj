package com.linhua.plot;

import ij.IJ;
import ij.measure.ResultsTable;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSeparator;
import javax.swing.JTextField;
import javax.swing.SwingConstants;

/**
 * Beam Pointing 多文件对比的共享渲染器：把「一组序列」渲染为 4 个图（合成时间轨迹 / OffsetX 时间轨迹 /
 * OffsetY 时间轨迹 / X–Y 散点）+ 结果表，并提供「对齐中心」「传播距离」「导出 PNG」交互。
 *
 * <p>原先 {@code BeamPointingCompare_} 的渲染逻辑全部内联在插件里；抽成本类后，
 * {@code BeamPointingCompare_}（全部数据）与 {@code BeamPointingPhaseCompare_}（分阶段）共用同一套渲染，
 * 避免重复且保证视觉一致。序列以 {@link SeriesView} 承载，渲染是纯展示、不含计算，
 * 统计由 {@link BeamPointingCore#centroidStats} 等纯函数预先算好再传入。</p>
 */
public class BeamPointingCompareRender {

    /** 一条对比序列（一个文件 / 一个文件×阶段）：名称、颜色、相对时间样本、以及预计算的统计。 */
    public static class SeriesView {
        public final String name;
        public final Color color;
        public final List<BeamPointingCore.Sample> samples; // 相对时间（文件相对或阶段相对）
        public final double xmean, ymean, rmean, crms;       // 绕质心统计（与显示对齐无关）

        public SeriesView(String name, Color color, List<BeamPointingCore.Sample> samples,
                          double xmean, double ymean, double rmean, double crms) {
            this.name = name;
            this.color = color;
            this.samples = samples;
            this.xmean = xmean;
            this.ymean = ymean;
            this.rmean = rmean;
            this.crms = crms;
        }
    }

    /** 对比散点用不同形状区分各序列（颜色叠加时仍可辨形）。 */
    private static final int[] SHAPES = {
        Plot.MARKER_CIRCLE, Plot.MARKER_TRIANGLE, Plot.MARKER_SQUARE, Plot.MARKER_DIAMOND
    };

    /** 给颜色加透明度（0–255），便于多序列叠加时混色而非遮盖。 */
    private static Color withAlpha(Color c, int a) {
        return new Color(c.getRed(), c.getGreen(), c.getBlue(), a);
    }

    private List<SeriesView> views;
    private TimeScale timeScale = TimeScale.forSpan(0);
    private final Plot trace, traceX, traceY, scatter;
    private final ResultsTable resultsTable = new ResultsTable();
    private final JCheckBox alignBox = new JCheckBox("对齐中心", false);
    private final JTextField distField = new JTextField(4);
    /** 仅 X/Y 插件使用：逐序列传播距离；null 时保持旧的单一距离输入框（其他插件行为不变）。 */
    private String[] perSeriesLabels;
    private double[] perSeriesDist;
    private final List<JTextField> perSeriesFields = new ArrayList<>();
    private File outDir;
    private String baseName = "BeamPointing";
    /** 是否弹出「Beam Pointing Compare」结果表（默认 true 保持原有插件行为；一键批量生成时置 false）。 */
    private boolean resultsTableEnabled = true;

    public BeamPointingCompareRender(List<SeriesView> views) {
        this.views = views;

        // 时间单位由 ensureTimeScale() 按数据跨度在每次渲染时设置（构造器仅给中性初始标签）
        trace = new Plot("Beam Pointing Compare - Time Trace", "Time", "Offset / um");
        PlotUtil.applyStyle(trace, "Time", "Offset / um", 0, 1, Plot.LEGEND_UPPER_LEFT, true, false, true);

        traceX = new Plot("Beam Pointing Compare - Offset X Time Trace", "Time", "Offset X / um");
        PlotUtil.applyStyle(traceX, "Time", "Offset X / um", 0, 1, Plot.LEGEND_UPPER_LEFT, true, false, true);

        traceY = new Plot("Beam Pointing Compare - Offset Y Time Trace", "Time", "Offset Y / um");
        PlotUtil.applyStyle(traceY, "Time", "Offset Y / um", 0, 1, Plot.LEGEND_UPPER_LEFT, true, false, true);

        scatter = new Plot("Beam Pointing Compare - X-Y Scatter", "Offset X / um", "Offset Y / um");
        PlotUtil.applyStyle(scatter, "Offset X / um", "Offset Y / um", 1, 1, Plot.LEGEND_UPPER_LEFT, true, false, true);
    }

    /** 设置批量导出参数：输出文件夹与文件名前缀。 */
    public void setExport(File outDir, String baseName) {
        this.outDir = outDir;
        this.baseName = (baseName == null || baseName.trim().isEmpty()) ? "BeamPointing" : baseName.trim();
    }

    /**
     * 仅用于 X/Y 分文件对比：为每条序列设置独立的传播距离(mm)，必须在 {@link #show} 前调用。
     * 不调用时保持旧的单一传播距离输入框，其他插件行为不受影响。
     */
    public void setPerSeriesDistances(String[] labels, double[] distMm) {
        if (labels == null || distMm == null || labels.length != distMm.length) {
            throw new IllegalArgumentException("labels 与 distMm 数量必须一致");
        }
        this.perSeriesLabels = labels.clone();
        this.perSeriesDist = distMm.clone();
    }

    /** 切换当前展示的序列集合（阶段切换时调用）。 */
    public void rebind(List<SeriesView> newViews) {
        this.views = newViews;
        rerenderAll();
    }

    /** 设置当前导出文件名前缀（阶段切换/批量导出前调用）。 */
    public void setBaseName(String baseName) {
        this.baseName = baseName;
    }

    /** 设置图例上方的阶段标题（阶段名）；传 null 清除。 */
    public void setPhaseLabel(String label) {
        if (trace != null) trace.setLegendTitle(label);
        if (traceX != null) traceX.setLegendTitle(label);
        if (traceY != null) traceY.setLegendTitle(label);
        if (scatter != null) scatter.setLegendTitle(label);
    }

    /** 供一键批量生成设置「对齐中心」（默认 false）。 */
    public void setAlignCenter(boolean align) {
        alignBox.setSelected(align);
    }

    /** 供一键批量生成设置传播距离(mm)：<=0 表示不换算，保持 um。 */
    public void setDistanceMm(double mm) {
        distField.setText(mm > 0 ? String.valueOf(mm) : "");
    }

    /** 是否弹出「Beam Pointing Compare」结果表；默认 true，一键批量生成时置 false。 */
    public void setResultsTableEnabled(boolean enabled) {
        this.resultsTableEnabled = enabled;
    }

    /** 离屏渲染并返回 {scatter, offsetX, offsetY} 三张 2× PNG 字节；不弹窗、不写磁盘、不弹 ResultsTable。 */
    public byte[][] renderToPngBytes() throws Exception {
        boolean al = alignBox.isSelected();
        double dmm = readDistValue();
        ensureTimeScale();
        renderTraceComp(traceX, 0, al);
        renderTraceComp(traceY, 1, al);
        renderScatter(scatter, al, dmm);
        return new byte[][]{scatter.pngBytes(), traceX.pngBytes(), traceY.pngBytes()};
    }

    /** 下载箭头（导出图标）的行为：默认导出当前阶段，可改为导出全部阶段。 */
    private Runnable exportAction = this::exportPng;
    private String exportTooltip = "导出 PNG 到预设文件夹（无对话框）：散点 / OffsetX / OffsetY";
    public void setExportAction(Runnable r) { this.exportAction = r; }
    public void setExportTooltip(String t) { this.exportTooltip = t; }

    /** 创建窗口并展示；extraControl 为可选附加控件（如阶段切换器），置于散点图工具条右侧。 */
    public void show(JComponent extraControl) {
        alignBox.setToolTipText("勾选后各序列减去自身质心，便于比较指向抖动");
        boolean perSeries = perSeriesDist != null;
        if (perSeries && perSeriesDist.length != views.size()) {
            throw new IllegalStateException("传播距离数量(" + perSeriesDist.length
                    + ")与序列数量(" + views.size() + ")不一致");
        }

        // 对齐中心：重渲染所有图（轨迹/散点）
        alignBox.addActionListener(e -> rerenderAll());

        if (!perSeries) {
            distField.setToolTipText("输入测量面到基准面的传播距离(mm)，回车或失焦后散点 X/Y 转为 μrad（pointing）");
            // 传播距离：仅影响散点与结果表（轨迹恒为 μm）
            java.util.function.Consumer<Double> applyDist = (dmm) -> {
                renderScatter(scatter, alignBox.isSelected(), dmm);
                fillResultsTable(dmm);
                showResultsTable();
            };
            distField.addActionListener(e -> applyDist.accept(readDistValue()));
            distField.addFocusListener(new FocusAdapter() {
                @Override
                public void focusLost(FocusEvent e) {
                    applyDist.accept(readDistValue());
                }
            });
        }

        // 在「存储图形」软盘图标紧后方插入导出图标（与保存同类操作，不挤占右上角）
        scatter.addExportButton(exportTooltip, e -> exportAction.run());

        JPanel ctrl = buildControlPanel(extraControl);
        scatter.addTopRightControl(ctrl);

        if (perSeries) {
            for (int i = 0; i < perSeriesFields.size(); i++) {
                final boolean report = true;
                JTextField f = perSeriesFields.get(i);
                f.addActionListener(e -> applyPerSeriesDist(report));
                f.addFocusListener(new FocusAdapter() {
                    @Override
                    public void focusLost(FocusEvent e) {
                        applyPerSeriesDist(false);
                    }
                });
            }
        }

        rerenderAll();
        trace.showPlot();
        traceX.showPlot();
        traceY.showPlot();
        scatter.showPlot();
    }

    /** 构建散点图右上角控件：对齐中心 | 传播距离 mm [额外控件（如阶段切换）]。导出 PNG 已移到左侧工具栏图标。 */
    private JPanel buildControlPanel(JComponent extra) {
        distField.setHorizontalAlignment(JTextField.RIGHT);
        Dimension d = new Dimension(50, distField.getPreferredSize().height);
        distField.setMinimumSize(d);
        distField.setPreferredSize(d);
        distField.setMaximumSize(d);

        JPanel panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.X_AXIS));
        panel.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(0x999999)),
                BorderFactory.createEmptyBorder(2, 6, 2, 6)));

        panel.add(alignBox);
        panel.add(Box.createHorizontalStrut(4));
        panel.add(separator());
        panel.add(Box.createHorizontalStrut(4));

        if (perSeriesDist == null) {
            panel.add(new JLabel("传播距离"));
            panel.add(Box.createHorizontalStrut(4));
            panel.add(distField);
            panel.add(Box.createHorizontalStrut(2));
            panel.add(new JLabel("mm"));
        } else {
            panel.add(new JLabel("传播距离 mm"));
            panel.add(Box.createHorizontalStrut(4));
            // GridLayout 会让所有单元格等宽，长组名会把输入框一起撑宽；用 GridBagLayout 固定输入框列
            JPanel grid = new JPanel(new GridBagLayout());
            GridBagConstraints gbc = new GridBagConstraints();
            gbc.insets = new Insets(2, 2, 2, 2);
            gbc.anchor = GridBagConstraints.WEST;
            for (int i = 0; i < perSeriesDist.length; i++) {
                gbc.gridx = 0;
                gbc.gridy = i;
                gbc.weightx = 1.0;
                gbc.fill = GridBagConstraints.HORIZONTAL;
                grid.add(new JLabel(perSeriesLabels[i]), gbc);

                JTextField f = new JTextField(
                        perSeriesDist[i] > 0 ? String.valueOf(perSeriesDist[i]) : "", 6);
                f.setHorizontalAlignment(JTextField.RIGHT);
                Dimension fd = new Dimension(50, f.getPreferredSize().height);
                f.setMinimumSize(fd);
                f.setPreferredSize(fd);
                f.setMaximumSize(fd);
                f.setToolTipText("该组传播距离(mm)，留空或 0 = 不换算为 μrad");
                perSeriesFields.add(f);
                gbc.gridx = 1;
                gbc.weightx = 0;
                gbc.fill = GridBagConstraints.NONE;
                grid.add(f, gbc);
            }
            panel.add(grid);
        }

        if (extra != null) {
            panel.add(Box.createHorizontalStrut(4));
            panel.add(separator());
            panel.add(Box.createHorizontalStrut(4));
            panel.add(extra);
        }

        return panel;
    }

    private static JSeparator separator() {
        JSeparator sep = new JSeparator(SwingConstants.VERTICAL);
        sep.setForeground(new Color(0x999999));
        sep.setPreferredSize(new Dimension(1, 1));
        sep.setMaximumSize(new Dimension(1, Integer.MAX_VALUE));
        return sep;
    }

    private void rerenderAll() {
        boolean al = alignBox.isSelected();
        ensureTimeScale();
        renderTrace(trace, al);
        renderTraceComp(traceX, 0, al);
        renderTraceComp(traceY, 1, al);
        if (perSeriesDist == null) {
            double dmm = readDistValue();
            renderScatter(scatter, al, dmm);
            fillResultsTable(dmm);
        } else {
            double[] dmm = readPerSeriesDistances(false);
            if (dmm != null) {
                renderScatter(scatter, al, dmm);
                fillResultsTable(dmm);
            }
        }
        showResultsTable();
    }

    private double readDistValue() {
        try {
            double v = Double.parseDouble(distField.getText().trim());
            return v > 0 ? v : 0;
        } catch (Exception ex) {
            return 0;
        }
    }

    /** 读取逐组距离；要么全部为正，要么全空，否则返回 null（避免散点纵轴混用 μm/μrad）。 */
    private double[] readPerSeriesDistances(boolean showError) {
        double[] out = new double[perSeriesFields.size()];
        int positive = 0;
        for (int i = 0; i < out.length; i++) {
            try {
                double v = Double.parseDouble(perSeriesFields.get(i).getText().trim());
                out[i] = v > 0 ? v : 0;
            } catch (Exception ex) {
                out[i] = 0;
            }
            if (out[i] > 0) {
                positive++;
            }
        }
        if (positive > 0 && positive < out.length) {
            if (showError) {
                IJ.error("传播距离", "请为所有 " + out.length + " 组数据都填写传播距离，或全部留空。");
            }
            return null;
        }
        return out;
    }

    private void applyPerSeriesDist(boolean showError) {
        double[] dmm = readPerSeriesDistances(showError);
        if (dmm == null) {
            return;
        }
        renderScatter(scatter, alignBox.isSelected(), dmm);
        fillResultsTable(dmm);
        showResultsTable();
    }

    /** 按当前全部序列的时间跨度确定三张时间轨迹图的显示单位（按全量锁定，不随缩放跳变）。 */
    private void ensureTimeScale() {
        double tMin = Double.POSITIVE_INFINITY, tMax = Double.NEGATIVE_INFINITY;
        for (SeriesView v : views) {
            for (BeamPointingCore.Sample s : v.samples) {
                if (Double.isFinite(s.t)) {
                    if (s.t < tMin) tMin = s.t;
                    if (s.t > tMax) tMax = s.t;
                }
            }
        }
        timeScale = TimeScale.forSpan(tMax - tMin);
        for (Plot p : new Plot[]{trace, traceX, traceY}) {
            p.setXLabel(timeScale.axisLabel());
            p.setXTicksDecimals(timeScale.decimals);
            p.setXTickStep(timeScale.tickStep);
        }
    }

    /** 时间轨迹：每序列叠加合成偏移 (r)，align 时减去各自 r 均值。 */
    private void renderTrace(Plot p, boolean align) {
        p.clearSeriesData();
        for (SeriesView v : views) {
            List<BeamPointingCore.Sample> s = v.samples;
            int m = s.size();
            double[] t = new double[m], r = new double[m];
            for (int k = 0; k < m; k++) {
                t[k] = timeScale.scale(s.get(k).t);
                r[k] = align ? s.get(k).r - v.rmean : s.get(k).r;
            }
            p.addLine(t, r, v.color, v.name);
        }
        p.refresh();
    }

    /** 时间轨迹（分量）：每序列叠加 X 或 Y 偏移，align 时减去各自分量均值；which: 0=X, 1=Y。 */
    private void renderTraceComp(Plot p, int which, boolean align) {
        p.clearSeriesData();
        for (SeriesView v : views) {
            List<BeamPointingCore.Sample> s = v.samples;
            int m = s.size();
            double[] t = new double[m], val = new double[m];
            double mean = (which == 0) ? v.xmean : v.ymean;
            for (int k = 0; k < m; k++) {
                double raw = (which == 0) ? s.get(k).x : s.get(k).y;
                val[k] = align ? raw - mean : raw;
                t[k] = timeScale.scale(s.get(k).t);
            }
            p.addLine(t, val, v.color, v.name);
        }
        p.refresh();
    }

    /** X–Y 散点：半透明异形点 + 每序列的 RMS 圈；align 时减质心并移圈到原点；distMm>0 时 X/Y 转 μrad。 */
    private void renderScatter(Plot p, boolean align, double distMm) {
        double factor = distMm > 0 ? 1000.0 / distMm : 1.0;
        if (factor != 1.0) {
            p.setXLabel("Offset X / urad");
            p.setYLabel("Offset Y / urad");
        } else {
            p.setXLabel("Offset X / um");
            p.setYLabel("Offset Y / um");
        }
        p.clearSeriesData();
        for (int i = 0; i < views.size(); i++) {
            SeriesView v = views.get(i);
            List<BeamPointingCore.Sample> s = v.samples;
            int m = s.size();
            double[] x = new double[m], y = new double[m];
            for (int k = 0; k < m; k++) {
                x[k] = (align ? s.get(k).x - v.xmean : s.get(k).x) * factor;
                y[k] = (align ? s.get(k).y - v.ymean : s.get(k).y) * factor;
            }
            int shape = SHAPES[i % SHAPES.length];
            double rmsVal = v.crms * factor;
            String unit = (factor != 1.0) ? "urad" : "um";
            String label = v.name + String.format(" (%.1f %s)", rmsVal, unit);
            p.addScatter(x, y, withAlpha(v.color, 70), label, shape, false, 4f, 1f);
        }
        for (SeriesView v : views) {
            double cx = (align ? 0 : v.xmean) * factor;
            double cy = (align ? 0 : v.ymean) * factor;
            p.addCircle(cx, cy, v.crms * factor, v.color);
        }
        p.refresh();
    }

    /** 逐序列传播距离版本：每条曲线用各自的 L 换算为 μrad，散点轴统一为 urad 或 um。 */
    private void renderScatter(Plot p, boolean align, double[] distMm) {
        if (distMm == null) {
            renderScatter(p, align, 0);
            return;
        }
        double[] factor = new double[views.size()];
        boolean any = false;
        for (int i = 0; i < factor.length; i++) {
            double L = i < distMm.length ? distMm[i] : 0;
            factor[i] = L > 0 ? 1000.0 / L : 1.0;
            if (L > 0) {
                any = true;
            }
        }
        p.setXLabel(any ? "Offset X / urad" : "Offset X / um");
        p.setYLabel(any ? "Offset Y / urad" : "Offset Y / um");
        p.clearSeriesData();
        for (int i = 0; i < views.size(); i++) {
            SeriesView v = views.get(i);
            List<BeamPointingCore.Sample> s = v.samples;
            int m = s.size();
            double[] x = new double[m], y = new double[m];
            for (int k = 0; k < m; k++) {
                x[k] = (align ? s.get(k).x - v.xmean : s.get(k).x) * factor[i];
                y[k] = (align ? s.get(k).y - v.ymean : s.get(k).y) * factor[i];
            }
            int shape = SHAPES[i % SHAPES.length];
            double rmsVal = v.crms * factor[i];
            String unit = factor[i] != 1.0 ? "urad" : "um";
            String label = v.name + String.format(" (%.1f %s)", rmsVal, unit);
            p.addScatter(x, y, withAlpha(v.color, 70), label, shape, false, 4f, 1f);
        }
        for (int i = 0; i < views.size(); i++) {
            SeriesView v = views.get(i);
            double cx = (align ? 0 : v.xmean) * factor[i];
            double cy = (align ? 0 : v.ymean) * factor[i];
            p.addCircle(cx, cy, v.crms * factor[i], v.color);
        }
        p.refresh();
    }

    /** 按当前传播距离填充结果表：pointing = 空间 RMS × 1000/L（L<=0 时省略该列），mean offset = 质心偏移。 */
    private void fillResultsTable(double distMm) {
        resultsTable.reset();
        boolean hasDist = distMm > 0;
        for (int i = 0; i < views.size(); i++) {
            SeriesView v = views.get(i);
            double posUm = Math.hypot(v.xmean, v.ymean);
            resultsTable.incrementCounter();
            if (hasDist) {
                resultsTable.addValue("Pointing/urad", v.crms * 1000.0 / distMm);
            }
            resultsTable.addValue("RMS/um", v.crms);
            resultsTable.addValue("Mean offset/um", posUm);
            resultsTable.setValue("File", i, v.name);
        }
    }

    /** 逐序列距离版本：Pointing 与 L/mm 按各自序列填写，便于导出后复现。 */
    private void fillResultsTable(double[] distMm) {
        if (distMm == null) {
            fillResultsTable(0);
            return;
        }
        resultsTable.reset();
        boolean hasDist = false;
        for (double L : distMm) {
            if (L > 0) {
                hasDist = true;
                break;
            }
        }
        for (int i = 0; i < views.size(); i++) {
            SeriesView v = views.get(i);
            double posUm = Math.hypot(v.xmean, v.ymean);
            double L = i < distMm.length ? distMm[i] : 0;
            resultsTable.incrementCounter();
            if (hasDist) {
                resultsTable.addValue("Pointing/urad", BeamPointingCore.pointingUrad(v.crms, L));
                resultsTable.addValue("L/mm", L);
            }
            resultsTable.addValue("RMS/um", v.crms);
            resultsTable.addValue("Mean offset/um", posUm);
            resultsTable.setValue("File", i, v.name);
        }
    }

    private void showResultsTable() {
        if (!resultsTableEnabled) {
            return;
        }
        resultsTable.show("Beam Pointing Compare");
    }

    /** 将散点 / OffsetX / OffsetY 三张图导出为 PNG 到输出文件夹（当前设置、全幅视图）。 */
    public void exportPng() {
        if (outDir == null || !outDir.isDirectory()) {
            IJ.error("输出文件夹无效", "请先设置有效的输出文件夹");
            return;
        }
        try {
            resetAndSave(scatter, baseName + "_scatter");
            resetAndSave(traceX, baseName + "_offsetX");
            resetAndSave(traceY, baseName + "_offsetY");
            IJ.showStatus("已导出 3 张 PNG 到: " + outDir.getAbsolutePath());
        } catch (Exception ex) {
            IJ.error("导出失败", ex.getMessage());
        }
    }

    private void resetAndSave(Plot p, String name) throws Exception {
        p.resetView();
        p.savePng(new File(outDir, name + ".png"));
    }
}
