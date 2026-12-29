package com.linhua.plot;

import com.linhua.io.XlsxReader;
import com.linhua.ppt.PhasePptCore;
import ij.IJ;
import ij.gui.GenericDialog;
import ij.plugin.PlugIn;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.imageio.ImageIO;
import javax.swing.JFileChooser;

/**
 * 从「参考臂 CSV + 测量臂 CSV + 分阶段对比时间轴 xlsx」一键生成 PPTX：
 * 复用 {@link BeamPointingPhaseCompare_} / {@link BeamPointingPhaseDiff_} 的相同计算与渲染逻辑，
 * 离屏生成 2× PNG 字节直接写入 PPTX（不保存任何中间 PNG 文件），沿用原模板母版与固定 6 图位排版。
 *
 * <p>纯计算（时间轴解析、Excel 序列号换算、阶段切分、传播距离解析）集中在本类静态方法，配合成数据单测；
 * 渲染与 UI 见 VERIFICATION.md §7 豁免说明。</p>
 */
public class BeamPointingDataToPptx_ implements PlugIn {

    /** 1899-12-30 基准下，1970-01-01 对应的 Excel 日期序列号。 */
    public static final double EXCEL_EPOCH_SERIAL = 25569.0;

    /** 合并格式 CSV 采样行（含日期时间戳），用于把 x/y 分列 CSV 排除在自动识别之外。 */
    private static final Pattern SAMPLE_LINE =
            Pattern.compile("^\"\\d{4}-\\d{2}-\\d{2},\\s*\\d{2}:\\d{2}:\\d{2}\\.\\d+\"");
    private static final Pattern DATE_PREFIX = Pattern.compile("^(\\d{6}|\\d{8})");

    /** 实物照片支持的常见位图格式；jpg/png 为 PPTX 原生，其余经 ImageIO 转为 PNG 嵌入。 */
    private static final Set<String> PHOTO_EXTS = new HashSet<>(Arrays.asList(
            ".jpg", ".jpeg", ".png", ".bmp", ".gif", ".tif", ".tiff"));

    private static File lastDir;
    private static String lastDist = "";
    private static String lastPhoto = "";

    @Override
    public void run(String arg) {
        JFileChooser dirChooser = new JFileChooser(initialDir());
        dirChooser.setDialogTitle("选择数据文件夹（自动识别参考臂/测量臂 CSV 与时间轴 xlsx）");
        dirChooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (dirChooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) {
            return;
        }
        File dir = dirChooser.getSelectedFile();
        lastDir = dir.isDirectory() ? dir : dir.getParentFile();

        Detected det;
        try {
            det = detect(dir);
        } catch (Exception e) {
            IJ.error("自动识别失败", e.getMessage());
            return;
        }
        String refPath = det.refCsv == null ? "" : det.refCsv.getAbsolutePath();
        String measPath = det.measCsv == null ? "" : det.measCsv.getAbsolutePath();
        String xlsxPath = det.xlsx == null ? "" : det.xlsx.getAbsolutePath();
        String photoPath = det.photo == null ? "" : det.photo.getAbsolutePath();
        String outPath = defaultOutputPath(det.measCsv);

        StringBuilder msg = new StringBuilder("目录：").append(dir.getAbsolutePath());
        if (det.notes.isEmpty()) {
            msg.append("\n已自动识别输入文件，可直接点击 OK（除传播距离外无需修改）");
        } else {
            msg.append("\n识别提示：\n").append(String.join("\n", det.notes))
                    .append("\n未识别的项请手动浏览选择");
        }
        msg.append("\n传播距离留空 → 散点与 RMS 用 um（空间偏移）；填正数 → 按 1000/L 换算为 urad（指向角）");
        GenericDialog gd = new GenericDialog("Beam Pointing Data To PPTX");
        gd.addMessage(msg.toString());
        gd.addFileField("参考臂 CSV (ref):", refPath, 60);
        gd.addFileField("测量臂 CSV:", measPath, 60);
        gd.addFileField("时间轴 xlsx:", xlsxPath, 60);
        gd.addFileField("实物照片:", photoPath, 60);
        gd.addFileField("输出 PPTX:", outPath, 60);
        gd.addStringField("传播距离 L (mm):", lastDist, 12);
        gd.showDialog();
        if (gd.wasCanceled()) {
            return;
        }
        String lastRef = gd.getNextString();
        String lastMeas = gd.getNextString();
        String lastXlsx = gd.getNextString();
        lastPhoto = gd.getNextString();
        String lastOut = gd.getNextString();
        lastDist = gd.getNextString();

        File refCsv = new File(lastRef.trim());
        File measCsv = new File(lastMeas.trim());
        File xlsx = new File(lastXlsx.trim());
        File photo = lastPhoto.trim().isEmpty() ? null : new File(lastPhoto.trim());
        File out = new File(lastOut.trim());
        if (!refCsv.isFile() || !measCsv.isFile() || !xlsx.isFile()) {
            IJ.error("请检查输入文件", "参考臂 CSV / 测量臂 CSV / 时间轴 xlsx 均须为有效文件。");
            return;
        }
        if (photo != null && !photo.isFile()) {
            IJ.error("实物照片路径无效", photo.getAbsolutePath());
            return;
        }
        if (lastOut.trim().isEmpty()) {
            IJ.error("请填写输出 PPTX 路径。");
            return;
        }
        if (!out.getName().toLowerCase().endsWith(".pptx")) {
            out = new File(out.getParentFile(), out.getName() + ".pptx");
        }
        double distMm;
        try {
            distMm = parseDistanceMm(lastDist);
        } catch (Exception e) {
            IJ.error("传播距离无效", e.getMessage());
            return;
        }

        try {
            PhasePptCore.Report rep = generate(refCsv, measCsv, xlsx, out, distMm, photo);
            IJ.log("已生成 PPTX：" + out.getAbsolutePath()
                    + "（" + rep.totalSlides + " 页：封面/实物照片 + " + rep.phaseCount + " 阶段，放置 "
                    + rep.placedImages + " 张图"
                    + (rep.missing.isEmpty() ? "" : "，" + rep.missing.size() + " 个槽位留空")
                    + (distMm > 0 ? "，传播距离 " + distMm + " mm → urad" : "，um 模式") + "）");
        } catch (Exception e) {
            IJ.error("生成 PPTX 失败", e.getMessage() == null ? e.toString() : e.getMessage());
        }
    }

