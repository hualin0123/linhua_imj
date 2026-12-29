package com.linhua.plot;

import com.linhua.ppt.PhasePptCore;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * 「CSV + 时间轴 xlsx → PPTX」一键链路的纯逻辑合成数据单测（无 ImageJ GUI / 无真实 CSV）。
 * 覆盖 Excel 序列号时间坐标、传播距离解析、阶段区间与切片、内存 PNG 字节排版与缺图留空。
 */
public class BeamPointingDataToPptxTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void excelSerialMatchesBeamPointingAbsoluteSeconds() throws Exception {
        double expected = BeamPointingCore.ymdToDays(2026, 12, 25) * 86400.0
                + 9 * 3600 + 8 * 60;
        assertEquals(expected, BeamPointingDataToPptx_.excelSerialToAbsSeconds("46381.380555555559"), 0.001);
    }

    @Test
    public void parseDistanceMmAcceptsEmptyAndPositiveOnly() throws Exception {
        assertEquals(0, BeamPointingDataToPptx_.parseDistanceMm(""), 0);
        assertEquals(0, BeamPointingDataToPptx_.parseDistanceMm("  "), 0);
        assertEquals(1200.5, BeamPointingDataToPptx_.parseDistanceMm("1200.5"), 1e-9);
        for (String bad : Arrays.asList("0", "-5", "abc")) {
            try {
                BeamPointingDataToPptx_.parseDistanceMm(bad);
                fail("should reject " + bad);
            } catch (Exception expected) {
                // 预期拒绝
            }
        }
    }

    @Test
    public void readXlsxIntervalsUsesColumnAandBAsAbsoluteSeconds() throws Exception {
        double t1 = BeamPointingCore.ymdToDays(2026, 12, 25) * 86400.0 + 9 * 3600;
        double t2 = t1 + 1800;
        double t3 = t2 + 3600;
        File xlsx = writeTimelineXlsx(tmp.getRoot(),
                Arrays.asList(new String[]{String.valueOf(t1 / 86400.0 + 25569), String.valueOf(t2 / 86400.0 + 25569), "P1_室温"},
                        new String[]{String.valueOf(t2 / 86400.0 + 25569), String.valueOf(t3 / 86400.0 + 25569), "P2_降温"}));
        List<BeamPointingPhaseCompare_.PhaseInterval> ivs = BeamPointingDataToPptx_.readXlsxIntervals(xlsx);
        assertEquals(2, ivs.size());
        assertEquals("P1_室温", ivs.get(0).name);
        assertEquals(t1, ivs.get(0).start, 0.001);
        assertEquals(t2, ivs.get(0).end, 0.001);
        assertEquals("P2_降温", ivs.get(1).name);
        assertEquals(t3, ivs.get(1).end, 0.001);
    }

    @Test
    public void sliceDataRebasesPhaseRelativeTime() {
        double absStart = BeamPointingCore.ymdToDays(2026, 12, 25) * 86400.0;
        List<BeamPointingCore.Sample> samples = new ArrayList<>();
        samples.add(sample(-10, 1, 1));
        samples.add(sample(5, 2, 2));
        samples.add(sample(25, 3, 3));
        samples.add(sample(60, 4, 4));
        BeamPointingCore.Data d = new BeamPointingCore.Data(
                samples, new ArrayList<>(), 0, absStart);

        BeamPointingCore.Data slice = BeamPointingDataToPptx_.sliceData(d, absStart + 10, absStart + 70);
        assertEquals(2, slice.samples.size());
        assertEquals(15, slice.samples.get(0).t, 1e-9); // 25-10
        assertEquals(3, slice.samples.get(0).x, 1e-9);
        assertEquals(50, slice.samples.get(1).t, 1e-9); // 60-10
        assertEquals(Math.sqrt(0.5), slice.rms, 1e-9); // 绕质心 RMS（2 点 (2,2),(3,3)）
    }

    @Test
    public void inMemoryPngBuildLeavesMissingSlotsEmpty() throws Exception {
        List<String> phases = Arrays.asList("261226_Ctrl1_室温(加热片关)", "261226_Xtal1_降温");
        Map<String, byte[]> pngs = new HashMap<>();
        byte[] tiny = tinyPngBytes();
        for (int i = 0; i < PhasePptCore.SLOT_COUNT; i++) {
            pngs.put(PhasePptCore.pngFileName(phases.get(0), PhasePptCore.PREFIXES[i], PhasePptCore.VIEWS[i]), tiny);
        }
        for (int i = 0; i < 3; i++) {
            pngs.put(PhasePptCore.pngFileName(phases.get(1), PhasePptCore.PREFIXES[i], PhasePptCore.VIEWS[i]), tiny);
        }
        File out = new File(tmp.getRoot(), "inmemory.pptx");
        PhasePptCore.Report rep = PhasePptCore.build(phases, pngs, out);

        assertEquals(2, rep.phaseCount);
        assertEquals(9, rep.placedImages);
        assertEquals(3, rep.missing.size());
        assertTrue(out.isFile());
        try (ZipFile zf = new ZipFile(out)) {
            int media = 0;
            java.util.Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                if (en.nextElement().getName().startsWith("ppt/media/")) {
                    media++;
                }
            }
            assertEquals(9, media);
            assertNotNull(zf.getEntry("ppt/slideMasters/slideMaster1.xml"));
        }
        String slide2 = readEntry(out, "ppt/slides/slide2.xml");
        assertEquals("3 pictures on slide 2", 3, count(slide2, "<p:pic>"));
        assertTrue(slide2.contains(phases.get(1)));
    }

    @Test
    public void detectIdentifiesRefMeasXlsxAndDefaultOutputName() throws Exception {
        File dir = tmp.newFolder("data");
        double t1 = BeamPointingCore.ymdToDays(2026, 12, 25) * 86400.0 + 9 * 3600;
        writeTimelineXlsx(dir, "261226_\u6d4b\u8bd5\u65f6\u95f4\u8f74.xlsx",
                java.util.Collections.singletonList(new String[]{String.valueOf(t1 / 86400.0 + 25569),
                        String.valueOf((t1 + 1800) / 86400.0 + 25569), "261226_Ctrl1_\u5ba4\u6e29"}));
        File ref = writeMergedCsv(new File(dir, "261226-ref.csv"));
        File meas = writeMergedCsv(new File(dir, "261226_V4\u51b7\u5934.csv"));
        write(new File(dir, "261226_x.csv"),
                "Date,\u65f6\u95f4,\u8d28\u5fc3X\u8f74\u5750\u6807 \u03bcm\n2026-12-25,09:08:52.607,1.44966\n");
        write(new File(dir, "~$261226_\u6d4b\u8bd5\u65f6\u95f4\u8f74.xlsx"), "temp");
        write(new File(dir, "readme.txt"), "notes");
        File photo = write(new File(dir, "261226_\u5b9e\u7269\u7167\u7247.jpg"), "jpg-bytes");

        BeamPointingDataToPptx_.Detected det = BeamPointingDataToPptx_.detect(dir);
        assertEquals(ref.getName(), det.refCsv.getName());
        assertEquals(meas.getName(), det.measCsv.getName());
        assertEquals("261226_\u6d4b\u8bd5\u65f6\u95f4\u8f74.xlsx", det.xlsx.getName());
        assertEquals(photo.getName(), det.photo.getName());
        assertTrue("no ambiguity", det.notes.isEmpty());
        String out = BeamPointingDataToPptx_.defaultOutputPath(det.measCsv);
        assertTrue("output naming", out.endsWith("261226_V4\u51b7\u5934\u6d4b\u8bd5\u7ed3\u679c.pptx"));
        assertEquals(dir.getAbsolutePath(), new File(out).getParent());
    }

    @Test
    public void detectAcceptsCommonPhotoFormatsAndPrefersSameDatePrefix() throws Exception {
        File dir = tmp.newFolder("photo-formats");
        double t1 = BeamPointingCore.ymdToDays(2026, 12, 25) * 86400.0 + 9 * 3600;
        writeTimelineXlsx(dir, "261226_\u6d4b\u8bd5\u65f6\u95f4\u8f74.xlsx",
                java.util.Collections.singletonList(new String[]{String.valueOf(t1 / 86400.0 + 25569),
                        String.valueOf((t1 + 1800) / 86400.0 + 25569), "261226_Ctrl1_\u5ba4\u6e29"}));
        writeMergedCsv(new File(dir, "261226-ref.csv"));
        writeMergedCsv(new File(dir, "261226_V4\u51b7\u5934.csv"));
        File chosen = write(new File(dir, "261226_\u5b9e\u7269\u7167\u7247.png"), "png-bytes");
        write(new File(dir, "261225_\u5b9e\u7269\u7167\u7247.bmp"), "bmp-bytes");
        File tiff = write(new File(dir, "261225_\u5b9e\u7269\u7167\u7247.tiff"), "tiff-bytes");
        File gif = write(new File(dir, "261225_\u5b9e\u7269\u7167\u7247.gif"), "gif-bytes");
        write(new File(dir, "261226_\u8bf4\u660e.txt"), "not a photo");

        BeamPointingDataToPptx_.Detected det = BeamPointingDataToPptx_.detect(dir);
        assertEquals(chosen.getName(), det.photo.getName());
        assertTrue(BeamPointingDataToPptx_.isPhotoFile(new File(dir, "261225_\u5b9e\u7269\u7167\u7247.bmp")));
        assertTrue(BeamPointingDataToPptx_.isPhotoFile(tiff));
        assertTrue(BeamPointingDataToPptx_.isPhotoFile(gif));
        assertTrue(!BeamPointingDataToPptx_.isPhotoFile(new File(dir, "261226_\u8bf4\u660e.txt")));
    }

    @Test
    public void readPhotoDataPassesThroughJpegPngAndConvertsOtherFormats() throws Exception {
        BufferedImage img = new BufferedImage(3, 2, BufferedImage.TYPE_INT_RGB);
        img.setRGB(0, 0, 0xFF0000);
        File png = new File(tmp.getRoot(), "\u5b9e\u7269\u7167\u7247.png");
        assertTrue(ImageIO.write(img, "png", png));
        BeamPointingDataToPptx_.PhotoData pdPng = BeamPointingDataToPptx_.readPhotoData(png);
        assertEquals("png", pdPng.ext);
        assertArrayEquals(Files.readAllBytes(png.toPath()), pdPng.bytes);

        File jpg = new File(tmp.getRoot(), "\u5b9e\u7269\u7167\u7247.jpg");
        assertTrue(ImageIO.write(img, "jpg", jpg));
        BeamPointingDataToPptx_.PhotoData pdJpg = BeamPointingDataToPptx_.readPhotoData(jpg);
        assertEquals("jpeg", pdJpg.ext);
        assertArrayEquals(Files.readAllBytes(jpg.toPath()), pdJpg.bytes);

        for (String format : Arrays.asList("bmp", "gif", "tiff")) {
            File f = new File(tmp.getRoot(), "\u5b9e\u7269\u7167\u7247." + format);
            assertTrue(ImageIO.write(img, format, f));
            BeamPointingDataToPptx_.PhotoData pd = BeamPointingDataToPptx_.readPhotoData(f);
            assertEquals("png", pd.ext);
            BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(pd.bytes));
            assertNotNull(decoded);
            assertEquals(3, decoded.getWidth());
            assertEquals(2, decoded.getHeight());
        }
    }

    @Test
    public void detectReportsAmbiguityInsteadOfGuessing() throws Exception {
        File dir = tmp.newFolder("ambiguous");
        double t1 = BeamPointingCore.ymdToDays(2026, 12, 25) * 86400.0 + 9 * 3600;
        writeTimelineXlsx(dir, "261226_\u6d4b\u8bd5\u65f6\u95f4\u8f74.xlsx",
                java.util.Collections.singletonList(new String[]{String.valueOf(t1 / 86400.0 + 25569),
                        String.valueOf((t1 + 1800) / 86400.0 + 25569), "261226_P1"}));
        writeMergedCsv(new File(dir, "261226-ref.csv"));
        writeMergedCsv(new File(dir, "261226_\u53c2\u8003\u81c2.csv"));
        writeMergedCsv(new File(dir, "261226_V4\u51b7\u5934.csv"));

        BeamPointingDataToPptx_.Detected det = BeamPointingDataToPptx_.detect(dir);
        assertEquals(null, det.refCsv);
        assertEquals(null, det.measCsv);
        assertNotNull(det.xlsx);
        assertTrue(det.notes.stream().anyMatch(s -> s.contains("ref/\u53c2\u8003")));
        assertTrue(det.notes.stream().anyMatch(s -> s.contains("\u6d4b\u91cf\u81c2")));
    }

    @Test
    public void frontPageTextsAndTimelineFormatting() {
        String base = "261226_V4\u51b7\u5934";
        assertEquals("2026-12-26", BeamPointingDataToPptx_.coverDateOf(base));
        assertEquals("V4\u51b7\u5934", BeamPointingDataToPptx_.titlePartOf(base));
        assertEquals("V4\u51b7\u5934\u6d4b\u8bd5\u7ed3\u679c", BeamPointingDataToPptx_.coverTitleOf(base));
        assertEquals("V4\u51b7\u5934\u5b9e\u7269\u7167\u7247\uff08\u4f20\u64ad\u8ddd\u79bb825mm\uff09",
                BeamPointingDataToPptx_.photoTitleOf(base, 825));
        assertEquals("V4\u51b7\u5934\u5b9e\u7269\u7167\u7247", BeamPointingDataToPptx_.photoTitleOf(base, 0));

        double t1 = BeamPointingCore.ymdToDays(2026, 12, 25) * 86400.0 + 9 * 3600 + 8 * 60;
        List<BeamPointingPhaseCompare_.PhaseInterval> ivs = java.util.Collections.singletonList(
                new BeamPointingPhaseCompare_.PhaseInterval(t1, t1 + 1200, "261226_Ctrl1_\u5ba4\u6e29"));
        List<String[]> rows = BeamPointingDataToPptx_.timelineRows(ivs);
        assertEquals(1, rows.size());
        assertEquals("2026/12/25 09:08", rows.get(0)[0]);
        assertEquals("2026/12/25 09:28", rows.get(0)[1]);
        assertEquals("261226_Ctrl1_\u5ba4\u6e29", rows.get(0)[2]);
    }

    @Test
    public void progressLinesAndSlotCounting() throws Exception {
        assertEquals("开始生成 PPTX：共 8 个阶段（um 模式）",
                BeamPointingDataToPptx_.startLine(8, 0));
        assertEquals("开始生成 PPTX：共 8 个阶段（传播距离 825.0 mm → urad）",
                BeamPointingDataToPptx_.startLine(8, 825));
        assertEquals("[3/8] 261226_Ctrl1_\u5ba4\u6e29\uff1a\u5df2\u6e32\u67d3 6/6 \u56fe",
                BeamPointingDataToPptx_.progressLine(3, 8, "261226_Ctrl1_\u5ba4\u6e29", 6));
        assertEquals("[4/8] 261226_Xtal1_\u964d\u6e29\uff1a\u5df2\u6e32\u67d3 3/6 \u56fe\uff0c3 \u69fd\u4f4d\u7559\u7a7a",
                BeamPointingDataToPptx_.progressLine(4, 8, "261226_Xtal1_\u964d\u6e29", 3));

        String phase = "261226_Ctrl1_\u5ba4\u6e29";
        Map<String, byte[]> pngs = new HashMap<>();
        byte[] tiny = tinyPngBytes();
        for (int i = 0; i < 3; i++) {
            pngs.put(PhasePptCore.pngFileName(phase, PhasePptCore.PREFIXES[i], PhasePptCore.VIEWS[i]), tiny);
        }
        assertEquals(3, BeamPointingDataToPptx_.countPlaced(pngs, phase));
        assertEquals(0, BeamPointingDataToPptx_.countPlaced(pngs, "other"));
        for (int i = 3; i < PhasePptCore.SLOT_COUNT; i++) {
            pngs.put(PhasePptCore.pngFileName(phase, PhasePptCore.PREFIXES[i], PhasePptCore.VIEWS[i]), tiny);
        }
        assertEquals(6, BeamPointingDataToPptx_.countPlaced(pngs, phase));
    }

    @Test
    public void deckWithFrontPagesBuildsCoverPhotoAndPhases() throws Exception {
        List<String> phases = Arrays.asList("261226_Ctrl1_\u5ba4\u6e29", "261226_Xtal1_\u964d\u6e29");
        Map<String, byte[]> pngs = new HashMap<>();
        byte[] tiny = tinyPngBytes();
        for (String ph : phases) {
            for (int i = 0; i < PhasePptCore.SLOT_COUNT; i++) {
                pngs.put(PhasePptCore.pngFileName(ph, PhasePptCore.PREFIXES[i], PhasePptCore.VIEWS[i]), tiny);
            }
        }
        byte[] photo = tinyPngBytes(); // 用 PNG 字节测试照片媒体（jpeg 走相同逻辑）
        PhasePptCore.Deck deck = new PhasePptCore.Deck(phases, pngs);
        deck.includeFrontPages = true;
        deck.coverDate = "2026-12-26";
        deck.coverTitle = "V4\u51b7\u5934\u6d4b\u8bd5\u7ed3\u679c";
        deck.photoTitle = "V4\u51b7\u5934\u5b9e\u7269\u7167\u7247\uff08\u4f20\u64ad\u8ddd\u79bb825mm\uff09";
        deck.photoBytes = photo;
        deck.photoExt = "png";
        deck.timelineRows = Arrays.asList(
                new String[]{"2026/12/25 09:08", "2026/12/25 09:28", phases.get(0)},
                new String[]{"2026/12/25 09:28", "2026/12/25 10:00", phases.get(1)});
        File out = new File(tmp.getRoot(), "deck.pptx");
        PhasePptCore.Report rep = PhasePptCore.build(deck, out);

        assertEquals(2, rep.phaseCount);
        assertEquals(4, rep.totalSlides);
        assertEquals(12, rep.placedImages);
        String s1 = readEntry(out, "ppt/slides/slide1.xml");
        assertTrue(s1.contains("2026-12-26"));
        assertTrue(s1.contains("V4\u51b7\u5934\u6d4b\u8bd5\u7ed3\u679c"));
        String s2 = readEntry(out, "ppt/slides/slide2.xml");
        assertTrue(s2.contains("V4\u51b7\u5934\u5b9e\u7269\u7167\u7247\uff08\u4f20\u64ad\u8ddd\u79bb825mm\uff09"));
        assertTrue(s2.contains("2026/12/25 09:08"));
        assertTrue(s2.contains("2026/12/25 10:00"));
        assertEquals("2 table rows", 2, count(s2, "<a:tr "));
        assertTrue("photo rel", readEntry(out, "ppt/slides/_rels/slide2.xml.rels").contains("../media/image1.png"));
        assertTrue("phase slide 3", readEntry(out, "ppt/slides/slide3.xml").contains(phases.get(0)));
        assertTrue("phase slide 4", readEntry(out, "ppt/slides/slide4.xml").contains(phases.get(1)));
        try (ZipFile zf = new ZipFile(out)) {
            assertNotNull("master", zf.getEntry("ppt/slideMasters/slideMaster1.xml"));
        }
    }

    private static File writeMergedCsv(File f) throws Exception {
        write(f, "\u8d77\u59cb\u65f6\u95f4,Fri Dec 25 09:08:52 2026\n"
                + "\"2026-12-25, 09:08:52.607\",1.44966,-1.52441,1.48751\n"
                + "\"2026-12-25, 09:08:53.705\",0.646655,-2.72139,1.97789\n");
        return f;
    }

    private static File write(File f, String content) throws Exception {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
        return f;
    }

    private static BeamPointingCore.Sample sample(double t, double x, double y) {
        BeamPointingCore.Sample s = new BeamPointingCore.Sample();
        s.t = t;
        s.x = x;
        s.y = y;
        s.r = Math.hypot(x, y);
        return s;
    }

    private static byte[] tinyPngBytes() throws Exception {
        BufferedImage img = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ImageIO.write(img, "png", bos);
        return bos.toByteArray();
    }

    private static File writeTimelineXlsx(File dir, List<String[]> rows) throws Exception {
        return writeTimelineXlsx(dir, "timeline.xlsx", rows);
    }

    private static File writeTimelineXlsx(File dir, String name, List<String[]> rows) throws Exception {
        File xlsx = new File(dir, name);
        StringBuilder ss = new StringBuilder();
        ss.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                .append("<sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" count=\"")
                .append(rows.size()).append("\" uniqueCount=\"").append(rows.size()).append("\">");
        StringBuilder sheet = new StringBuilder();
        sheet.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                .append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
        // 第一行表头（应被跳过）
        sheet.append("<row r=\"1\"><c r=\"A1\"><v>开始</v></c><c r=\"B1\"><v>结束</v></c>"
                + "<c r=\"C1\" t=\"s\"><v>0</v></c></row>");
        ss.append("<si><t>阶段名称</t></si>");
        for (int i = 0; i < rows.size(); i++) {
            String[] r = rows.get(i);
            int rr = i + 2;
            ss.append("<si><t>").append(r[2]).append("</t></si>");
            sheet.append("<row r=\"").append(rr).append("\"><c r=\"A").append(rr).append("\"><v>")
                    .append(r[0]).append("</v></c><c r=\"B").append(rr).append("\"><v>")
                    .append(r[1]).append("</v></c><c r=\"C").append(rr)
                    .append("\" t=\"s\"><v>").append(i + 1).append("</v></c></row>");
        }
        ss.append("</sst>");
        sheet.append("</sheetData></worksheet>");
        try (ZipOutputStream zout = new ZipOutputStream(new FileOutputStream(xlsx))) {
            zout.putNextEntry(new ZipEntry("xl/sharedStrings.xml"));
            zout.write(ss.toString().getBytes(StandardCharsets.UTF_8));
            zout.closeEntry();
            zout.putNextEntry(new ZipEntry("xl/worksheets/sheet1.xml"));
            zout.write(sheet.toString().getBytes(StandardCharsets.UTF_8));
            zout.closeEntry();
        }
        return xlsx;
    }

    private static String readEntry(File zip, String name) throws Exception {
        try (ZipFile zf = new ZipFile(zip)) {
            ZipEntry e = zf.getEntry(name);
            assertNotNull(name, e);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            try (java.io.InputStream in = zf.getInputStream(e)) {
                int n;
                while ((n = in.read(buf)) >= 0) {
                    bos.write(buf, 0, n);
                }
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static int count(String s, String sub) {
        int c = 0, i = 0;
        while ((i = s.indexOf(sub, i)) >= 0) {
            c++;
            i += sub.length();
        }
        return c;
    }
}
