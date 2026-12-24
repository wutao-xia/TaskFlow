package com.taskflow.service;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamReader;

/**
 * 读 xlsx（只读第一张表）。
 *
 * <p>不引第三方库：xlsx 就是一个 zip，里面 sharedStrings.xml 存字符串池、
 * worksheets/sheetN.xml 存单元格。够用就行，不处理图表/公式重算/合并单元格。
 * 日期单元格如果是 Excel 序列号（45000 这种），按列名里有"时间/日期/完成"时转成 yyyy-MM-dd。
 */
public final class XlsxImport {

    private XlsxImport() {
    }

    /** 读第一张工作表，返回按行组织的纯文本（空尾列会裁掉）。 */
    public static List<List<String>> read(Path file) throws IOException {
        try (ZipFile zip = new ZipFile(file.toFile())) {
            List<String> shared = readSharedStrings(zip);
            ZipEntry sheet = null;
            List<String> candidates = new ArrayList<>();
            var en = zip.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                String n = e.getName();
                if (n.startsWith("xl/worksheets/sheet") && n.endsWith(".xml")) {
                    candidates.add(n);
                }
            }
            candidates.sort(String::compareTo);
            if (candidates.isEmpty()) {
                throw new IOException("这个文件里没有工作表，可能不是 xlsx");
            }
            sheet = zip.getEntry(candidates.get(0));
            if (sheet == null) {
                throw new IOException("读不到工作表内容");
            }
            List<List<String>> rows = new ArrayList<>();
            try (InputStream in = zip.getInputStream(sheet)) {
                parseSheet(in, shared, rows);
            }
            // 去掉完全空白的行（Excel 里常有几百行空格式）
            List<List<String>> out = new ArrayList<>();
            for (List<String> r : rows) {
                boolean any = false;
                for (String c : r) {
                    if (c != null && !c.isBlank()) {
                        any = true;
                        break;
                    }
                }
                if (any) {
                    out.add(r);
                }
            }
            return out;
        }
    }

    private static List<String> readSharedStrings(ZipFile zip) throws IOException {
        List<String> out = new ArrayList<>();
        ZipEntry e = zip.getEntry("xl/sharedStrings.xml");
        if (e == null) {
            return out;
        }
        XMLInputFactory f = factory();
        try (InputStream in = zip.getInputStream(e)) {
            XMLStreamReader r = f.createXMLStreamReader(in, StandardCharsets.UTF_8.name());
            StringBuilder sb = null;
            while (r.hasNext()) {
                int ev = r.next();
                if (ev == XMLStreamConstants.START_ELEMENT) {
                    String n = r.getLocalName();
                    if ("si".equals(n)) {
                        sb = new StringBuilder();
                    } else if ("t".equals(n) && sb != null) {
                        sb.append(r.getElementText());
                    }
                } else if (ev == XMLStreamConstants.END_ELEMENT && "si".equals(r.getLocalName())) {
                    out.add(sb == null ? "" : sb.toString());
                    sb = null;
                }
            }
            r.close();
        } catch (Exception ex) {
            // 字符串池坏了不致命，单元格会回退成数字/空
        }
        return out;
    }

    private static void parseSheet(InputStream in, List<String> shared, List<List<String>> rows)
            throws IOException {
        XMLInputFactory f = factory();
        Map<Integer, String> cur = new LinkedHashMap<>();
        String headerHint = "";
        int rowIdx = 0;
        try {
            XMLStreamReader r = f.createXMLStreamReader(in, StandardCharsets.UTF_8.name());
            while (r.hasNext()) {
                int ev = r.next();
                if (ev == XMLStreamConstants.START_ELEMENT && "row".equals(r.getLocalName())) {
                    cur = new LinkedHashMap<>();
                } else if (ev == XMLStreamConstants.START_ELEMENT && "c".equals(r.getLocalName())) {
                    String ref = attr(r, "r");
                    String type = attr(r, "t");
                    int col = col(ref);
                    String val = cellValue(r, type, shared);
                    if (val != null && !val.isEmpty()) {
                        if (rowIdx == 0 && val.contains("任务名称")) {
                            headerHint = val;
                        }
                        boolean dateCol = rowIdx > 0 && headerHint != null
                                && (headerHint.contains("时间") || headerHint.contains("日期")
                                || headerHint.contains("完成"))
                                && val.matches("\\d{5}(\\.\\d+)?");
                        cur.put(col, dateCol ? serialDate(val) : val);
                    }
                } else if (ev == XMLStreamConstants.END_ELEMENT && "row".equals(r.getLocalName())) {
                    int max = -1;
                    for (Integer k : cur.keySet()) {
                        max = Math.max(max, k);
                    }
                    List<String> line = new ArrayList<>();
                    for (int i = 0; i <= max; i++) {
                        line.add(cur.getOrDefault(i, ""));
                    }
                    rows.add(line);
                    rowIdx++;
                }
            }
            r.close();
        } catch (IOException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IOException("解析 Excel 失败：" + ex.getMessage(), ex);
        }
    }

    /** 读一个单元格，读完后 reader 停在 END_ELEMENT(c) 之后。 */
    private static String cellValue(XMLStreamReader r, String type, List<String> shared)
            throws Exception {
        StringBuilder v = new StringBuilder();
        StringBuilder inline = new StringBuilder();
        boolean inV = false;
        boolean inIs = false;
        while (r.hasNext()) {
            int ev = r.next();
            if (ev == XMLStreamConstants.START_ELEMENT) {
                String n = r.getLocalName();
                if ("v".equals(n)) {
                    inV = true;
                } else if ("is".equals(n)) {
                    inIs = true;
                } else if ("t".equals(n) && inIs) {
                    inline.append(r.getElementText());
                }
            } else if (ev == XMLStreamConstants.CHARACTERS || ev == XMLStreamConstants.CDATA) {
                if (inV) {
                    v.append(r.getText());
                }
            } else if (ev == XMLStreamConstants.END_ELEMENT) {
                String n = r.getLocalName();
                if ("v".equals(n)) {
                    inV = false;
                } else if ("is".equals(n)) {
                    inIs = false;
                } else if ("c".equals(n)) {
                    break;
                }
            }
        }
        String raw = v.toString();
        if ("s".equals(type)) {
            try {
                int i = (int) Double.parseDouble(raw.trim());
                return i >= 0 && i < shared.size() ? shared.get(i) : "";
            } catch (Exception ex) {
                return "";
            }
        }
        if ("inlineStr".equals(type)) {
            return inline.toString();
        }
        if ("b".equals(type)) {
            return "1".equals(raw.trim()) ? "是" : "否";
        }
        String s = raw.trim();
        if (s.endsWith(".0") && s.matches("-?\\d+\\.0")) {
            s = s.substring(0, s.length() - 2);
        }
        return s;
    }

    private static String serialDate(String raw) {
        try {
            double d = Double.parseDouble(raw);
            long days = (long) Math.floor(d);
            return LocalDate.of(1899, 12, 30).plusDays(days).toString();
        } catch (Exception ex) {
            return raw;
        }
    }

    /** A1 -> 0，AB12 -> 27。 */
    private static int col(String ref) {
        if (ref == null) {
            return 0;
        }
        int n = 0;
        for (int i = 0; i < ref.length(); i++) {
            char c = ref.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                n = n * 26 + (c - 'A' + 1);
            } else {
                break;
            }
        }
        return Math.max(0, n - 1);
    }

    private static String attr(XMLStreamReader r, String name) {
        for (int i = 0; i < r.getAttributeCount(); i++) {
            if (name.equals(r.getAttributeLocalName(i))) {
                return r.getAttributeValue(i);
            }
        }
        return null;
    }

    private static XMLInputFactory factory() {
        XMLInputFactory f = XMLInputFactory.newInstance();
        // 本地文件，禁掉 DTD 外部实体更稳妥
        try {
            f.setProperty(XMLInputFactory.SUPPORT_DTD, false);
            f.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            f.setProperty(XMLInputFactory.IS_COALESCING, true);
        } catch (Exception ignored) {
            // 老实现不支持这些属性就算了
        }
        return f;
    }
}
