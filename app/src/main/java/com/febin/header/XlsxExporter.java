package com.febin.header;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 零依赖 OOXML 导出器：直接手写 SpreadsheetML，产出可被 Excel / WPS 打开的多 Sheet .xlsx。 */
public final class XlsxExporter {

    public static final class Sheet {
        public final String name;
        public final String[] headers;
        public final List<List<String>> rows = new ArrayList<>();
        public Sheet(String name, String[] headers) {
            this.name = safeSheetName(name);
            this.headers = headers;
        }
        public void add(Map<String, String> row, String[] keys) {
            List<String> r = new ArrayList<>();
            for (String k : keys) {
                String v = row == null ? "" : row.get(k);
                if (v == null) v = "";
                if (v.matches("^\\d{12,15}$")) v = Db.fmt(v);
                if ("status".equals(k)) {
                    if ("CURRENT".equals(v)) v = "当前生效";
                    else if ("REPLACED".equals(v)) v = "已换下（历史）";
                    else if (Schema.V_ACTIVE.equals(v)) v = "启用中";
                    else if (Schema.V_DISABLED.equals(v)) v = "已停用";
                    else if ("SUPERSEDED".equals(v)) v = "已被新指派替代（历史）";
                    else v = Schema.statusLabel(v);
                }
                if ("role".equals(k) || "created_by_role".equals(k)
                        || "assigned_by_role".equals(k) || "accepted_by_role".equals(k)) {
                    v = Schema.roleLabel(v);
                }
                if ("kind".equals(k)) v = Schema.assignKindLabel(v);
                if ("version_source".equals(k) || "sw_version_source".equals(k)) {
                    v = Schema.versionSourceLabel(v);
                }
                if ("version_type".equals(k)) v = Schema.versionTypeLabel(v);
                if ("accessory_snapshot".equals(k)) v = Db.accessoryText(v);
                if ("doc_type".equals(k)) v = Schema.docLabel(v);
                if ("is_legacy".equals(k)) v = ("1".equals(v) || "true".equalsIgnoreCase(v))
                        ? "是（存量补录）" : "否";
                if ("match_type".equals(k)) v = Schema.matchLabel(v);
                if ("purpose".equals(k)) v = Schema.purposeLabel(v);
                if ("category".equals(k) || "partner_category".equals(k)) {
                    v = Schema.componentLabel(v);
                }
                if ("result".equals(k)) v = "HIT".equals(v) ? "查到了"
                        : "MISS".equals(v) ? "没查到"
                        : "PASS".equals(v) ? "验收通过"
                        : "REJECT".equals(v) ? "退回整改" : v;
                if ("input_method".equals(k)) v = "CAMERA".equals(v) ? "相机扫码"
                        : "MANUAL".equals(v) ? "手输 / 扫码枪" : v;
                if ("source".equals(k)) {
                    if (Schema.CP_AS_BUILT.equals(v)) v = "出厂配置";
                    else if (Schema.CP_REPLACED.equals(v)) v = "现场更换";
                    else if (Schema.CP_LEGACY.equals(v) || Schema.SRC_LEGACY.equals(v)) v = "存量补录";
                    else if (Schema.SRC_ERP.equals(v)) v = "ERP";
                    else if (Schema.SRC_MANUAL.equals(v)) v = "手工登记";
                }
                r.add(v);
            }
            rows.add(r);
        }
        public void add(String[] values) {
            List<String> r = new ArrayList<>();
            for (String v : values) r.add(v == null ? "" : v);
            rows.add(r);
        }
    }

    private static String safeSheetName(String s) {
        String t = s == null ? "Sheet" : s.replaceAll("[\\[\\]\\*\\?/\\\\:]", "_");
        return t.length() > 28 ? t.substring(0, 28) : t;
    }

