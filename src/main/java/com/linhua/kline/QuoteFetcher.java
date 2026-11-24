package com.linhua.kline;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 日 K 线抓取器：多数据源 fallback，能抓到哪个就用哪个。
 *
 * <p>数据源顺序：① 东方财富（美股，不复权）→ ② Yahoo Finance chart API。
 * 为避免响应体过大在 VPN 下被截断，按「年segment」抓取/缓存：用户所选日期所在年及前一年
 * （前一年用于 MA60 预热），文件名含年份段，同一年内任意日期范围复用同一缓存。</p>
 *
 * @author Hua Lin
 * @since 0.1.0
 */
public final class QuoteFetcher {

    private QuoteFetcher() {
    }

    /** 抓数结果：统一 CSV 文本 + 数据来源描述 + K 线根数。 */
    public static final class Result {
        public final String csv;
        public final String source;
        public final int count;

        public Result(String csv, String source, int count) {
            this.csv = csv;
            this.source = source;
            this.count = count;
        }
    }

    private static final class Source {
        final String name;
        final String url;
        final boolean yahoo;

        Source(String name, String url, boolean yahoo) {
            this.name = name;
            this.url = url;
            this.yahoo = yahoo;
        }
    }

    private static final int RETRIES = 2;

    /** 根据起始年份构造数据源 URL（抓 前一年~所选年 的两年数据）。 */
    private static List<Source> sources(String symbol, int year) {
        List<Source> list = new ArrayList<>();
        String beg = (year - 1) + "0101";
        String end = year + "1231";
        list.add(new Source("东方财富", "https://push2his.eastmoney.com/api/qt/stock/kline/get"
                + "?secid=105." + symbol.toUpperCase()
                + "&fields1=f1,f2,f3&fields2=f51,f52,f53,f54,f55,f56"
                + "&klt=101&fqt=0&beg=" + beg + "&end=" + end, false));
        long p1 = java.time.LocalDate.of(year - 1, 1, 1).toEpochDay() * 86400L;
        long p2 = (java.time.LocalDate.of(year, 12, 31).toEpochDay() + 1) * 86400L;
        list.add(new Source("Yahoo", "https://query1.finance.yahoo.com/v8/finance/chart/"
                + symbol.toUpperCase() + "?period1=" + p1 + "&period2=" + p2 + "&interval=1d", true));
        return list;
    }

    private static Path cacheDir() {
        return Paths.get(System.getProperty("user.home"), ".linhua", "kline");
    }

    private static Path cacheFile(String symbol, int year) {
        return cacheDir().resolve(symbol.toUpperCase() + "_" + year + ".csv");
    }