    /** 自动识别结果：参考臂 CSV、测量臂 CSV、时间轴 xlsx，以及歧义/缺失提示。 */
    public static final class Detected {
        public File refCsv;
        public File measCsv;
        public File xlsx;
        public File photo;
        public final List<String> notes = new ArrayList<>();

        public Detected(File refCsv, File measCsv, File xlsx) {
            this.refCsv = refCsv;
            this.measCsv = measCsv;
            this.xlsx = xlsx;
        }
    }

    private static File initialDir() {
        if (lastDir != null && lastDir.isDirectory()) {
            return lastDir;
        }
        File preferred = new File(System.getProperty("user.home"), "Desktop" + File.separator + "LinHua");
        if (preferred.isDirectory()) {
            return preferred;
        }
        return new File(System.getProperty("user.home"), "Desktop");
    }

    /** 默认输出：<测量臂 CSV 基名>测试结果.pptx（与数据同目录）。 */
    public static String defaultOutputPath(File measCsv) {
        if (measCsv == null) {
            return "";
        }
        File parent = measCsv.getAbsoluteFile().getParentFile();
        return new File(parent, stripExt(measCsv.getName()) + "测试结果.pptx").getAbsolutePath();
    }

    /**
     * 自动识别文件夹中的三个输入：
     * xlsx 取唯一/含「时间轴」或阶段列校验通过的；CSV 仅取合并格式，
     * 文件名含 ref/参考 者为参考臂，其余唯一者为测量臂；优先按 xlsx 阶段名的 8 位日期前缀筛选同批次 CSV。
     * 无法唯一确定时返回 null 并在 notes 中说明，由用户手选兜底。
     */
    public static Detected detect(File dir) throws Exception {
        if (dir == null || !dir.isDirectory()) {
            throw new Exception("文件夹无效：" + dir);
        }
        File[] all = dir.listFiles();
        if (all == null) {
            throw new Exception("无法读取文件夹：" + dir);
        }
        List<File> xlsxFiles = new ArrayList<>();
        List<File> csvFiles = new ArrayList<>();
        List<File> photoFiles = new ArrayList<>();
        for (File f : all) {
            if (!f.isFile() || f.isHidden()) {
                continue;
            }
            String n = f.getName();
            if (n.startsWith("~$") || n.startsWith(".")) {
                continue;
            }
            String low = n.toLowerCase();
            if (low.endsWith(".xlsx")) {
                xlsxFiles.add(f);
            } else if (low.endsWith(".csv") && isMergedBeamPointingCsv(f)) {
                csvFiles.add(f);
            } else if (isPhotoFile(f)) {
                photoFiles.add(f);
            }
        }
        Detected det = new Detected(null, null, null);
        File x = pickXlsx(xlsxFiles, det.notes);
        det.xlsx = x;

        String prefix = datePrefixOf(x);
        if (photoFiles.size() > 1 && prefix != null) {
            List<File> sameBatchPhoto = new ArrayList<>();
            for (File f : photoFiles) {
                if (f.getName().startsWith(prefix)) {
                    sameBatchPhoto.add(f);
                }
            }
            if (!sameBatchPhoto.isEmpty()) {
                photoFiles = sameBatchPhoto;
            }
        }
        if (photoFiles.size() == 1) {
            det.photo = photoFiles.get(0);
        } else if (photoFiles.size() > 1) {
            det.notes.add("\u591a\u4e2a\u5b9e\u7269\u7167\u7247\u5019\u9009\uff0c\u8bf7\u624b\u52a8\u9009\u62e9\u6216\u7559\u7a7a");
        }
        if (prefix != null) {
            List<File> sameBatch = new ArrayList<>();
            for (File f : csvFiles) {
                if (f.getName().startsWith(prefix)) {
                    sameBatch.add(f);
                }
            }
            if (!sameBatch.isEmpty()) {
                csvFiles = sameBatch;
            }
        }

        List<File> refCand = new ArrayList<>();
        List<File> measCand = new ArrayList<>();
        for (File f : csvFiles) {
            String n = f.getName();
            if (n.toLowerCase().contains("ref") || n.contains("参考")) {
                refCand.add(f);
            } else {
                measCand.add(f);
            }
        }
        if (refCand.size() == 1) {
            det.refCsv = refCand.get(0);
        } else if (refCand.size() > 1) {
            det.notes.add("多个文件名含 ref/参考 的 CSV，无法唯一确定参考臂");
            measCand.addAll(refCand);
        } else {
            det.notes.add("未找到文件名含 ref/参考 的 CSV，请手动选择参考臂");
        }
        if (measCand.size() == 1) {
            det.measCsv = measCand.get(0);
        } else if (measCand.size() > 1) {
            det.notes.add("多个候选测量臂 CSV，请手动选择");
        } else {
            det.notes.add("未找到候选测量臂 CSV，请手动选择");
        }
        return det;
    }

