package sn.jappo.shared.export;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Classeur Excel (.xlsx) minimal, sans bibliothèque : un .xlsx est un zip de fichiers XML
 * (Office Open XML). Plusieurs feuilles ; en-tête en gras, figée, avec filtres ; textes, nombres,
 * dates (format jj/mm/aaaa) et pourcentages. Les textes sont écrits en ligne (pas de table partagée).
 */
public final class Xlsx {

    /** Une colonne : son titre et sa largeur (en caractères). */
    public record Column(String title, int width) {
    }

    /** Un pourcentage, de 0 à 100 : affiché « 42 % » et calculable dans Excel. */
    public record Percent(double value) {
    }

    /**
     * Une feuille. Les valeurs d'une ligne : {@link String}, {@link Number}, {@link LocalDate},
     * {@link Percent} ou {@code null} (cellule vide).
     */
    public record Sheet(String name, List<Column> columns, List<List<Object>> rows, boolean header) {
        public Sheet(String name, List<Column> columns, List<List<Object>> rows) {
            this(name, columns, rows, true);
        }
    }

    /** Un texte en gras (titre de section). */
    public record Bold(String text) {
    }

    /** Un paragraphe : le texte revient à la ligne dans la largeur de la colonne. */
    public record Paragraph(String text) {
    }

    private static final LocalDate EXCEL_EPOCH = LocalDate.of(1899, 12, 30);
    // Styles : 0 normal, 1 en-tête, 2 date, 3 pourcentage, 4 texte à la ligne
    private static final int HEADER = 1, DATE = 2, PERCENT = 3, BOLD = 4, WRAP = 5;

    private Xlsx() {
    }