    /** 写到一个 .xlsx 文件并返回可读路径。 */
    public static String export(Context c, List<Sheet> sheets) throws Exception {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmm", Locale.getDefault()).format(new Date());
        String fileName = "标头台账-" + stamp + ".xlsx";
        OutputStream out = null;
        Uri uri = null;
        File fallback = null;
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
            v.put(MediaStore.Downloads.MIME_TYPE,
                    "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
            v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/HeaderRegistry");
            uri = c.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri != null) out = c.getContentResolver().openOutputStream(uri);
        }
        if (out == null) {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), "HeaderRegistry");
            if (!dir.exists() && !dir.mkdirs()) dir = c.getExternalFilesDir(null);
            if (dir == null) dir = c.getFilesDir();
            fallback = new File(dir, fileName);
            out = new java.io.FileOutputStream(fallback);
        }
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            put(zip, "[Content_Types].xml", contentTypes(sheets.size()));
            put(zip, "_rels/.rels", rootRels());
            put(zip, "xl/workbook.xml", workbook(sheets));
            put(zip, "xl/_rels/workbook.xml.rels", workbookRels(sheets.size()));
            put(zip, "xl/styles.xml", styles());
            for (int i = 0; i < sheets.size(); i++) {
                put(zip, "xl/worksheets/sheet" + (i + 1) + ".xml", sheetXml(sheets.get(i)));
            }
        }
        if (uri != null) return "下载/HeaderRegistry/" + fileName;
        return fallback == null ? fileName : fallback.getAbsolutePath();
    }

    private static void put(ZipOutputStream z, String name, String xml) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(xml.getBytes(StandardCharsets.UTF_8));
        z.closeEntry();
    }

    private static String contentTypes(int n) {
        StringBuilder s = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                .append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
                .append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
                .append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
                .append("<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>")
                .append("<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>");
        for (int i = 1; i <= n; i++) {
            s.append("<Override PartName=\"/xl/worksheets/sheet").append(i)
                    .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
        }
        return s.append("</Types>").toString();
    }

    private static String rootRels() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
                + "</Relationships>";
    }

    private static String workbook(List<Sheet> sheets) {
        StringBuilder s = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                .append("<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" ")
                .append("xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\"><sheets>");
        for (int i = 0; i < sheets.size(); i++) {
            s.append("<sheet name=\"").append(esc(sheets.get(i).name))
                    .append("\" sheetId=\"").append(i + 1)
                    .append("\" r:id=\"rId").append(i + 1).append("\"/>");
        }
        return s.append("</sheets></workbook>").toString();
    }

    private static String workbookRels(int n) {
        StringBuilder s = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                .append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">");
        for (int i = 1; i <= n; i++) {
            s.append("<Relationship Id=\"rId").append(i)
                    .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet")
                    .append(i).append(".xml\"/>");
        }
        s.append("<Relationship Id=\"rId").append(n + 1)
                .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>");
        return s.append("</Relationships>").toString();
    }

    private static String styles() {
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                + "<fonts count=\"1\"><font><sz val=\"11\"/><name val=\"Calibri\"/></font></fonts>"
                + "<fills count=\"2\"><fill><patternFill patternType=\"none\"/></fill>"
                + "<fill><patternFill patternType=\"gray125\"/></fill></fills>"
                + "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
                + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                + "<cellXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/></cellXfs>"
                + "<cellStyles count=\"1\"><cellStyle name=\"Normal\" xfId=\"0\" builtinId=\"0\"/></cellStyles>"
                + "</styleSheet>";
    }

    private static String sheetXml(Sheet sh) {
        StringBuilder s = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                .append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">")
                .append("<sheetViews><sheetView workbookViewId=\"0\"/></sheetViews>")
                .append("<sheetFormatPr defaultRowHeight=\"15\"/>")
                .append("<cols>");
        for (int i = 0; i < sh.headers.length; i++) {
            s.append("<col min=\"").append(i + 1).append("\" max=\"").append(i + 1)
                    .append("\" width=\"20\" customWidth=\"1\"/>");
        }
        s.append("</cols><sheetData>");
        s.append(rowXml(1, java.util.Arrays.asList(sh.headers)));
        for (int i = 0; i < sh.rows.size(); i++) s.append(rowXml(i + 2, sh.rows.get(i)));
        return s.append("</sheetData></worksheet>").toString();
    }

    private static String rowXml(int r, List<String> values) {
        StringBuilder s = new StringBuilder("<row r=\"").append(r).append("\">");
        for (int i = 0; i < values.size(); i++) {
            String v = values.get(i);
            if (v == null) v = "";
            if (v.length() > 32000) v = v.substring(0, 32000);
            s.append("<c r=\"").append(colName(i)).append(r).append("\" t=\"inlineStr\"><is><t xml:space=\"preserve\">")
                    .append(esc(v)).append("</t></is></c>");
        }
        return s.append("</row>").toString();
    }

    private static String colName(int i) {
        StringBuilder s = new StringBuilder();
        int n = i + 1;
        while (n > 0) {
            int rem = (n - 1) % 26;
            s.insert(0, (char) ('A' + rem));
            n = (n - 1) / 26;
        }
        return s.toString();
    }

    private static String esc(String v) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < v.length(); i++) {
            char ch = v.charAt(i);
            switch (ch) {
                case '&': s.append("&amp;"); break;
                case '<': s.append("&lt;"); break;
                case '>': s.append("&gt;"); break;
                case '"': s.append("&quot;"); break;
                case '\'': s.append("&apos;"); break;
                default:
                    if (ch < 0x20 && ch != '\n' && ch != '\r' && ch != '\t') s.append(' ');
                    else s.append(ch);
            }
        }
        return s.toString();
    }

    private XlsxExporter() {}
}