    /** 文件名含「实物照片」且为支持的常见位图格式。 */
    public static boolean isPhotoFile(File f) {
        if (f == null || !f.isFile()) {
            return false;
        }
        String n = f.getName().toLowerCase();
        if (!n.contains("\u5b9e\u7269\u7167\u7247")) {
            return false;
        }
        int d = n.lastIndexOf('.');
        return d > 0 && PHOTO_EXTS.contains(n.substring(d));
    }

    /** 照片字节与 PPTX 媒体扩展名：jpg/png 原样嵌入，其余常见格式转 PNG。 */
    public static final class PhotoData {
        public final byte[] bytes;
        public final String ext;

        public PhotoData(byte[] bytes, String ext) {
            this.bytes = bytes;
            this.ext = ext;
        }
    }

    /** 读取实物照片并给出 PPTX 可用的媒体字节（jpg/png 保持原字节，其余转 PNG）。 */
    public static PhotoData readPhotoData(File photo) throws Exception {
        if (photo == null || !photo.isFile()) {
            throw new Exception("实物照片文件无效：" + photo);
        }
        String low = photo.getName().toLowerCase();
        if (low.endsWith(".jpg") || low.endsWith(".jpeg")) {
            return new PhotoData(Files.readAllBytes(photo.toPath()), "jpeg");
        }
        if (low.endsWith(".png")) {
            return new PhotoData(Files.readAllBytes(photo.toPath()), "png");
        }
        BufferedImage img = ImageIO.read(photo);
        if (img == null) {
            throw new Exception("无法读取实物照片：" + photo.getAbsolutePath());
        }
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        if (!ImageIO.write(img, "png", bos)) {
            throw new Exception("无法将实物照片转换为 PNG：" + photo.getAbsolutePath());
        }
        return new PhotoData(bos.toByteArray(), "png");
    }

