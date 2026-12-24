package com.taskflow.update;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 检查新版本、下载安装包。
 *
 * <p>没有自建服务器：版本信息直接读 GitHub Releases 的公开接口（api.github.com 在国内可直连，
 * 而 github.com 的网页经常被拦）。安装包放在 Release 资产里，下载按「直连 → 公共反代」顺序回退，
 * 反代只做兜底，任何一个下载回来的东西都会先用 ZipFile 打开验证，防止把反代的错误页当安装包。
 *
 * <p>版本号以 jpackage 注入的 {@code jpackage.app-version} 为准（来源是 AboutWindow.VERSION，
 * build.ps1 解析后传给 jpackage），源码直接运行时取 {@code -Dtaskflow.version}。
 */
public final class UpdateChecker {

    public static final String OWNER = "wutao-xia";
    public static final String REPO = "TaskFlow";
    public static final String RELEASES_PAGE =
            "https://github.com/" + OWNER + "/" + REPO + "/releases";

    private static final String API =
            "https://api.github.com/repos/" + OWNER + "/" + REPO + "/releases/latest";
    private static final String UA = "TaskFlow-Updater";

    /**
     * 版本清单的读取地址，按顺序试（实测过的组合，2026-12）。
     *
     * <p>为什么不直接用 GitHub API：未认证调用只有 60 次/小时/**出口 IP**，
     * 国内宽带大量走运营商大 NAT，同一个出口上几十个人一刷就没了，
     * 用户看到的就是"检查更新失败"。所以主路径改成读仓库里的纯文本 update.txt，
     * 由 jsDelivr（多域名轮换）和 raw 分发，都无限流；API 只作最后兜底。
     *
     * <p>顺序不是随便排的：raw 和 gh-proxy 反代都是"发一版立刻看到一版"，而 jsDelivr 有
     * 大约 12 小时缓存、只能靠 purge 接口刷新 —— 一旦清单缓存旧了，客户端会拿着旧 size
     * 去下新包，校验必然失败。所以 jsDelivr 系列只做兜底，放最后。
     *
     * <p>gh-proxy 顶在前面还兼了另一件事：国内多数网络连不上 raw.githubusercontent.com，
     * 反代通常能通，等于给国内用户留了一条不要账号、不要服务器的路。
     *
     * <p>这几个域名在实测里都会间歇性 TLS 握手失败（手抖式干扰），所以是多个并列 + 顺序重试，
     * 不是"一个主源多个备用"。
     */
    private static final List<String> STATIC_SOURCES = List.of(
            "https://raw.githubusercontent.com/" + OWNER + "/" + REPO + "/main/update.txt",
            "https://gh-proxy.com/https://raw.githubusercontent.com/" + OWNER + "/" + REPO + "/main/update.txt",
            "https://cdn.jsdelivr.net/gh/" + OWNER + "/" + REPO + "@main/update.txt",
            "https://fastly.jsdelivr.net/gh/" + OWNER + "/" + REPO + "@main/update.txt",
            "https://gcore.jsdelivr.net/gh/" + OWNER + "/" + REPO + "@main/update.txt");

    /** 下载地址前缀：空串=直连 GitHub；反代是兜底（ghfast 实测握手被掐，不要加回来）。 */
    private static final List<String> PREFIXES =
            List.of("", "https://gh-proxy.com/", "https://ghproxy.net/");