    /**
     * 抓取日 K：按所选日期的年份确定抓取范围，依次尝试各源；全失败退路读缓存。
     *
     * @param symbol     股票代码
     * @param beg        起始日期 yyyyMMdd（仅用于确定年份段）
     * @param cacheOnly  true=只读缓存
     */
    public static Result fetch(String symbol, String beg, boolean cacheOnly) throws Exception {
        int year = 2026;
        if (beg != null && beg.length() >= 4) {
            try {
                year = Integer.parseInt(beg.substring(0, 4));
            } catch (NumberFormatException ignored) {
            }
        }
        List<String> failures = new ArrayList<>();
        if (!cacheOnly) {
            for (Source src : sources(symbol, year)) {
                for (int attempt = 1; attempt <= RETRIES; attempt++) {
                    try {
                        String text = httpGet(src.url);
                        List<KLineCore.Bar> bars = src.yahoo
                                ? KLineCore.parseYahooChart(text)
                                : KLineCore.parseKlines(KLineCore.extractKlineLines(text));
                        if (bars.isEmpty()) {
                            throw new Exception("解析后无有效 K 线");
                        }
                        String csv = toCsv(bars);
                        try {
                            Files.createDirectories(cacheDir());
                            Files.write(cacheFile(symbol, year), csv.getBytes(StandardCharsets.UTF_8));
                        } catch (Exception cacheEx) {
                            // 缓存失败不影响本次作图
                        }
                        return new Result(csv, src.name + "(网络)", bars.size());
                    } catch (Exception e) {
                        if (attempt == RETRIES) {
                            failures.add(src.name + ": " + e.getMessage());
                        }
                        try {
                            Thread.sleep(400L * attempt);
                        } catch (InterruptedException ie) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }
            }
        }

        // Java 直连全失败 → 尝试用本机 Python（标准库 urllib）作为最后的网络通道
        if (!cacheOnly) {
            try {
                String csv = fetchViaPython(symbol, year);
                if (!csv.isEmpty()) {
                    try {
                        Files.createDirectories(cacheDir());
                        Files.write(cacheFile(symbol, year), csv.getBytes(StandardCharsets.UTF_8));
                    } catch (Exception ignored) {
                    }
                    return new Result(csv, "Python通道(网络)", KLineCore.parseKlines(Arrays.asList(csv.split("\\R"))).size());
                }
            } catch (Exception e) {
                failures.add("Python通道: " + e.getMessage());
            }
        }

        Path cf = cacheFile(symbol, year);
        if (Files.exists(cf)) {
            String csv = new String(Files.readAllBytes(cf), StandardCharsets.UTF_8);
            int count = KLineCore.parseKlines(Arrays.asList(csv.split("\\R"))).size();
            String src = cacheOnly ? "缓存(离线)" : "缓存(网络失败: " + String.join(" | ", failures) + ")";
            return new Result(csv, src, count);
        }
        throw new Exception("所有数据源均失败且无缓存: " + String.join(" | ", failures));
    }

    /**
     * 通过本机 Python 标准库 urllib 抓数（作为 Java 直连失败后的最后网络通道）。
     * Python 脚本输出统一 CSV（date,open,close,high,low,volume）到 stdout。
     */
    private static String fetchViaPython(String symbol, int year) throws Exception {
        String beg = (year - 1) + "0101";
        String end = year + "1231";
        String url = "https://push2his.eastmoney.com/api/qt/stock/kline/get"
                + "?secid=105." + symbol.toUpperCase()
                + "&fields1=f1,f2,f3&fields2=f51,f52,f53,f54,f55,f56"
                + "&klt=101&fqt=0&beg=" + beg + "&end=" + end;
        // Python 脚本：抓 JSON → 解析 klines → 输出 CSV
        String py = "import urllib.request,json,sys\n"
                + "u=" + pythonQuote(url) + "\n"
                + "r=urllib.request.Request(u,headers={'User-Agent':'Mozilla/5.0'})\n"
                + "d=json.load(urllib.request.urlopen(r,timeout=20))\n"
                + "ks=d['data']['klines']\n"
                + "for k in ks:\n"
                + " f=k.split(',')\n"
                + " sys.stdout.write(','.join([f[0],f[1],f[2],f[3],f[4],f[5]])+'\\n')\n";
        ProcessBuilder pb = new ProcessBuilder("python", "-c", py);
        pb.redirectErrorStream(false);
        Process p = pb.start();
        StringBuilder out = new StringBuilder();
        BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
        String line;
        while ((line = br.readLine()) != null) {
            out.append(line).append('\n');
        }
        br.close();
        int code = p.waitFor();
        if (code != 0 || out.length() == 0) {
            throw new Exception("Python 抓数失败 exit=" + code);
        }
        return out.toString();
    }

    /** 把字符串转成 Python 单引号字面量（URL 中无单引号，直接包裹即可）。 */
    private static String pythonQuote(String s) {
        return "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }

    /** K 线列表 → 统一缓存 CSV（date,open,close,high,low,volume）。 */
    private static String toCsv(List<KLineCore.Bar> bars) {
        StringBuilder sb = new StringBuilder();
        for (KLineCore.Bar b : bars) {
            sb.append(b.date).append(',').append(b.open).append(',').append(b.close).append(',')
                    .append(b.high).append(',').append(b.low).append(',').append(b.volume).append('\n');
        }
        return sb.toString();
    }

    private static String httpGet(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        // 实测：只带 User-Agent 成功率最高，额外头反而触发东方财富拒绝
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                + "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36");
        conn.setConnectTimeout(12000);
        conn.setReadTimeout(12000);
        try {
            int code = conn.getResponseCode();
            if (code != 200) {
                throw new Exception("HTTP " + code);
            }
            InputStream in = conn.getInputStream();
            BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line);
            }
            br.close();
            return sb.toString();
        } finally {
            conn.disconnect();
        }
    }
}