    private static File pickXlsx(List<File> files, List<String> notes) {
        if (files.isEmpty()) {
            notes.add("未找到 .xlsx 时间轴文件");
            return null;
        }
        if (files.size() == 1) {
            return files.get(0);
        }
        List<File> named = new ArrayList<>();
        for (File f : files) {
            String n = f.getName();
            if (n.contains("时间轴") || n.toLowerCase().contains("timeline") || n.toLowerCase().contains("phase")) {
                named.add(f);
            }
        }
        if (named.size() == 1) {
            return named.get(0);
        }
        List<File> valid = new ArrayList<>();
        for (File f : named.isEmpty() ? files : named) {
            try {
                if (!readXlsxIntervals(f).isEmpty()) {
                    valid.add(f);
                }
            } catch (Exception ignore) {
                // 非时间轴 xlsx，忽略
            }
        }
        if (valid.size() == 1) {
            return valid.get(0);
        }
        notes.add("多个 .xlsx 时间轴候选，请手动选择");
        return null;
    }

    private static String datePrefixOf(File xlsx) {
        if (xlsx == null) {
            return null;
        }
        try {
            List<String> names = PhasePptCore.readPhaseNames(xlsx);
            if (!names.isEmpty()) {
                Matcher m = DATE_PREFIX.matcher(names.get(0));
                if (m.find()) {
                    return m.group(1);
                }
            }
        } catch (Exception ignore) {
            // 回退到文件名前缀
        }
        Matcher m = DATE_PREFIX.matcher(xlsx.getName());
        return m.find() ? m.group(1) : null;
    }

    /** 仅检查前 30 行，避免读取整个大 CSV，判断是否为含日期时间戳的合并格式。 */
    private static boolean isMergedBeamPointingCsv(File f) {
        try (BufferedReader br = Files.newBufferedReader(f.toPath(), StandardCharsets.UTF_8)) {
            String line;
            for (int i = 0; i < 30 && (line = br.readLine()) != null; i++) {
                String s = line.startsWith("\uFEFF") ? line.substring(1) : line;
                if (SAMPLE_LINE.matcher(s.trim()).find()) {
                    return true;
                }
            }
        } catch (Exception ignore) {
            return false;
        }
        return false;
    }

    /** 解析传播距离(mm)：空串返回 0（um 模式），正数原样返回，其余报错。 */
    public static double parseDistanceMm(String s) throws Exception {
        String t = s == null ? "" : s.trim();
        if (t.isEmpty()) {
            return 0;
        }
        double v = Double.parseDouble(t);
        if (!Double.isFinite(v) || v <= 0) {
            throw new Exception("传播距离须为空或正数(mm)。");
        }
        return v;
    }

    /** Excel 日期序列号（1899-12-30 基准）→ 与 BeamPointingCore 一致的绝对秒。 */
    public static double excelSerialToAbsSeconds(String serial) throws Exception {
        double v = Double.parseDouble(serial.trim());
        if (!Double.isFinite(v)) {
            throw new Exception("无效 Excel 时间序列号：" + serial);
        }
        return (v - EXCEL_EPOCH_SERIAL) * 86400.0;
    }

    /** 读取时间轴 xlsx：A 列开始、B 列结束（Excel 日期序列号），C 列阶段名。 */
    public static List<BeamPointingPhaseCompare_.PhaseInterval> readXlsxIntervals(File xlsx) throws Exception {
        List<List<String>> rows = XlsxReader.read(xlsx);
        List<BeamPointingPhaseCompare_.PhaseInterval> out = new ArrayList<>();
        for (List<String> row : rows) {
            if (row.size() < 3) {
                continue;
            }
            String a = row.get(0) == null ? "" : row.get(0).trim();
            String b = row.get(1) == null ? "" : row.get(1).trim();
            String name = row.get(2) == null ? "" : row.get(2).trim();
            if (name.isEmpty() || a.isEmpty() || b.isEmpty()
                    || name.equals("阶段名称") || name.equals("阶段")
                    || a.startsWith("开始") || a.equalsIgnoreCase("start")) {
                continue;
            }
            double start = excelSerialToAbsSeconds(a);
            double end = excelSerialToAbsSeconds(b);
            if (!(end > start)) {
                throw new Exception("阶段「" + name + "」的结束时间必须晚于开始时间。");
            }
            out.add(new BeamPointingPhaseCompare_.PhaseInterval(start, end, name));
        }
        if (out.isEmpty()) {
            throw new Exception("时间轴 xlsx 中未找到有效阶段（A/B 列为时间、C 列为阶段名）。");
        }
        return out;
    }