    private static final Pattern ZIP_URL = Pattern.compile(
            "\"browser_download_url\"\\s*:\\s*\"([^\"]+?-win[^\"]*?\\.zip)\"");

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(6))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /**
     * 一个新版本。
     *
     * <p>size 只用于进度条估算，拿不到就是 0；{@code published} 是这版的发布时间
     * （清单里写 {@code date=}，兜底走 API 时用 published_at），拿不到就是空串——
     * 用户看到一个"什么时候发的"比只看到版本号更能判断要不要现在装。
     *
     * <p>{@code sha256} 是安装包摘要（清单里写 {@code sha256=}）。有它就必须对得上：
     * 反代和 jsDelivr 都可能给你一个旧包或错误页，光靠"zip 里有没有 TaskFlow.exe"
     * 分辨不出"旧版本"和"被截断的压缩包"。空串表示这份清单没提供摘要（走 API 兜底时就是空的）。
     */
    public record Release(String version, String notes, String url, long size, String published,
                          String sha256) {

        /** 发布时间的展示形态：2026-12-25 00:30（UTC+8）；解析不了就原样返回。 */
        public String publishedText() {
            if (published == null || published.isBlank()) {
                return "";
            }
            String s = published.trim();
            try {
                java.time.OffsetDateTime t;
                if (s.endsWith("Z")) {
                    t = java.time.OffsetDateTime.parse(s.replace("Z", "+00:00"));
                } else {
                    t = java.time.OffsetDateTime.parse(s);
                }
                return t.atZoneSameInstant(java.time.ZoneId.systemDefault())
                        .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
            } catch (Exception ignore) {
                // 清单里人手写的 "2026-12-25 00:30" 这种也能直接用
                return s.replace('T', ' ').replace("Z", "");
            }
        }
    }

    private UpdateChecker() {
    }

    /** 当前版本；不是打包形态（源码运行且没给 -Dtaskflow.version）时返回 null。 */
    public static String currentVersion() {
        // 显式覆盖优先（测试/调试时可以模拟旧版本），否则用 jpackage 注入的真实版本
        String v = System.getProperty("taskflow.version");
        if (v != null && !v.isBlank()) {
            return v.trim();
        }
        v = System.getProperty("jpackage.app-version");
        return (v == null || v.isBlank()) ? null : v.trim();
    }

    /** 已是最新返回 null；网络/接口异常直接抛出，由界面决定怎么提示。阻塞方法，别在 FX 线程调。 */
    public static Release check() throws Exception {
        String cur = currentVersion();
        if (cur == null) {
            return null;
        }
        Exception firstErr = null;
        java.util.List<String> errors = new java.util.ArrayList<>();

        // 1) 静态清单（无限流，优先）
        for (String src : STATIC_SOURCES) {
            try {
                String text = get(src, 8);
                if (text == null) {
                    errors.add(host(src) + "=非200");
                    continue;
                }
                Release r = parseProperties(text);
                if (r == null) {
                    errors.add(host(src) + "=格式不对");
                    continue;
                }
                return compare(r.version(), cur) > 0 ? r : null;
            } catch (Exception e) {
                errors.add(host(src) + "=" + brief(e));
                if (firstErr == null) {
                    firstErr = e;
                }
            }
        }

        // 2) GitHub API 兜底（可能被限流，但能拿到完整更新说明）
        try {
            String json = getApi(API);
            if (json == null) {
                return null;
            }
            Release r = parse(json);
            if (r == null || r.version().isEmpty()) {
                return null;
            }
            return compare(r.version(), cur) > 0 ? r : null;
        } catch (Exception e) {
            errors.add("api=" + brief(e));
            if (firstErr == null) {
                firstErr = e;
            }
        }
        throw new IOException("所有源都失败：" + String.join("; ", errors),
                firstErr == null ? null : firstErr);
    }

    private static String host(String url) {
        try {
            return URI.create(url).getHost();
        } catch (Exception e) {
            return "?";
        }
    }

    private static String brief(Exception e) {
        String m = String.valueOf(e.getMessage());
        return m.length() > 40 ? m.substring(0, 40) : m;
    }

    /** 取纯文本；非 200 返回 null。 */
    private static String get(String url, int timeoutSec) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(timeoutSec))
                .header("User-Agent", UA)
                .header("Cache-Control", "no-cache")
                .GET()
                .build();
        HttpResponse<String> resp = CLIENT.send(req,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        return resp.statusCode() == 200 ? resp.body() : null;
    }

    private static String getApi(String url) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("User-Agent", UA)
                .header("Accept", "application/vnd.github+json")
                .GET()
                .build();
        HttpResponse<String> resp = CLIENT.send(req,
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        int sc = resp.statusCode();
        if (sc == 404) {
            return null;                       // 仓库还没有任何 Release
        }
        if (sc == 403) {
            throw new IOException("GitHub 接口限流，过一会儿再试");
        }
        if (sc != 200) {
            throw new IOException("GitHub 接口返回 HTTP " + sc);
        }
        return resp.body();
    }

    /** update.txt（key=value 纯文本）。缺 version 或 url 视为无效。 */
    private static Release parseProperties(String text) throws IOException {
        java.util.Properties p = new java.util.Properties();
        p.load(new java.io.StringReader(text));
        String ver = p.getProperty("version", "").trim();
        String url = p.getProperty("url", "").trim();
        if (ver.isEmpty() || url.isEmpty()) {
            return null;
        }
        long size = 0;
        try {
            size = Long.parseLong(p.getProperty("size", "0").trim());
        } catch (NumberFormatException ignore) {
            size = 0;
        }
        return new Release(ver, p.getProperty("notes", ""), url, size,
                p.getProperty("date", ""), p.getProperty("sha256", "").trim());
    }

    /** 下载安装包到临时文件，返回路径。取消时抛 CancellationException。阻塞方法。 */
    public static Path download(Release r, IntConsumer pct, BooleanSupplier cancelled) throws Exception {
        Exception last = null;
        for (String prefix : PREFIXES) {
            String url = prefix.isEmpty() ? r.url() : prefix + r.url();
            Path tmp = Files.createTempFile("taskflow-update-", ".zip");
            try {
                fetch(url, tmp, r.size(), pct, cancelled);
                if (!isAppImageZip(tmp)) {
                    throw new IOException("下载内容不是 TaskFlow 安装包（镜像可能返回了错误页）");
                }
                // 摘要对不上就别装：宁可让用户再点一次，也不能把旧版/残缺包覆盖上去。
                // 清单里没写摘要（API 兜底）时跳过这一步，不当成失败。
                String want = r.sha256();
                if (want != null && !want.isBlank()) {
                    String got = sha256(tmp);
                    if (!want.equalsIgnoreCase(got)) {
                        throw new IOException("安装包校验不一致（期望 " + want.substring(0, Math.min(12, want.length()))
                                + "…，实际 " + got.substring(0, 12) + "…），可能拿到的是旧包或残缺文件");
                    }
                }
                return tmp;
            } catch (CancellationException ce) {
                Files.deleteIfExists(tmp);
                throw ce;
            } catch (Exception e) {
                last = e;
                Files.deleteIfExists(tmp);
            }
        }
        throw new IOException("下载失败（直连和镜像都试过了）："
                + (last == null ? "" : last.getMessage()), last);
    }

    private static void fetch(String url, Path dest, long expect,
                              IntConsumer pct, BooleanSupplier cancelled) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMinutes(30))
                .header("User-Agent", UA)
                .GET()
                .build();
        HttpResponse<InputStream> resp = CLIENT.send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (resp.statusCode() != 200) {
            throw new IOException("HTTP " + resp.statusCode());
        }
        long total = resp.headers().firstValueAsLong("Content-Length").orElse(expect);
        try (InputStream in = resp.body(); OutputStream out = Files.newOutputStream(dest)) {
            byte[] buf = new byte[1 << 16];
            long done = 0;
            int n;
            while ((n = in.read(buf)) > 0) {
                if (cancelled != null && cancelled.getAsBoolean()) {
                    throw new CancellationException("取消下载");
                }
                out.write(buf, 0, n);
                done += n;
                if (pct != null && total > 0) {
                    pct.accept((int) Math.min(100, done * 100 / total));
                }
            }
        }
    }

    /** 文件的 SHA-256（小写十六进制）。算不出来返回空串，调用方按"没摘要"处理。 */
    public static String sha256(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) {
                md.update(buf, 0, n);
            }
            StringBuilder sb = new StringBuilder(64);
            for (byte b : md.digest()) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    /** 是不是 jpackage app-image 打出来的包：根下必须有 TaskFlow.exe。 */
    private static boolean isAppImageZip(Path zip) {
        try (ZipFile zf = new ZipFile(zip.toFile())) {
            Enumeration<? extends ZipEntry> it = zf.entries();
            while (it.hasMoreElements()) {
                String name = it.nextElement().getName().replace('\\', '/');
                if (name.equals("TaskFlow.exe") || name.endsWith("/TaskFlow.exe")) {
                    return true;
                }
            }
        } catch (Exception ignore) {
            return false;
        }
        return false;
    }

    private static Release parse(String json) {
        String tag = jsonString(json, "tag_name");
        if (tag == null) {
            return null;
        }
        String ver = tag.trim().replaceFirst("^[vV]", "");
        String notes = jsonString(json, "body");
        Matcher m = ZIP_URL.matcher(json);
        if (!m.find()) {
            return null;
        }
        String url = m.group(1);
        long size = 0;
        Matcher s = Pattern.compile("\"size\"\\s*:\\s*(\\d{5,})").matcher(json);
        if (s.find()) {
            try {
                size = Long.parseLong(s.group(1));
            } catch (NumberFormatException ignore) {
                size = 0;
            }
        }
        return new Release(ver, notes == null ? "" : notes, url, size,
                jsonString(json, "published_at"), "");
    }

    /** 取 "key":"value" 的 value，处理常见 JSON 转义。找不到返回 null。 */
    private static String jsonString(String json, String key) {
        String needle = "\"" + key + "\"";
        int i = json.indexOf(needle);
        if (i < 0) {
            return null;
        }
        int colon = json.indexOf(':', i + needle.length());
        if (colon < 0) {
            return null;
        }
        int q = json.indexOf('"', colon + 1);
        if (q < 0) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (int p = q + 1; p < json.length(); p++) {
            char ch = json.charAt(p);
            if (ch == '\\') {
                char nx = json.charAt(++p);
                switch (nx) {
                    case 'n' -> sb.append('\n');
                    case 't' -> sb.append('\t');
                    case 'r' -> sb.append('\r');
                    case 'u' -> {
                        sb.append((char) Integer.parseInt(json.substring(p + 1, p + 5), 16));
                        p += 4;
                    }
                    default -> sb.append(nx);
                }
            } else if (ch == '"') {
                return sb.toString();
            } else {
                sb.append(ch);
            }
        }
        return null;
    }

    /** 语义化版本比较：1.0.10 > 1.0.9（别用字符串比）。 */
    public static int compare(String a, String b) {
        String[] x = a.split("[.\\-+_]");
        String[] y = b.split("[.\\-+_]");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int xi = i < x.length ? num(x[i]) : 0;
            int yi = i < y.length ? num(y[i]) : 0;
            if (xi != yi) {
                return Integer.compare(xi, yi);
            }
        }
        return 0;
    }

    private static int num(String s) {
        try {
            return Integer.parseInt(s.replaceAll("\\D", ""));
        } catch (RuntimeException e) {
            return 0;
        }
    }
}
