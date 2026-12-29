package com.linhua.ppt;

import com.linhua.io.XlsxReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * 分阶段 Beam Pointing 结果图批量排版为 PPTX 的纯逻辑核心（不依赖 ImageJ / Swing）。
 *
 * <p>规则：</p>
 * <ul>
 *   <li>阶段列表来自「测试时间轴」xlsx（C 列阶段名，行数即页数，无表头亦可）；</li>
 *   <li>阶段名按与 {@code BeamPointingPhaseCompare_ / BeamPointingPhaseDiff_} 相同的
 *       {@link #sanitize(String)} 规则生成 PNG 文件名，精确匹配 2 类 × 3 视图 = 6 张图；</li>
 *   <li>每页 1 个标题 + 6 个固定图位（坐标取自原模板第 1 页；上排 PhaseComp、下排 PhaseDiff，
 *       左散点大图、中 offsetX、右 offsetY）；缺图则对应槽位留空并记录在报告中；</li>
 *   <li>以内置的原模板母版 16:9 PPTX 骨架为基础（保留原幻灯片母版、版式与主题），
 *       纯 JDK ZIP/DOM 生成 OOXML，无第三方依赖。</li>
 * </ul>
 */
public final class PhasePptCore {

    /** 幻灯片尺寸（16:9，EMU）。 */
    public static final long SLIDE_W = 12192000L;
    public static final long SLIDE_H = 6858000L;

    /** 每阶段固定 6 个槽位（2 类 × 3 视图）。 */
    public static final int SLOT_COUNT = 6;

    /** 6 个槽位顺序：PhaseComp(scatter, offsetX, offsetY) / PhaseDiff(scatter, offsetX, offsetY)。 */
    public static final String[] PREFIXES = {"PhaseComp", "PhaseComp", "PhaseComp", "PhaseDiff", "PhaseDiff", "PhaseDiff"};
    public static final String[] VIEWS = {"scatter", "offsetX", "offsetY", "scatter", "offsetX", "offsetY"};

    /** 标题框：[x, y, cx, cy]（EMU）。 */
    public static final long[] TITLE_BOX = {355234L, 0L, 11836765L, 523220L};
    /** 6 个图位：[x, y, cx, cy]（EMU），与 PREFIXES/VIEWS 一一对应。 */
    public static final long[][] SLOTS = {
        {0L, 523220L, 4837900L, 3168000L},
        {4837900L, 1333834L, 3600000L, 2357386L},
        {8592000L, 1333834L, 3600000L, 2357386L},
        {0L, 3691220L, 4837900L, 3168000L},
        {4837900L, 3691220L, 3600000L, 2357386L},
        {8592000L, 3691220L, 3600000L, 2357386L}
    };

    private static final String FONT_NAME = "华文仿宋";
    private static final String BASE_RESOURCE = "/com/linhua/ppt/base.pptx";

    private static final String NS_CT = "http://schemas.openxmlformats.org/package/2006/content-types";
    private static final String NS_REL = "http://schemas.openxmlformats.org/package/2006/relationships";
    private static final String NS_P = "http://schemas.openxmlformats.org/presentationml/2006/main";
    private static final String NS_R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String NS_A = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String NS_EP = "http://schemas.openxmlformats.org/officeDocument/2006/extended-properties";
    private static final String NS_VT = "http://schemas.openxmlformats.org/officeDocument/2006/docPropsVTypes";

    private static final String REL_IMAGE = NS_R + "/image";
    private static final String REL_SLIDE = NS_R + "/slide";
    private static final String REL_LAYOUT = NS_R + "/slideLayout";
    private static final String CT_SLIDE = "application/vnd.openxmlformats-officedocument.presentationml.slide+xml";

    private PhasePptCore() {
    }

    /** 生成结果报告：阶段页数、总页数、已放置阶段图数、缺图清单。 */
    public static final class Report {
        public final int phaseCount;
        public final int totalSlides;
        public final int placedImages;
        public final List<String> missing = new ArrayList<>();

        Report(int phaseCount, int placedImages, List<String> missing, int totalSlides) {
            this.phaseCount = phaseCount;
            this.placedImages = placedImages;
            this.totalSlides = totalSlides;
            this.missing.addAll(missing);
        }
    }

    /**
     * 与 BeamPointingPhaseCompare_.sanitize / BeamPointingPhaseDiff_.sanitize 完全一致的文件名净化规则：
     * 仅保留 ASCII 字母数字及 {@code . _ -} 与 CJK 汉字，其余字符一律替换为下划线。
     */
    public static String sanitize(String s) {
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) {
            if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '.' || c == '_' || c == '-'
                    || (c >= '\u4E00' && c <= '\u9FFF')) {
                b.append(c);
            } else {
                b.append('_');
            }
        }
        return b.toString();
    }

    /** 由阶段名与图类型生成精确的导出 PNG 文件名。 */
    public static String pngFileName(String phaseName, String prefix, String view) {
        return prefix + "_" + sanitize(phaseName) + "_" + view + ".png";
    }

    /** 读取时间轴 xlsx 中的阶段名（C 列，忽略空行与可能的表头行），顺序即幻灯片顺序。 */
    public static List<String> readPhaseNames(File xlsx) throws Exception {
        List<List<String>> rows = XlsxReader.read(xlsx);
        List<String> phases = new ArrayList<>();
        for (List<String> row : rows) {
            String name = "";
            if (row.size() >= 3) {
                name = row.get(2) == null ? "" : row.get(2).trim();
            } else {
                for (int i = row.size() - 1; i >= 0; i--) {
                    String v = row.get(i) == null ? "" : row.get(i).trim();
                    if (!v.isEmpty()) {
                        name = v;
                        break;
                    }
                }
            }
            if (name.isEmpty() || isHeader(name)) {
                continue;
            }
            phases.add(name);
        }
        if (phases.isEmpty()) {
            throw new Exception("时间轴 xlsx 中未找到阶段名称（应在第 3 列 / C 列）。");
        }
        return phases;
    }

    private static boolean isHeader(String s) {
        return s.equals("阶段名称") || s.equals("阶段") || s.equalsIgnoreCase("Phase")
                || s.equalsIgnoreCase("Name") || s.equalsIgnoreCase("Phase Name");
    }

    /**
     * 在 PNG 目录中按 6 个槽位查找某阶段对应的文件；缺失槽位为 null（留空）。
     */
    public static File[] findPngs(File pngDir, String phaseName) {
        File[] slots = new File[SLOT_COUNT];
        for (int i = 0; i < SLOT_COUNT; i++) {
            String fn = pngFileName(phaseName, PREFIXES[i], VIEWS[i]);
            File f = new File(pngDir, fn);
            slots[i] = f.isFile() ? f : null;
        }
        return slots;
    }

    /** 从内存 PNG 字节表按 6 个槽位取图；缺失槽位为 null（留空）。 */
    public static byte[][] findPngBytes(Map<String, byte[]> pngByName, String phaseName) {
        byte[][] slots = new byte[SLOT_COUNT][];
        for (int i = 0; i < SLOT_COUNT; i++) {
            slots[i] = pngByName.get(pngFileName(phaseName, PREFIXES[i], VIEWS[i]));
        }
        return slots;
    }

    private static Map<String, byte[]> readPngsFromDir(File pngDir) throws Exception {
        if (pngDir == null || !pngDir.isDirectory()) {
            throw new Exception("PNG 文件夹无效：" + pngDir);
        }
        Map<String, byte[]> out = new HashMap<>();
        File[] files = pngDir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isFile() && f.getName().toLowerCase().endsWith(".png")) {
                    out.put(f.getName(), readFile(f));
                }
            }
        }
        return out;
    }

    /** 从时间轴 xlsx 与 PNG 目录生成 PPTX；缺图对应槽位留空并记录在报告中。 */
    public static Report build(File xlsx, File pngDir, File out) throws Exception {
        return build(readPhaseNames(xlsx), readPngsFromDir(pngDir), out);
    }

    /** 从已知阶段名列表与 PNG 目录生成 PPTX（便于纯逻辑单测）。 */
    public static Report build(List<String> phases, File pngDir, File out) throws Exception {
        return build(phases, readPngsFromDir(pngDir), out);
    }

    /** 从内存 PNG 字节表（键为 {@link #pngFileName} 的结果）生成 PPTX；缺图对应槽位留空并记录在报告中。 */
    public static Report build(List<String> phases, Map<String, byte[]> pngByName, File out) throws Exception {
        return build(new Deck(phases, pngByName), out);
    }

    /** 完整演示文稿描述：可选前两页（封面 + 实物照片/时间轴）+ N 个阶段页。 */
    public static final class Deck {
        public final List<String> phases;
        public final Map<String, byte[]> pngByName;
        public boolean includeFrontPages;
        public String coverDate = "";
        public String coverTitle = "";
        public String photoTitle = "";
        public byte[] photoBytes; // null 表示照片位留空
        public String photoExt = "jpeg";
        public List<String[]> timelineRows = new ArrayList<>();

        public Deck(List<String> phases, Map<String, byte[]> pngByName) {
            this.phases = phases;
            this.pngByName = pngByName;
        }
    }

    /** 按 Deck 生成 PPTX（含可选封面与实物照片/时间轴页）。 */
    public static Report build(Deck deck, File out) throws Exception {
        List<String> phases = deck.phases;
        Map<String, byte[]> pngByName = deck.pngByName;
        if (pngByName == null) {
            throw new Exception("PNG 字节表为空。");
        }
        if (out == null) {
            throw new Exception("输出路径为空。");
        }
        File parent = out.getAbsoluteFile().getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new Exception("无法创建输出目录：" + parent);
        }
        File tmp = new File(out.getAbsolutePath() + ".tmp");

        List<String> allTitles = new ArrayList<>();
        if (deck.includeFrontPages) {
            allTitles.add(deck.coverTitle);
            allTitles.add(deck.photoTitle);
        }
        allTitles.addAll(phases);
        int totalSlides = allTitles.size();

        List<String> missing = new ArrayList<>();
        int placed = 0;
        int mediaSeq = 0;
        try {
            byte[] baseBytes;
            try (InputStream base = PhasePptCore.class.getResourceAsStream(BASE_RESOURCE)) {
                if (base == null) {
                    throw new Exception("未找到内置 PPTX 骨架资源：" + BASE_RESOURCE);
                }
                baseBytes = readAll(base, new byte[8192]);
            }
            byte[] buf = new byte[8192];
            try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(baseBytes));
                 ZipOutputStream zout = new ZipOutputStream(new FileOutputStream(tmp))) {
                ZipEntry e;
                while ((e = zin.getNextEntry()) != null) {
                    String name = e.getName();
                    if (isPatchedPart(name)) {
                        zin.closeEntry();
                        continue;
                    }
                    putEntry(zout, name, readAll(zin, buf));
                    zin.closeEntry();
                }

                PatchedRels patchedRels = patchPresentationRels(
                        readZipEntry(baseBytes, "ppt/_rels/presentation.xml.rels"), totalSlides);
                int[] slideRids = new int[totalSlides];
                for (int i = 0; i < totalSlides; i++) {
                    slideRids[i] = patchedRels.firstSlideRid + i;
                }
                String presXml = patchPresentationXml(
                        readZipEntry(baseBytes, "ppt/presentation.xml"), slideRids);
                String contentTypes = patchContentTypes(
                        readZipEntry(baseBytes, "[Content_Types].xml"), totalSlides);
                String appXml = patchAppXml(
                        readZipEntry(baseBytes, "docProps/app.xml"), allTitles);

                int slideNo = 1;
                if (deck.includeFrontPages) {
                    putEntry(zout, "ppt/slides/slide" + slideNo + ".xml",
                            buildCoverXml(deck.coverDate, deck.coverTitle));
                    putEntry(zout, "ppt/slides/_rels/slide" + slideNo + ".xml.rels", layoutOnlyRels());
                    slideNo++;

                    boolean hasPhoto = deck.photoBytes != null && deck.photoBytes.length > 0;
                    String photoMedia = null;
                    if (hasPhoto) {
                        photoMedia = "image" + (++mediaSeq) + "." + deck.photoExt;
                        putEntry(zout, "ppt/media/" + photoMedia, deck.photoBytes);
                    }
                    putEntry(zout, "ppt/slides/slide" + slideNo + ".xml",
                            buildPhotoXml(deck.photoTitle, hasPhoto, deck.timelineRows));
                    putEntry(zout, "ppt/slides/_rels/slide" + slideNo + ".xml.rels",
                            photoSlideRels(photoMedia));
                    slideNo++;
                }

                for (String title : phases) {
                    byte[][] found = findPngBytes(pngByName, title);
                    for (int i = 0; i < SLOT_COUNT; i++) {
                        if (found[i] == null) {
                            missing.add(title + ": " + pngFileName(title, PREFIXES[i], VIEWS[i]));
                        }
                    }
                    String slideName = "ppt/slides/slide" + slideNo + ".xml";
                    StringBuilder relsXml = new StringBuilder();
                    relsXml.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
                            .append("<Relationships xmlns=\"").append(NS_REL).append("\">")
                            .append("<Relationship Id=\"rId1\" Type=\"").append(REL_LAYOUT)
                            .append("\" Target=\"../slideLayouts/slideLayout1.xml\"/>");

                    // 按槽位顺序写入图片，rId 与 media 编号均连续，缺图直接跳过（留空）
                    StringBuilder picsXml = new StringBuilder();
                    int localRid = 2;
                    for (int i = 0; i < SLOT_COUNT; i++) {
                        if (found[i] == null) {
                            continue;
                        }
                        String mediaName = "image" + (++mediaSeq) + ".png";
                        relsXml.append("<Relationship Id=\"rId").append(localRid).append("\" Type=\"")
                                .append(REL_IMAGE).append("\" Target=\"../media/").append(mediaName).append("\"/>");
                        long[] s = SLOTS[i];
                        picsXml.append("<p:pic><p:nvPicPr><p:cNvPr id=\"").append(10 + i)
                                .append("\" name=\"").append(escapeXml(PREFIXES[i] + "_" + VIEWS[i]))
                                .append("\"/><p:cNvPicPr><a:picLocks noChangeAspect=\"1\"/></p:cNvPicPr>"
                                        + "<p:nvPr/></p:nvPicPr><p:blipFill><a:blip r:embed=\"rId")
                                .append(localRid).append("\"/><a:stretch><a:fillRect/></a:stretch></p:blipFill>"
                                        + "<p:spPr><a:xfrm><a:off x=\"").append(s[0]).append("\" y=\"")
                                .append(s[1]).append("\"/><a:ext cx=\"").append(s[2]).append("\" cy=\"")
                                .append(s[3]).append("\"/></a:xfrm><a:prstGeom prst=\"rect\"><a:avLst/>"
                                        + "</a:prstGeom></p:spPr></p:pic>");
                        localRid++;

                        putEntry(zout, "ppt/media/" + mediaName, found[i]);
                        placed++;
                    }
                    relsXml.append("</Relationships>");
                    putEntry(zout, slideName, buildSlideXml(title, picsXml.toString()).getBytes("UTF-8"));
                    putEntry(zout, "ppt/slides/_rels/slide" + slideNo + ".xml.rels",
                            relsXml.toString().getBytes("UTF-8"));
                    slideNo++;
                }

                putEntry(zout, "ppt/presentation.xml", presXml.getBytes("UTF-8"));
                putEntry(zout, "ppt/_rels/presentation.xml.rels", patchedRels.xml.getBytes("UTF-8"));
                putEntry(zout, "[Content_Types].xml", contentTypes.getBytes("UTF-8"));
                putEntry(zout, "docProps/app.xml", appXml.getBytes("UTF-8"));
            }
            Files.move(tmp.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return new Report(phases.size(), placed, missing, totalSlides);
        } catch (Exception ex) {
            Files.deleteIfExists(tmp.toPath());
            throw ex;
        }
    }

    private static byte[] layoutOnlyRels() {
        return ("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<Relationships xmlns=\"" + NS_REL + "\"><Relationship Id=\"rId1\" Type=\""
                + REL_LAYOUT + "\" Target=\"../slideLayouts/slideLayout1.xml\"/></Relationships>")
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    private static byte[] photoSlideRels(String photoMedia) {
        String rel = photoMedia == null ? "" : ("<Relationship Id=\"rId2\" Type=\"" + REL_IMAGE
                + "\" Target=\"../media/" + photoMedia + "\"/>");
        return ("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
                + "<Relationships xmlns=\"" + NS_REL + "\"><Relationship Id=\"rId1\" Type=\""
                + REL_LAYOUT + "\" Target=\"../slideLayouts/slideLayout1.xml\"/>" + rel
                + "</Relationships>").getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    /** 由内置封面页 XML 生成封面：替换日期与标题两个文本框（保持字体/字号/位置）。 */
    private static byte[] buildCoverXml(String dateText, String titleText) throws Exception {
        Document doc = parseXml(readResource("/com/linhua/ppt/cover.xml"));
        replaceShapeText(doc, "\u6587\u672c\u6846 2", dateText == null ? "" : dateText);
        replaceShapeText(doc, "\u6587\u672c\u6846 3", titleText == null ? "" : titleText);
        return serializeXml(doc).getBytes("UTF-8");
    }

    /** 由内置照片页 XML 生成第 2 页：替换标题、照片引用和时间轴表格（保持模板样式）。 */
    private static byte[] buildPhotoXml(String titleText, boolean hasPhoto, List<String[]> rows) throws Exception {
        Document doc = parseXml(readResource("/com/linhua/ppt/photo.xml"));
        replaceShapeText(doc, "\u6587\u672c\u6846 1", titleText == null ? "" : titleText);
        if (!hasPhoto) {
            NodeList pics = doc.getElementsByTagNameNS(NS_P, "pic");
            if (pics.getLength() > 0) {
                pics.item(0).getParentNode().removeChild(pics.item(0));
            }
        }
        NodeList frames = doc.getElementsByTagNameNS(NS_P, "graphicFrame");
        if (frames.getLength() > 0 && rows != null && !rows.isEmpty()) {
            Element frame = (Element) frames.item(0);
            NodeList framesXfrm = frame.getElementsByTagNameNS(NS_P, "xfrm");
            if (framesXfrm.getLength() > 0) {
                NodeList exts = ((Element) framesXfrm.item(0)).getElementsByTagNameNS(NS_A, "ext");
                if (exts.getLength() > 0) {
                    ((Element) exts.item(0)).setAttribute("cy", String.valueOf(rows.size() * 175260L));
                }
            }
            NodeList tbls = frame.getElementsByTagNameNS(NS_A, "tbl");
            if (tbls.getLength() > 0) {
                Element tbl = (Element) tbls.item(0);
                List<Element> trs = childElements(tbl, NS_A, "tr");
                Element last = trs.get(trs.size() - 1);
                while (trs.size() < rows.size()) {
                    Element clone = (Element) last.cloneNode(true);
                    tbl.appendChild(clone);
                    trs.add(clone);
                }
                while (trs.size() > rows.size()) {
                    Element extra = trs.remove(trs.size() - 1);
                    tbl.removeChild(extra);
                }
                for (int r = 0; r < rows.size(); r++) {
                    List<Element> tcs = childElements(trs.get(r), NS_A, "tc");
                    String[] values = rows.get(r);
                    for (int c = 0; c < tcs.size(); c++) {
                        String v = (values != null && c < values.length && values[c] != null) ? values[c] : "";
                        NodeList ts = tcs.get(c).getElementsByTagNameNS(NS_A, "t");
                        if (ts.getLength() > 0) {
                            ts.item(0).setTextContent(v);
                            // 模板中英混排单元格含多个 <a:r>，须整段删除多余 run（不能只删 <a:t>）
                            for (int k = ts.getLength() - 1; k > 0; k--) {
                                Node t = ts.item(k);
                                Node run = t.getParentNode();
                                if (run != null && "r".equals(run.getLocalName())
                                        && run.getParentNode() != null) {
                                    run.getParentNode().removeChild(run);
                                } else {
                                    t.getParentNode().removeChild(t);
                                }
                            }
                        }
                    }
                }
            }
        }
        return serializeXml(doc).getBytes("UTF-8");
    }

    private static List<Element> childElements(Element parent, String ns, String local) {
        List<Element> out = new ArrayList<>();
        NodeList all = parent.getChildNodes();
        for (int i = 0; i < all.getLength(); i++) {
            Node n = all.item(i);
            if (n.getNodeType() == Node.ELEMENT_NODE
                    && ns.equals(n.getNamespaceURI()) && local.equals(n.getLocalName())) {
                out.add((Element) n);
            }
        }
        return out;
    }

    private static void replaceShapeText(Document doc, String shapeName, String text) {
        NodeList shapes = doc.getElementsByTagNameNS(NS_P, "sp");
        for (int i = 0; i < shapes.getLength(); i++) {
            Element sp = (Element) shapes.item(i);
            NodeList names = sp.getElementsByTagNameNS(NS_P, "cNvPr");
            if (names.getLength() > 0 && shapeName.equals(((Element) names.item(0)).getAttribute("name"))) {
                NodeList ps = sp.getElementsByTagNameNS(NS_A, "p");
                if (ps.getLength() > 0) {
                    Element p = (Element) ps.item(0);
                    NodeList runs = p.getElementsByTagNameNS(NS_A, "r");
                    Node rPrTemplate = runs.getLength() > 0
                            ? ((Element) runs.item(0)).getElementsByTagNameNS(NS_A, "rPr").item(0) : null;
                    while (p.hasChildNodes()) {
                        p.removeChild(p.getFirstChild());
                    }
                    Element run = doc.createElementNS(NS_A, "a:r");
                    if (rPrTemplate != null) {
                        run.appendChild(rPrTemplate.cloneNode(true));
                    }
                    Element t = doc.createElementNS(NS_A, "a:t");
                    t.setTextContent(text);
                    run.appendChild(t);
                    p.appendChild(run);
                }
                return;
            }
        }
    }

    private static byte[] readResource(String path) throws Exception {
        try (InputStream in = PhasePptCore.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new Exception("未找到内置模板资源：" + path);
            }
            return readAll(in, new byte[8192]);
        }
    }

    private static boolean isPatchedPart(String name) {
        return name.equals("ppt/presentation.xml")
                || name.equals("ppt/_rels/presentation.xml.rels")
                || name.equals("[Content_Types].xml")
                || name.equals("docProps/app.xml");
    }

    private static final class PatchedRels {
        final String xml;
        final int firstSlideRid;

        PatchedRels(String xml, int firstSlideRid) {
            this.xml = xml;
            this.firstSlideRid = firstSlideRid;
        }
    }

    private static PatchedRels patchPresentationRels(byte[] xml, int slideCount) throws Exception {
        Document doc = parseXml(xml);
        int maxRid = 0;
        NodeList list = doc.getElementsByTagNameNS(NS_REL, "Relationship");
        for (int i = 0; i < list.getLength(); i++) {
            String id = ((Element) list.item(i)).getAttribute("Id");
            if (id.startsWith("rId")) {
                try {
                    maxRid = Math.max(maxRid, Integer.parseInt(id.substring(3)));
                } catch (NumberFormatException ignore) {
                    // 忽略非数字 rId
                }
            }
        }
        int first = maxRid + 1;
        for (int i = 1; i <= slideCount; i++) {
            Element rel = doc.createElementNS(NS_REL, "Relationship");
            rel.setAttribute("Id", "rId" + (first + i - 1));
            rel.setAttribute("Type", REL_SLIDE);
            rel.setAttribute("Target", "slides/slide" + i + ".xml");
            doc.getDocumentElement().appendChild(rel);
        }
        return new PatchedRels(serializeXml(doc), first);
    }

    private static String patchPresentationXml(byte[] xml, int[] slideRids) throws Exception {
        Document doc = parseXml(xml);
        Element root = doc.getDocumentElement();
        NodeList old = root.getElementsByTagNameNS(NS_P, "sldIdLst");
        for (int i = old.getLength() - 1; i >= 0; i--) {
            root.removeChild(old.item(i));
        }
        Element lst = doc.createElementNS(NS_P, "p:sldIdLst");
        for (int i = 0; i < slideRids.length; i++) {
            Element sid = doc.createElementNS(NS_P, "p:sldId");
            sid.setAttribute("id", String.valueOf(256 + i));
            sid.setAttributeNS(NS_R, "r:id", "rId" + slideRids[i]);
            lst.appendChild(sid);
        }
        NodeList sizes = root.getElementsByTagNameNS(NS_P, "sldSz");
        if (sizes.getLength() > 0) {
            root.insertBefore(lst, sizes.item(0));
        } else {
            root.appendChild(lst);
        }
        return serializeXml(doc);
    }

    private static String patchContentTypes(byte[] xml, int slideCount) throws Exception {
        Document doc = parseXml(xml);
        Element root = doc.getDocumentElement();
        boolean hasPng = false, hasJpeg = false;
        NodeList defaults = root.getElementsByTagNameNS(NS_CT, "Default");
        for (int i = 0; i < defaults.getLength(); i++) {
            String ext = ((Element) defaults.item(i)).getAttribute("Extension").toLowerCase();
            if ("png".equals(ext)) {
                hasPng = true;
            } else if ("jpeg".equals(ext) || "jpg".equals(ext)) {
                hasJpeg = true;
            }
        }
        if (!hasPng) {
            Element def = doc.createElementNS(NS_CT, "Default");
            def.setAttribute("Extension", "png");
            def.setAttribute("ContentType", "image/png");
            root.appendChild(def);
        }
        if (!hasJpeg) {
            Element def = doc.createElementNS(NS_CT, "Default");
            def.setAttribute("Extension", "jpeg");
            def.setAttribute("ContentType", "image/jpeg");
            root.appendChild(def);
        }
        for (int i = 1; i <= slideCount; i++) {
            Element ov = doc.createElementNS(NS_CT, "Override");
            ov.setAttribute("PartName", "/ppt/slides/slide" + i + ".xml");
            ov.setAttribute("ContentType", CT_SLIDE);
            root.appendChild(ov);
        }
        return serializeXml(doc);
    }

    private static String patchAppXml(byte[] xml, List<String> phases) throws Exception {
        Document doc = parseXml(xml);
        int n = phases.size();
        NodeList slides = doc.getElementsByTagNameNS(NS_EP, "Slides");
        if (slides.getLength() > 0) {
            slides.item(0).setTextContent(String.valueOf(n));
        }
        // HeadingPairs: "Slide Titles" 对应的计数
        NodeList vectors = doc.getElementsByTagNameNS(NS_VT, "vector");
        for (int v = 0; v < vectors.getLength(); v++) {
            Element vec = (Element) vectors.item(v);
            NodeList variants = vec.getElementsByTagNameNS(NS_VT, "variant");
            for (int i = 0; i + 1 < variants.getLength(); i++) {
                NodeList lp = ((Element) variants.item(i)).getElementsByTagNameNS(NS_VT, "lpstr");
                String label = lp.getLength() > 0 ? lp.item(0).getTextContent() : "";
                if ("Slide Titles".equals(label) || "幻灯片标题".equals(label)) {
                    NodeList i4 = ((Element) variants.item(i + 1)).getElementsByTagNameNS(NS_VT, "i4");
                    if (i4.getLength() > 0) {
                        i4.item(0).setTextContent(String.valueOf(n));
                    }
                }
            }
            if ("lpstr".equals(vec.getAttribute("baseType"))) {
                NodeList items = vec.getElementsByTagNameNS(NS_VT, "lpstr");
                String theme = items.getLength() > 0 ? items.item(0).getTextContent() : "Office Theme";
                while (vec.hasChildNodes()) {
                    vec.removeChild(vec.getFirstChild());
                }
                vec.setAttribute("size", String.valueOf(1 + n));
                Element first = doc.createElementNS(NS_VT, "lpstr");
                first.setTextContent(theme);
                vec.appendChild(first);
                for (String title : phases) {
                    Element item = doc.createElementNS(NS_VT, "lpstr");
                    item.setTextContent(title);
                    vec.appendChild(item);
                }
            }
        }
        return serializeXml(doc);
    }

    private static String buildSlideXml(String title, String picsXml) {
        long[] t = TITLE_BOX;
        StringBuilder sb = new StringBuilder();
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
                .append("<p:sld xmlns:a=\"").append(NS_A).append("\" xmlns:r=\"").append(NS_R)
                .append("\" xmlns:p=\"").append(NS_P).append("\"><p:cSld><p:spTree>")
                .append("<p:nvGrpSpPr><p:cNvPr id=\"1\" name=\"\"/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr>")
                .append("<p:grpSpPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"0\" cy=\"0\"/>")
                .append("<a:chOff x=\"0\" y=\"0\"/><a:chExt cx=\"0\" cy=\"0\"/></a:xfrm></p:grpSpPr>")
                .append("<p:sp><p:nvSpPr><p:cNvPr id=\"2\" name=\"Phase Title\"/>")
                .append("<p:cNvSpPr txBox=\"1\"/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x=\"")
                .append(t[0]).append("\" y=\"").append(t[1]).append("\"/><a:ext cx=\"").append(t[2])
                .append("\" cy=\"").append(t[3]).append("\"/></a:xfrm>")
                .append("<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom><a:noFill/></p:spPr>")
                .append("<p:txBody><a:bodyPr wrap=\"square\" rtlCol=\"0\"><a:spAutoFit/></a:bodyPr><a:lstStyle/>")
                .append("<a:p><a:r><a:rPr lang=\"zh-CN\" altLang=\"en-US\" sz=\"2800\" b=\"1\" dirty=\"0\">")
                .append("<a:latin typeface=\"").append(FONT_NAME)
                .append("\" panose=\"02010600040101010101\" pitchFamily=\"2\" charset=\"-122\"/>")
                .append("<a:ea typeface=\"").append(FONT_NAME)
                .append("\" panose=\"02010600040101010101\" pitchFamily=\"2\" charset=\"-122\"/>")
                .append("</a:rPr><a:t>").append(escapeXml(title)).append("</a:t></a:r></a:p></p:txBody></p:sp>")
                .append(picsXml)
                .append("</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>");
        return sb.toString();
    }

    /** XML 文本转义，并剔除 XML 1.0 非法控制字符。 */
    public static String escapeXml(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&': b.append("&amp;"); break;
                case '<': b.append("&lt;"); break;
                case '>': b.append("&gt;"); break;
                case '"': b.append("&quot;"); break;
                case '\'': b.append("&apos;"); break;
                default:
                    if (c >= 0x20 || c == '\t' || c == '\n' || c == '\r') {
                        b.append(c);
                    }
                    break;
            }
        }
        return b.toString();
    }

    private static Document parseXml(byte[] xml) throws Exception {
        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setFeature("http://xml.org/sax/features/external-general-entities", false);
        f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        DocumentBuilder db = f.newDocumentBuilder();
        return db.parse(new java.io.ByteArrayInputStream(xml));
    }

    private static String serializeXml(Document doc) throws Exception {
        Transformer tf = TransformerFactory.newInstance().newTransformer();
        tf.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
        tf.setOutputProperty(OutputKeys.OMIT_XML_DECLARATION, "no");
        tf.setOutputProperty(OutputKeys.STANDALONE, "yes");
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        tf.transform(new DOMSource(doc), new StreamResult(bos));
        return bos.toString("UTF-8");
    }

    private static void putEntry(ZipOutputStream zout, String name, byte[] data) throws IOException {
        ZipEntry entry = new ZipEntry(name);
        entry.setMethod(ZipEntry.DEFLATED);
        zout.putNextEntry(entry);
        zout.write(data);
        zout.closeEntry();
    }

    private static byte[] readAll(InputStream in, byte[] buf) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        int n;
        while ((n = in.read(buf)) >= 0) {
            bos.write(buf, 0, n);
        }
        return bos.toByteArray();
    }

    private static byte[] readFile(File f) throws IOException {
        try (InputStream in = Files.newInputStream(f.toPath())) {
            return readAll(in, new byte[8192]);
        }
    }

    private static byte[] readZipEntry(byte[] zipBytes, String name) throws Exception {
        try (ZipInputStream zin = new ZipInputStream(new ByteArrayInputStream(zipBytes))) {
            ZipEntry e;
            while ((e = zin.getNextEntry()) != null) {
                if (e.getName().equals(name)) {
                    return readAll(zin, new byte[8192]);
                }
                zin.closeEntry();
            }
        }
        throw new Exception("内置 PPTX 骨架缺少部件：" + name);
    }
}