    /** 把 Data 按绝对时间窗口 [a, b) 切片（与 BeamPointingPhaseDiff_.sliceData 一致）。 */
    static BeamPointingCore.Data sliceData(BeamPointingCore.Data d, double a, double b) {
        List<BeamPointingCore.Sample> sl = BeamPointingCore.slicePhase(d.samples, d.absStart, a, b);
        double rms = sl.isEmpty() ? Double.NaN : BeamPointingCore.centroidRmsUm(sl);
        return new BeamPointingCore.Data(sl, d.stats, rms, d.absStart);
    }

    /** 测量臂 CSV 基名中下划线前 6 位 YYMMDD 或 8 位 YYYYMMDD → "yyyy-MM-dd"（无则空串）。 */
    public static String coverDateOf(String measBase) {
        int u = measBase.indexOf('_');
        String d = u > 0 ? measBase.substring(0, u) : "";
        if (d.matches("\\d{8}")) {
            return d.substring(0, 4) + "-" + d.substring(4, 6) + "-" + d.substring(6, 8);
        }
        if (d.matches("\\d{6}")) {
            return "20" + d.substring(0, 2) + "-" + d.substring(2, 4) + "-" + d.substring(4, 6);
        }
        return "";
    }

    /** 测量臂 CSV 基名中下划线后的部分（无下划线则取全名）。 */
    public static String titlePartOf(String measBase) {
        int u = measBase.indexOf('_');
        return u > 0 ? measBase.substring(u + 1) : measBase;
    }

    public static String coverTitleOf(String measBase) {
        return titlePartOf(measBase) + "\u6d4b\u8bd5\u7ed3\u679c";
    }

    /** 照片页标题：<下划线后部分>实物照片（传播距离<distMm>mm）；distMm<=0 时省略括号。 */
    public static String photoTitleOf(String measBase, double distMm) {
        String s = titlePartOf(measBase) + "\u5b9e\u7269\u7167\u7247";
        if (distMm > 0) {
            String v = distMm == Math.rint(distMm) ? String.valueOf((long) distMm) : String.valueOf(distMm);
            s += "\uff08\u4f20\u64ad\u8ddd\u79bb" + v + "mm\uff09";
        }
        return s;
    }

    /** 把时间轴绝对秒转为模板表格的 "yyyy/MM/dd HH:mm" 三列文本。 */
    public static List<String[]> timelineRows(List<BeamPointingPhaseCompare_.PhaseInterval> intervals) {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm");
        List<String[]> rows = new ArrayList<>();
        for (BeamPointingPhaseCompare_.PhaseInterval iv : intervals) {
            rows.add(new String[]{
                LocalDateTime.ofEpochSecond(Math.round(iv.start), 0, ZoneOffset.UTC).format(fmt),
                LocalDateTime.ofEpochSecond(Math.round(iv.end), 0, ZoneOffset.UTC).format(fmt),
                iv.name
            });
        }
        return rows;
    }

    /** 起始进度行（纯文本，便于单测）。 */
    public static String startLine(int phaseCount, double distMm) {
        String mode = distMm > 0 ? ("传播距离 " + distMm + " mm → urad") : "um 模式";
        return "开始生成 PPTX：共 " + phaseCount + " 个阶段（" + mode + "）";
    }

    /** 单阶段进度行（纯文本，便于单测）。 */
    public static String progressLine(int done, int total, String phase, int placed) {
        return "[" + done + "/" + total + "] " + phase + "：已渲染 "
                + placed + "/" + PhasePptCore.SLOT_COUNT + " 图"
                + (placed >= PhasePptCore.SLOT_COUNT ? ""
                        : "，" + (PhasePptCore.SLOT_COUNT - placed) + " 槽位留空");
    }

    /** 统计某阶段已放入内存 PNG 映射的槽位数。 */
    public static int countPlaced(Map<String, byte[]> pngs, String phase) {
        int n = 0;
        for (int i = 0; i < PhasePptCore.SLOT_COUNT; i++) {
            if (pngs.containsKey(PhasePptCore.pngFileName(
                    phase, PhasePptCore.PREFIXES[i], PhasePptCore.VIEWS[i]))) {
                n++;
            }
        }
        return n;
    }

    /** 一键生成：从 CSV + 时间轴直接渲染并排版为 PPTX；无中间 PNG 文件。 */
    public static PhasePptCore.Report generate(File refCsv, File measCsv, File xlsx, File out, double distMm) throws Exception {
        return generate(refCsv, measCsv, xlsx, out, distMm, null);
    }

