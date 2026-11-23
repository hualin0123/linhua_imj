package com.linhua.plot;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** x.csv / y.csv 分开导出格式的解析测试（合成数据，不依赖真实实验文件）。 */
public class BeamPointingXYTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void loadXYCentersCoordinatesAndRebasesTime() throws Exception {
        File x = xFile("Date,时间,质心X轴坐标 μm\n"
                + "2026/11/19,15:56:14.803,10929\n"
                + "2026/11/19,15:56:14.863,10931\n"
                + "2026/11/19,15:56:14.963,10933\n");
        File y = yFile("Date,时间,质心Y轴坐标 μm\n"
                + "2026/11/19,15:56:14.803,8000\n"
                + "2026/11/19,15:56:14.863,8002\n"
                + "2026/11/19,15:56:14.963,8004\n");

        BeamPointingCore.Data d = BeamPointingCore.loadXY(x.getAbsolutePath(), y.getAbsolutePath());

        assertEquals(3, d.samples.size());
        assertEquals(0.0, d.samples.get(0).t, 1e-9);
        assertEquals(0.060, d.samples.get(1).t, 1e-9);
        assertEquals(0.160, d.samples.get(2).t, 1e-9);
        assertEquals(-2.0, d.samples.get(0).x, 1e-9);
        assertEquals(2.0, d.samples.get(2).x, 1e-9);
        assertEquals(-2.0, d.samples.get(0).y, 1e-9);
        assertEquals(2.0, d.samples.get(2).y, 1e-9);
        assertEquals(Math.hypot(2, 2), d.samples.get(0).r, 1e-9);
        assertEquals(Math.hypot(2, 2), d.samples.get(2).r, 1e-9);
        assertEquals(0.0, BeamPointingCore.positionUm(d.samples), 1e-9);
        assertEquals(Math.sqrt(16.0 / 3.0), d.rms, 1e-9);
    }

    @Test
    public void loadXYCrossMidnightIsMonotonic() throws Exception {
        File x = xFile("Date,时间,质心X轴坐标 μm\n"
                + "2026/11/19,23:59:59.900,1\n"
                + "2026/11/20,00:00:00.100,3\n");
        File y = yFile("Date,时间,质心Y轴坐标 μm\n"
                + "2026/11/19,23:59:59.900,1\n"
                + "2026/11/20,00:00:00.100,3\n");

        BeamPointingCore.Data d = BeamPointingCore.loadXY(x.getAbsolutePath(), y.getAbsolutePath());

        assertEquals(0.0, d.samples.get(0).t, 1e-9);
        assertEquals(0.200, d.samples.get(1).t, 1e-9);
    }

    @Test
    public void loadXYRejectsMismatchedTimestamps() throws Exception {
        File x = xFile("Date,时间,质心X轴坐标 μm\n"
                + "2026/11/19,15:56:14.803,1\n"
                + "2026/11/19,15:56:14.863,2\n");
        File y = yFile("Date,时间,质心Y轴坐标 μm\n"
                + "2026/11/19,15:56:14.803,1\n"
                + "2026/11/19,15:56:14.864,2\n");
        try {
            BeamPointingCore.loadXY(x.getAbsolutePath(), y.getAbsolutePath());
            fail("时间戳不一致应报错");
        } catch (Exception e) {
            assertTrue(e.getMessage().contains("时间戳不一致"));
            assertTrue(e.getMessage().contains("第 3 行"));
        }
    }

    @Test
    public void loadXYAcceptsBomAndDuplicateTimestamps() throws Exception {
        File x = xFile("\uFEFFDate,时间,质心X轴坐标 μm\n"
                + "2026/11/19,15:56:14.803,10\n"
                + "2026/11/19,15:56:14.803,10\n");
        File y = yFile("Date,时间,质心Y轴坐标 μm\n"
                + "2026/11/19,15:56:14.803,20\n"
                + "2026/11/19,15:56:14.803,20\n");

        BeamPointingCore.Data d = BeamPointingCore.loadXY(x.getAbsolutePath(), y.getAbsolutePath());

        assertEquals(2, d.samples.size());
        assertEquals(0.0, d.samples.get(0).t, 1e-9);
        assertEquals(0.0, d.samples.get(1).t, 1e-9);
        assertEquals(0.0, d.rms, 1e-9);
    }

    @Test
    public void loadXYRejectsWrongFormat() throws Exception {
        File x = xFile("Scale\n80\n1.0e+04\n");
        File y = yFile("Date,时间,质心Y轴坐标 μm\n2026/11/19,15:56:14.803,1\n");
        try {
            BeamPointingCore.loadXY(x.getAbsolutePath(), y.getAbsolutePath());
            fail("非 x/y 格式应报错");
        } catch (Exception e) {
            assertTrue(e.getMessage().contains("不是 x/y 分开导出的 CSV"));
        }
    }

    @Test
    public void axisFromHeaderRecognizesXYAndBom() {
        assertEquals(1, BeamPointingXY_.axisFromHeader("Date,时间,质心X轴坐标 μm"));
        assertEquals(2, BeamPointingXY_.axisFromHeader("\uFEFFDate,时间,质心Y轴坐标 μm"));
        assertEquals(0, BeamPointingXY_.axisFromHeader("Scale,单位"));
        assertEquals(0, BeamPointingXY_.axisFromHeader(null));
    }

    @Test
    public void pairKeyStripsAxisMarkers() {
        assertEquals("", BeamPointingXY_.pairKey("x.csv", 1));
        assertEquals("", BeamPointingXY_.pairKey("y.csv", 2));
        assertEquals("run01", BeamPointingXY_.pairKey("run01_x.csv", 1));
        assertEquals("run01", BeamPointingXY_.pairKey("run01_y.csv", 2));
        assertEquals("run01", BeamPointingXY_.pairKey("x_run01.csv", 1));
        assertEquals("1", BeamPointingXY_.pairKey("x1.csv", 1));
        assertEquals("run01", BeamPointingXY_.pairKey("run01x.csv", 1));
        assertEquals("", BeamPointingXY_.pairKey("质心X轴坐标.csv", 1));
    }

    @Test
    public void legendNameComesFromXFileName() throws Exception {
        File dir = tmp.newFolder("legend_name");
        File x = writeIn(dir, "261120_革德2号9%直出_x.csv", xCsv());
        File y = writeIn(dir, "261120_革德2号9%直出_y.csv", yCsv());

        BeamPointingXY_.FilePair pair = new BeamPointingXY_.FilePair(x, y, "");

        assertEquals("261120_革德2号9%直出", BeamPointingXY_.legendName(pair));
    }

    @Test
    public void legendNamePreservesCaseAndFallsBackToDirectory() throws Exception {
        File dir = tmp.newFolder("LaserRun");
        File x1 = writeIn(dir, "LaserA_x.csv", xCsv());
        File y1 = writeIn(dir, "LaserA_y.csv", yCsv());
        assertEquals("LaserA", BeamPointingXY_.legendName(new BeamPointingXY_.FilePair(x1, y1, "")));

        File x2 = writeIn(dir, "x.csv", xCsv());
        File y2 = writeIn(dir, "y.csv", yCsv());
        assertEquals("LaserRun", BeamPointingXY_.legendName(new BeamPointingXY_.FilePair(x2, y2, "")));
    }

    @Test
    public void pairFilesMatchesSameDirectoryPairs() throws Exception {
        File dir = tmp.newFolder("same_dir");
        File x = writeIn(dir, "x.csv", xCsv());
        File y = writeIn(dir, "y.csv", yCsv());

        BeamPointingXY_.Pairing p = BeamPointingXY_.pairFiles(Arrays.asList(x, y));

        assertEquals(1, p.pairs.size());
        assertEquals(x, p.pairs.get(0).x);
        assertEquals(y, p.pairs.get(0).y);
        assertEquals("", p.pairs.get(0).key);
        assertTrue(p.problems.isEmpty());
    }

    @Test
    public void pairFilesMatchesByNameKeys() throws Exception {
        File dir = tmp.newFolder("by_name");
        File x1 = writeIn(dir, "run02_x.csv", xCsv());
        File x2 = writeIn(dir, "run01_x.csv", xCsv());
        File y1 = writeIn(dir, "run01_y.csv", yCsv());
        File y2 = writeIn(dir, "run02_y.csv", yCsv());

        BeamPointingXY_.Pairing p = BeamPointingXY_.pairFiles(Arrays.asList(x1, x2, y1, y2));

        assertEquals(2, p.pairs.size());
        assertEquals("run01", p.pairs.get(0).key);
        assertEquals("run02", p.pairs.get(1).key);
        assertTrue(p.problems.isEmpty());
    }

    @Test
    public void pairFilesMatchesCrossDirectoryUniqueKey() throws Exception {
        File dx = tmp.newFolder("X");
        File dy = tmp.newFolder("Y");
        File x = writeIn(dx, "laserA_x.csv", xCsv());
        File y = writeIn(dy, "laserA_y.csv", yCsv());

        BeamPointingXY_.Pairing p = BeamPointingXY_.pairFiles(Arrays.asList(x, y));

        assertEquals(1, p.pairs.size());
        assertEquals(x, p.pairs.get(0).x);
        assertEquals(y, p.pairs.get(0).y);
        assertTrue(p.problems.isEmpty());
    }

    @Test
    public void pairFilesFallsBackToUniquePairInDirectory() throws Exception {
        File dir = tmp.newFolder("no_axis_token");
        File x = writeIn(dir, "foo.csv", xCsv());
        File y = writeIn(dir, "bar.csv", yCsv());

        BeamPointingXY_.Pairing p = BeamPointingXY_.pairFiles(Arrays.asList(x, y));

        assertEquals(1, p.pairs.size());
        assertEquals(x, p.pairs.get(0).x);
        assertEquals(y, p.pairs.get(0).y);
        assertTrue(p.problems.isEmpty());
    }

    @Test
    public void pairFilesReportsUnmatchedAndUnknownHeader() throws Exception {
        File dir = tmp.newFolder("problems");
        File x = writeIn(dir, "x.csv", xCsv());
        File unknown = writeIn(dir, "notes.csv", "Scale\n80\n");

        BeamPointingXY_.Pairing p = BeamPointingXY_.pairFiles(Arrays.asList(x, unknown));

        assertTrue(p.pairs.isEmpty());
        assertEquals(2, p.problems.size());
        List<String> problems = p.problems;
        assertTrue(problems.toString().contains("x.csv"));
        assertTrue(problems.toString().contains("表头不是 x/y 分文件 CSV"));
    }

    private static String xCsv() {
        return "Date,时间,质心X轴坐标 μm\n2026/11/19,15:56:14.803,10929\n";
    }

    private static String yCsv() {
        return "Date,时间,质心Y轴坐标 μm\n2026/11/19,15:56:14.803,8000\n";
    }

    private File writeIn(File dir, String name, String content) throws Exception {
        File f = new File(dir, name);
        Files.write(f.toPath(), Arrays.asList(content.split("\n", -1)), StandardCharsets.UTF_8);
        return f;
    }

    @Test
    public void normalizeXyCsvAddsBomToUtf8NoBom() throws Exception {
        String text = "Date,时间,质心X轴坐标 μm\n2026/11/20,16:18:36.610,1\n";
        File f = writeBytes("no_bom.csv", text.getBytes(StandardCharsets.UTF_8));

        String msg = BeamPointingCore.normalizeXyCsv(f);

        assertNotNull(msg);
        assertTrue(msg.contains("BOM"));
        assertTrue(msg.contains("文本标记"));
        byte[] fixed = Files.readAllBytes(f.toPath());
        assertEquals(0xEF, fixed[0] & 0xFF);
        assertEquals(0xBB, fixed[1] & 0xFF);
        assertEquals(0xBF, fixed[2] & 0xFF);
        assertEquals("Date,时间,质心X轴坐标 μm\n2026/11/20,'16:18:36.610,1\n",
                new String(fixed, 3, fixed.length - 3, StandardCharsets.UTF_8));
    }

    @Test
    public void normalizeXyCsvKeepsAlreadyFixedFile() throws Exception {
        String text = "Date,时间,质心Y轴坐标 μm\n2026/11/20,'16:18:36.610,2\n";
        byte[] withBom = concat(new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF},
                text.getBytes(StandardCharsets.UTF_8));
        File f = writeBytes("with_bom.csv", withBom);

        assertNull(BeamPointingCore.normalizeXyCsv(f));
        assertArrayEquals(withBom, Files.readAllBytes(f.toPath()));
    }

    @Test
    public void normalizeXyCsvConvertsGb18030AndLoads() throws Exception {
        Charset gb18030 = Charset.forName("GB18030");
        String xText = "Date,时间,质心X轴坐标 μm\n"
                + "2026/11/20,16:18:36.610,10929\n2026/11/20,16:18:36.650,10931\n";
        String yText = "Date,时间,质心Y轴坐标 μm\n"
                + "2026/11/20,16:18:36.610,8000\n2026/11/20,16:18:36.650,8002\n";
        File x = writeBytes("gbk_x.csv", xText.getBytes(gb18030));
        File y = writeBytes("gbk_y.csv", yText.getBytes(gb18030));

        assertNotNull(BeamPointingCore.normalizeXyCsv(x));
        assertNotNull(BeamPointingCore.normalizeXyCsv(y));
        assertTrue(new String(Files.readAllBytes(x.toPath()), StandardCharsets.UTF_8)
                .contains(",'16:18:36.610,"));
        BeamPointingCore.Data d = BeamPointingCore.loadXY(x.getAbsolutePath(), y.getAbsolutePath());
        assertEquals(2, d.samples.size());
        assertEquals(-1.0, d.samples.get(0).x, 1e-9);
        assertEquals(0.040, d.samples.get(1).t, 1e-9);
    }

    @Test
    public void normalizeXyCsvAddsTimeMarkerOnlyAndIsIdempotent() throws Exception {
        byte[] bom = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        File x = writeBytes("time_x.csv", concat(bom,
                "Date,时间,质心X轴坐标 μm\n2026/11/20,16:18:36.610,10929\n".getBytes(StandardCharsets.UTF_8)));
        File y = writeBytes("time_y.csv", concat(bom,
                "Date,时间,质心Y轴坐标 μm\n2026/11/20,16:18:36.610,8000\n".getBytes(StandardCharsets.UTF_8)));

        String msg = BeamPointingCore.normalizeXyCsv(x);
        assertNotNull(msg);
        assertTrue(msg.contains("文本标记"));
        byte[] fixed = Files.readAllBytes(x.toPath());
        assertEquals(0xEF, fixed[0] & 0xFF);
        assertTrue(new String(fixed, StandardCharsets.UTF_8).contains(",'16:18:36.610,"));
        assertNull(BeamPointingCore.normalizeXyCsv(x)); // 再跑一次不重复改

        BeamPointingCore.normalizeXyCsv(y);
        assertEquals(1, BeamPointingCore.loadXY(x.getAbsolutePath(), y.getAbsolutePath()).samples.size());
    }

    @Test
    public void normalizeXyCsvRemovesTrailingPlaceholderRows() throws Exception {
        byte[] bom = new byte[]{(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
        String xText = "Date,时间,质心X轴坐标 μm\n"
                + "2026/11/20,'16:18:36.610,10929\n"
                + "2026/11/20,'16:18:36.650,10931\n,,\n,,\n,,\n";
        String yText = "Date,时间,质心Y轴坐标 μm\n"
                + "2026/11/20,'16:18:36.610,8000\n"
                + "2026/11/20,'16:18:36.650,8002\n,,\n,,\n,,\n";
        File x = writeBytes("trim_x.csv", concat(bom, xText.getBytes(StandardCharsets.UTF_8)));
        File y = writeBytes("trim_y.csv", concat(bom, yText.getBytes(StandardCharsets.UTF_8)));

        assertTrue(BeamPointingCore.normalizeXyCsv(x).contains("尾部"));
        assertTrue(BeamPointingCore.normalizeXyCsv(y).contains("尾部"));
        String fixed = new String(Files.readAllBytes(x.toPath()), StandardCharsets.UTF_8);
        assertTrue(!fixed.contains(",,"));
        assertTrue(fixed.endsWith("10931\n"));
        assertEquals(2, BeamPointingCore.loadXY(x.getAbsolutePath(), y.getAbsolutePath()).samples.size());
    }

    @Test
    public void loadXYSkipsPlaceholderRowsWithoutNormalization() throws Exception {
        File x = xFile("Date,时间,质心X轴坐标 μm\n"
                + "2026/11/20,16:18:36.610,10929\n"
                + "2026/11/20,16:18:36.650,10931\n,,\n,,\n");
        File y = yFile("Date,时间,质心Y轴坐标 μm\n"
                + "2026/11/20,16:18:36.610,8000\n"
                + "2026/11/20,16:18:36.650,8002\n,,\n,,\n");

        assertEquals(2, BeamPointingCore.loadXY(x.getAbsolutePath(), y.getAbsolutePath()).samples.size());
    }

    @Test
    public void normalizeXyCsvLeavesUnfixableFileAlone() throws Exception {
        byte[] bad = new byte[]{(byte) 0xFF, (byte) 0xFE, (byte) 0xFD};
        File f = writeBytes("bad.csv", bad);
        try {
            BeamPointingCore.normalizeXyCsv(f);
            fail("无法识别的编码应抛异常");
        } catch (Exception e) {
            assertTrue(e.getMessage().contains("未修改文件"));
        }
        assertArrayEquals(bad, Files.readAllBytes(f.toPath()));
    }

    @Test
    public void normalizeXyCsvSkipsEmptyAndAscii() throws Exception {
        File empty = writeBytes("empty.csv", new byte[0]);
        assertNull(BeamPointingCore.normalizeXyCsv(empty));
        assertEquals(0, Files.readAllBytes(empty.toPath()).length);

        byte[] ascii = "Date,X\n1,2\n".getBytes(StandardCharsets.US_ASCII);
        File f = writeBytes("ascii.csv", ascii);
        assertNull(BeamPointingCore.normalizeXyCsv(f));
        assertArrayEquals(ascii, Files.readAllBytes(f.toPath()));
    }

    private File writeBytes(String name, byte[] content) throws Exception {
        File f = tmp.newFile(name);
        Files.write(f.toPath(), content);
        return f;
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = Arrays.copyOf(a, a.length + b.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private File xFile(String content) throws Exception {
        return write("x.csv", content);
    }

    private File yFile(String content) throws Exception {
        return write("y.csv", content);
    }

    private File write(String name, String content) throws Exception {
        File f = tmp.newFile(name);
        Files.write(f.toPath(), Arrays.asList(content.split("\n", -1)), StandardCharsets.UTF_8);
        return f;
    }
}
