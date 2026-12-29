package com.linhua.ppt;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * 分阶段结果排版 PPTX 的纯逻辑合成数据单测（无需 ImageJ / 真实数据）。
 * 覆盖 VERIFICATION.md §2/§7 中「含非平凡计算的纯函数 + IO 往返」要求。
 */
public class PhasePptCoreTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void sanitizeMatchesPhaseExporters() {
        assertEquals("261226_Ctrl1_室温_加热片关_",
                PhasePptCore.sanitize("261226_Ctrl1_室温(加热片关)"));
        assertEquals("261226_all_C1-C2-X1-X2-X3-X6-X7",
                PhasePptCore.sanitize("261226_all_C1-C2-X1-X2-X3-X6-X7"));
        assertEquals("P1", PhasePptCore.sanitize("P1"));
    }

    @Test
    public void pngFileNameIsExact() {
        assertEquals("PhaseComp_261226_Ctrl1_室温_加热片关__offsetX.png",
                PhasePptCore.pngFileName("261226_Ctrl1_室温(加热片关)", "PhaseComp", "offsetX"));
        assertEquals("PhaseDiff_261226_all_C1-C2-X1-X2-X3-X6-X7_scatter.png",
                PhasePptCore.pngFileName("261226_all_C1-C2-X1-X2-X3-X6-X7", "PhaseDiff", "scatter"));
    }

    @Test
    public void findPngsLeavesMissingSlotsNull() throws Exception {
        File dir = tmp.newFolder("pngs");
        String phase = "261226_Xtal1_降温";
        for (int i = 0; i < PhasePptCore.SLOT_COUNT; i++) {
            if (i == 4) {
                continue; // 故意缺 PhaseDiff offsetX
            }
            writeTinyPng(new File(dir, PhasePptCore.pngFileName(
                    phase, PhasePptCore.PREFIXES[i], PhasePptCore.VIEWS[i])));
        }
        File[] found = PhasePptCore.findPngs(dir, phase);
        assertEquals(6, found.length);
        for (int i = 0; i < 6; i++) {
            if (i == 4) {
                assertNull(found[i]);
            } else {
                assertNotNull("slot " + i, found[i]);
            }
        }
    }

    @Test
    public void escapeXmlHandlesSpecialAndIllegalChars() {
        assertEquals("&amp;&lt;&gt;&quot;&apos;P1", PhasePptCore.escapeXml("&<>\"'P1"));
        assertEquals("AB", PhasePptCore.escapeXml("A\u0001B"));
    }

    @Test
    public void readPhaseNamesFromSyntheticXlsx() throws Exception {
        File xlsx = writeSyntheticXlsx(tmp.getRoot(),
                Arrays.asList("261226_Ctrl1_室温(加热片关)", "261226_Xtal1_降温", "261226_all_C1-C2-X1-X2-X3-X6-X7"));
        List<String> names = PhasePptCore.readPhaseNames(xlsx);
        assertEquals(3, names.size());
        assertEquals("261226_Ctrl1_室温(加热片关)", names.get(0));
        assertEquals("261226_Xtal1_降温", names.get(1));
        assertEquals("261226_all_C1-C2-X1-X2-X3-X6-X7", names.get(2));
    }

    @Test
    public void buildProducesValidPackageStructure() throws Exception {
        File pngDir = tmp.newFolder("allPng");
        List<String> phases = Arrays.asList("261226_Ctrl1_室温(加热片关)", "261226_Xtal1_降温");
        for (String phase : phases) {
            writeAllSix(pngDir, phase);
        }
        File out = new File(tmp.getRoot(), "result.pptx");
        PhasePptCore.Report rep = PhasePptCore.build(phases, pngDir, out);

        assertEquals(2, rep.phaseCount);
        assertEquals(12, rep.placedImages);
        assertTrue(rep.missing.isEmpty());
        assertTrue(out.isFile());

        String ct = readZipEntry(out, "[Content_Types].xml");
        assertTrue("png default content type", ct.contains("Extension=\"png\""));
        assertTrue("slide1 override", ct.contains("PartName=\"/ppt/slides/slide1.xml\""));
        assertTrue("slide2 override", ct.contains("PartName=\"/ppt/slides/slide2.xml\""));

        String pres = readZipEntry(out, "ppt/presentation.xml");
        assertTrue("2 slide ids", countOccurrences(pres, "<p:sldId ") == 2);
        String presRels = readZipEntry(out, "ppt/_rels/presentation.xml.rels");
        assertTrue("slide1 rel", presRels.contains("Target=\"slides/slide1.xml\""));
        assertTrue("slide2 rel", presRels.contains("Target=\"slides/slide2.xml\""));

        for (int s = 1; s <= 2; s++) {
            String slide = readZipEntry(out, "ppt/slides/slide" + s + ".xml");
            assertTrue("title", slide.contains(PhasePptCore.escapeXml(phases.get(s - 1))));
            assertEquals("6 pictures", 6, countOccurrences(slide, "<p:pic>"));
            assertTrue("fixed scatter slot", slide.contains("<a:off x=\"0\" y=\"523220\"/>"));
            String rels = readZipEntry(out, "ppt/slides/_rels/slide" + s + ".xml.rels");
            assertTrue("template master layout", rels.contains("../slideLayouts/slideLayout1.xml"));
            assertEquals("6 image rels", 6, countOccurrences(rels, "relationships/image"));
        }
        assertEquals("12 media files", 12, countMedia(out));
        String appXml = readZipEntry(out, "docProps/app.xml");
        assertTrue("app.xml slide count", appXml.contains("<Slides>2</Slides>"));
        assertTrue("app.xml slide titles", appXml.contains(phases.get(0)) && appXml.contains(phases.get(1)));

        // 原模板母版/版式/主题完整保留
        assertNotNull("slide master", readZipEntryOrNull(out, "ppt/slideMasters/slideMaster1.xml"));
        assertNotNull("notes master", readZipEntryOrNull(out, "ppt/notesMasters/notesMaster1.xml"));
        assertNotNull("handout master", readZipEntryOrNull(out, "ppt/handoutMasters/handoutMaster1.xml"));
        assertTrue("original theme fonts", readZipEntry(out, "ppt/theme/theme1.xml").contains("\u7b49\u7ebf Light"));
        assertEquals("9 original layouts", 9, countOccurrences(ct, "slideLayout+xml"));
    }

    @Test
    public void buildFromXlsxLeavesMissingImageSlotEmpty() throws Exception {
        File pngDir = tmp.newFolder("partialPng");
        List<String> phases = Arrays.asList("261226_Ctrl1_室温(加热片关)", "261226_Xtal1_降温");
        writeAllSix(pngDir, phases.get(0));
        // 第二阶段只放 4 张，缺 2 张
        for (int i = 0; i < 4; i++) {
            writeTinyPng(new File(pngDir, PhasePptCore.pngFileName(
                    phases.get(1), PhasePptCore.PREFIXES[i], PhasePptCore.VIEWS[i])));
        }
        File xlsx = writeSyntheticXlsx(tmp.getRoot(), phases);
        File out = new File(tmp.getRoot(), "partial.pptx");
        PhasePptCore.Report rep = PhasePptCore.build(xlsx, pngDir, out);

        assertEquals(2, rep.phaseCount);
        assertEquals(10, rep.placedImages);
        assertEquals(2, rep.missing.size());
        assertTrue(rep.missing.get(0).endsWith("PhaseDiff_261226_Xtal1_降温_offsetX.png"));
        assertTrue(rep.missing.get(1).endsWith("PhaseDiff_261226_Xtal1_降温_offsetY.png"));

        String slide2 = readZipEntry(out, "ppt/slides/slide2.xml");
        assertEquals("4 pictures on slide 2", 4, countOccurrences(slide2, "<p:pic>"));
        String rels2 = readZipEntry(out, "ppt/slides/_rels/slide2.xml.rels");
        assertEquals("4 image rels on slide 2", 4, countOccurrences(rels2, "relationships/image"));
        assertEquals("10 media files", 10, countMedia(out));
    }

    private static void writeAllSix(File dir, String phase) throws Exception {
        for (int i = 0; i < PhasePptCore.SLOT_COUNT; i++) {
            writeTinyPng(new File(dir, PhasePptCore.pngFileName(
                    phase, PhasePptCore.PREFIXES[i], PhasePptCore.VIEWS[i])));
        }
    }

    private static void writeTinyPng(File f) throws Exception {
        BufferedImage img = new BufferedImage(2, 2, BufferedImage.TYPE_INT_RGB);
        ImageIO.write(img, "png", f);
    }

    private static File writeSyntheticXlsx(File dir, List<String> phases) throws Exception {
        File xlsx = new File(dir, "timeline.xlsx");
        StringBuilder ss = new StringBuilder();
        ss.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                .append("<sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" count=\"")
                .append(phases.size()).append("\" uniqueCount=\"").append(phases.size()).append("\">");
        StringBuilder sheet = new StringBuilder();
        sheet.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                .append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
        for (int i = 0; i < phases.size(); i++) {
            ss.append("<si><t>").append(PhasePptCore.escapeXml(phases.get(i))).append("</t></si>");
            int r = i + 1;
            sheet.append("<row r=\"").append(r).append("\"><c r=\"A").append(r)
                    .append("\"><v>46000.1</v></c><c r=\"B").append(r)
                    .append("\"><v>46000.2</v></c><c r=\"C").append(r)
                    .append("\" t=\"s\"><v>").append(i).append("</v></c></row>");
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

    private static String readZipEntry(File zip, String name) throws Exception {
        try (ZipFile zf = new ZipFile(zip)) {
            ZipEntry e = zf.getEntry(name);
            assertNotNull("missing zip entry " + name, e);
            try (InputStream in = zf.getInputStream(e)) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) >= 0) {
                    bos.write(buf, 0, n);
                }
                return new String(bos.toByteArray(), StandardCharsets.UTF_8);
            }
        }
    }

    private static String readZipEntryOrNull(File zip, String name) throws Exception {
        try (ZipFile zf = new ZipFile(zip)) {
            ZipEntry e = zf.getEntry(name);
            return e == null ? null : "exists";
        }
    }

    private static int countMedia(File zip) throws Exception {
        List<String> names = new ArrayList<>();
        try (ZipFile zf = new ZipFile(zip)) {
            java.util.Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                String n = en.nextElement().getName();
                if (n.startsWith("ppt/media/") && n.endsWith(".png")) {
                    names.add(n);
                }
            }
        }
        assertFalse(names.isEmpty());
        return names.size();
    }

    private static int countOccurrences(String s, String sub) {
        int count = 0;
        int idx = 0;
        while ((idx = s.indexOf(sub, idx)) >= 0) {
            count++;
            idx += sub.length();
        }
        return count;
    }
}