    /** 一键生成（含可选实物照片）。 */
    public static PhasePptCore.Report generate(File refCsv, File measCsv, File xlsx, File out,
                                              double distMm, File photo) throws Exception {
        BeamPointingCore.Data ref = BeamPointingCore.load(refCsv.getAbsolutePath());
        BeamPointingCore.Data meas = BeamPointingCore.load(measCsv.getAbsolutePath());
        String refName = stripExt(refCsv.getName());
        String measName = stripExt(measCsv.getName());
        List<BeamPointingPhaseCompare_.PhaseInterval> intervals = readXlsxIntervals(xlsx);
        List<String> phaseNames = new ArrayList<>();
        for (BeamPointingPhaseCompare_.PhaseInterval iv : intervals) {
            phaseNames.add(iv.name);
        }

        Color[] colors = PlotUtil.assignColors(2);
        BeamPointingCompareRender compRender = new BeamPointingCompareRender(new ArrayList<>());
        compRender.setAlignCenter(false);
        compRender.setDistanceMm(distMm);
        compRender.setResultsTableEnabled(false); // 一键链路不弹 Compare 结果表
        BeamPointingDiffRender diffRender = new BeamPointingDiffRender(null);
        diffRender.setDistance(distMm);
        diffRender.setStatsWindowEnabled(false); // 一键链路不弹差分统计 TextWindow

        IJ.log(startLine(intervals.size(), distMm));
        Map<String, byte[]> pngs = new HashMap<>();
        int step = 0;
        for (BeamPointingPhaseCompare_.PhaseInterval iv : intervals) {
            BeamPointingCore.Data rs = sliceData(ref, iv.start, iv.end);
            BeamPointingCore.Data ms = sliceData(meas, iv.start, iv.end);

            // PhaseComp：参考臂 + 测量臂两序列叠加（与 BeamPointingPhaseCompare_ 一致）
            List<BeamPointingCompareRender.SeriesView> views = new ArrayList<>();
            addView(views, refName, colors[0], rs);
            addView(views, measName, colors[1], ms);
            if (!views.isEmpty()) {
                compRender.rebind(views);
                compRender.setPhaseLabel(iv.name);
                byte[][] c = compRender.renderToPngBytes();
                putViews(pngs, "PhaseComp", iv.name, c);
            }

            // PhaseDiff：k=1 逐点差分、corr<0.3 告警、缺口 NaN（复用 BeamPointingDiffRender.compute）
            if (!rs.samples.isEmpty() && !ms.samples.isEmpty()) {
                try {
                    BeamPointingDiffRender.DiffResult r =
                            BeamPointingDiffRender.compute(rs, ms, refName, measName);
                    if (!r.validSamples.isEmpty()) {
                        diffRender.rebind(r);
                        diffRender.setPhaseLabel(iv.name);
                        byte[][] d = diffRender.renderToPngBytes();
                        putViews(pngs, "PhaseDiff", iv.name, d);
                    }
                } catch (Exception ignore) {
                    // 该阶段对应槽位留空，由最终报告的 missing 清单体现
                }
            }
            IJ.log(progressLine(++step, intervals.size(), iv.name, countPlaced(pngs, iv.name)));
        }
        PhasePptCore.Deck deck = new PhasePptCore.Deck(phaseNames, pngs);
        deck.includeFrontPages = true;
        deck.coverDate = coverDateOf(measName);
        deck.coverTitle = coverTitleOf(measName);
        deck.photoTitle = photoTitleOf(measName, distMm);
        deck.timelineRows = timelineRows(intervals);
        if (photo != null && photo.isFile()) {
            PhotoData pd = readPhotoData(photo);
            deck.photoExt = pd.ext;
            deck.photoBytes = pd.bytes;
        }
        return PhasePptCore.build(deck, out);
    }

    private static void addView(List<BeamPointingCompareRender.SeriesView> views, String name,
                                Color color, BeamPointingCore.Data data) {
        if (data.samples.isEmpty()) {
            return;
        }
        double[] st = BeamPointingCore.centroidStats(data.samples);
        views.add(new BeamPointingCompareRender.SeriesView(name, color, data.samples,
                st[0], st[1], st[2], st[3]));
    }

    private static void putViews(Map<String, byte[]> pngs, String prefix, String phase, byte[][] bytes) {
        for (int k = 0; k < 3; k++) {
            pngs.put(PhasePptCore.pngFileName(phase, prefix, PhasePptCore.VIEWS[k]), bytes[k]);
        }
    }

    private static String stripExt(String n) {
        int d = n.lastIndexOf('.');
        return d > 0 ? n.substring(0, d) : n;
    }
}