    public static byte[] write(List<Sheet> sheets) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes, StandardCharsets.UTF_8)) {
            put(zip, "[Content_Types].xml", contentTypes(sheets.size()));
            put(zip, "_rels/.rels", """
                    <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                    <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">\
                    <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>\
                    </Relationships>""");
            put(zip, "xl/workbook.xml", workbook(sheets));
            put(zip, "xl/_rels/workbook.xml.rels", workbookRels(sheets.size()));
            put(zip, "xl/styles.xml", STYLES);
            for (int i = 0; i < sheets.size(); i++) put(zip, "xl/worksheets/sheet" + (i + 1) + ".xml", sheet(sheets.get(i)));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private static void put(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String contentTypes(int count) {
        StringBuilder s = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">\
                <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>\
                <Default Extension="xml" ContentType="application/xml"/>\
                <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>\
                <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""");
        for (int i = 1; i <= count; i++) {
            s.append("<Override PartName=\"/xl/worksheets/sheet").append(i)
                    .append(".xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>");
        }
        return s.append("</Types>").toString();
    }

    private static String workbook(List<Sheet> sheets) {
        StringBuilder s = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" \
                xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>""");
        for (int i = 0; i < sheets.size(); i++) {
            s.append("<sheet name=\"").append(escape(sheetName(sheets.get(i).name()))).append("\" sheetId=\"").append(i + 1)
                    .append("\" r:id=\"rId").append(i + 1).append("\"/>");
        }
        s.append("</sheets><definedNames>");
        for (int i = 0; i < sheets.size(); i++) {
            Sheet sheet = sheets.get(i);
            if (!sheet.header() || sheet.columns().isEmpty()) continue;
            s.append("<definedName name=\"_xlnm._FilterDatabase\" localSheetId=\"").append(i).append("\" hidden=\"1\">'")
                    .append(escape(sheetName(sheet.name()).replace("'", "''"))).append("'!$A$1:$")
                    .append(column(sheet.columns().size() - 1)).append('$').append(sheet.rows().size() + 1).append("</definedName>");
        }
        return s.append("</definedNames></workbook>").toString();
    }

    private static String workbookRels(int count) {
        StringBuilder s = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">""");
        for (int i = 1; i <= count; i++) {
            s.append("<Relationship Id=\"rId").append(i)
                    .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet")
                    .append(i).append(".xml\"/>");
        }
        s.append("<Relationship Id=\"rId").append(count + 1)
                .append("\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>");
        return s.append("</Relationships>").toString();
    }

    private static final String STYLES = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">\
            <numFmts count="1"><numFmt numFmtId="164" formatCode="dd/mm/yyyy"/></numFmts>\
            <fonts count="2"><font><sz val="11"/><name val="Calibri"/></font><font><b/><sz val="11"/><name val="Calibri"/></font></fonts>\
            <fills count="3"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill>\
            <fill><patternFill patternType="solid"><fgColor rgb="FFF2F2F2"/><bgColor indexed="64"/></patternFill></fill></fills>\
            <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>\
            <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>\
            <cellXfs count="6">\
            <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>\
            <xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"/>\
            <xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>\
            <xf numFmtId="9" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>\
            <xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/>\
            <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0" applyAlignment="1"><alignment wrapText="1" vertical="top"/></xf>\
            </cellXfs>\
            <cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>\
            </styleSheet>""";

    private static String sheet(Sheet sheet) {
        StringBuilder s = new StringBuilder("""
                <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""");
        boolean hasHeader = sheet.header() && !sheet.columns().isEmpty();
        if (hasHeader) {
            s.append("<sheetViews><sheetView workbookViewId=\"0\"><pane ySplit=\"1\" topLeftCell=\"A2\" activePane=\"bottomLeft\" state=\"frozen\"/>")
                    .append("</sheetView></sheetViews>");
        }
        if (!sheet.columns().isEmpty()) {
            s.append("<cols>");
            for (int c = 0; c < sheet.columns().size(); c++) {
                s.append("<col min=\"").append(c + 1).append("\" max=\"").append(c + 1).append("\" width=\"")
                        .append(Math.max(6, sheet.columns().get(c).width())).append("\" customWidth=\"1\"/>");
            }
            s.append("</cols>");
        }
        s.append("<sheetData>");
        int r = 1;
        if (hasHeader) {
            s.append("<row r=\"1\">");
            for (int c = 0; c < sheet.columns().size(); c++) text(s, c, r, sheet.columns().get(c).title(), HEADER);
            s.append("</row>");
            r++;
        }
        for (List<Object> row : sheet.rows()) {
            s.append("<row r=\"").append(r).append("\">");
            for (int c = 0; c < row.size(); c++) cell(s, c, r, row.get(c));
            s.append("</row>");
            r++;
        }
        s.append("</sheetData>");
        if (hasHeader && !sheet.rows().isEmpty()) {
            s.append("<autoFilter ref=\"A1:").append(column(sheet.columns().size() - 1)).append(r - 1).append("\"/>");
        }
        return s.append("</worksheet>").toString();
    }

    private static void cell(StringBuilder s, int c, int r, Object value) {
        switch (value) {
            case null -> { }
            case Bold b -> text(s, c, r, b.text(), BOLD);
            case Paragraph p -> text(s, c, r, p.text(), WRAP);
            case Percent p -> s.append("<c r=\"").append(column(c)).append(r).append("\" s=\"").append(PERCENT).append("\"><v>")
                    .append(p.value() / 100.0).append("</v></c>");
            case Number n -> s.append("<c r=\"").append(column(c)).append(r).append("\"><v>").append(n).append("</v></c>");
            case LocalDate d -> s.append("<c r=\"").append(column(c)).append(r).append("\" s=\"").append(DATE).append("\"><v>")
                    .append(ChronoUnit.DAYS.between(EXCEL_EPOCH, d)).append("</v></c>");
            default -> text(s, c, r, value.toString(), 0);
        }
    }

    private static void text(StringBuilder s, int c, int r, String value, int style) {
        s.append("<c r=\"").append(column(c)).append(r).append("\" t=\"inlineStr\"");
        if (style != 0) s.append(" s=\"").append(style).append('"');
        s.append("><is><t xml:space=\"preserve\">").append(escape(value)).append("</t></is></c>");
    }

    /** A, B, … Z, AA, AB… */
    static String column(int index) {
        StringBuilder name = new StringBuilder();
        int i = index + 1;
        while (i > 0) {
            int rem = (i - 1) % 26;
            name.insert(0, (char) ('A' + rem));
            i = (i - 1) / 26;
        }
        return name.toString();
    }

    /** Excel refuse certains caractères et plus de 31 caractères dans un nom de feuille. */
    private static String sheetName(String name) {
        String clean = name.replaceAll("[\\\\/?*\\[\\]:]", " ").strip();
        if (clean.isEmpty()) clean = "Feuille";
        return clean.length() > 31 ? clean.substring(0, 31) : clean;
    }

    /** Échappe le XML et retire les caractères de contrôle interdits. */
    private static String escape(String value) {
        StringBuilder out = new StringBuilder(value.length());
        for (char ch : value.toCharArray()) {
            switch (ch) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                default -> {
                    if (ch < 0x20 && ch != '\t' && ch != '\n' && ch != '\r') continue;
                    out.append(ch);
                }
            }
        }
        return out.toString();
    }
}
