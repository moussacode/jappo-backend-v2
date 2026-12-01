package sn.jappo.shared.export;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * CSV pour Excel en français : séparateur « ; », UTF-8 avec BOM (les accents s'affichent), dates
 * jj/mm/aaaa. Les cellules qui commencent par = + - @ sont protégées (injection de formule).
 */
public final class Csv {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private Csv() {
    }

    public static byte[] write(List<String> header, List<List<Object>> rows) {
        StringBuilder s = new StringBuilder("﻿");
        line(s, header.stream().map(h -> (Object) h).toList());
        rows.forEach(row -> line(s, row));
        return s.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void line(StringBuilder s, List<Object> cells) {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) s.append(';');
            s.append(cell(cells.get(i)));
        }
        s.append("\r\n");
    }

    private static String cell(Object value) {
        String text = switch (value) {
            case null -> "";
            case Xlsx.Bold b -> b.text();
            case Xlsx.Paragraph p -> p.text();
            case Xlsx.Percent p -> Math.round(p.value()) + " %";
            case LocalDate d -> DATE.format(d);
            case Double d -> String.valueOf(d).replace('.', ',');
            default -> value.toString();
        };
        if (!text.isEmpty() && "=+-@".indexOf(text.charAt(0)) >= 0 && !(value instanceof Number)) text = "'" + text;
        if (text.contains(";") || text.contains("\"") || text.contains("\n") || text.contains("\r")) {
            text = "\"" + text.replace("\"", "\"\"") + "\"";
        }
        return text;
    }
}
