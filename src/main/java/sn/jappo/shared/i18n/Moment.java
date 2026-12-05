package sn.jappo.shared.i18n;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Date à mettre en forme dans la langue du lecteur : un instant (avec le fuseau de la structure) ou
 * un jour. Le style choisit le motif ({@code date.<style>} dans messages.properties) ; le style
 * {@code dayTime} assemble le jour et l'heure ({@code date.dayTime} : « {day} à {time} »).
 */
public record Moment(Instant at, ZoneId zone, LocalDate day, String style) {

    public static Moment of(Instant at, ZoneId zone, String style) {
        return new Moment(at, zone, null, style);
    }

    public static Moment of(LocalDate day, String style) {
        return new Moment(null, null, day, style);
    }

    public String in(String language) {
        if (day != null) return Messages.date(language, day, style);
        if ("dayTime".equals(style)) {
            return Messages.in(language, "date.dayTime",
                    "day", Messages.date(language, at, zone, "day"), "time", Messages.date(language, at, zone, "time"));
        }
        return Messages.date(language, at, zone, style);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        if (day != null) out.put("day", day.toString());
        if (at != null) out.put("at", at.toString());
        if (zone != null) out.put("zone", zone.getId());
        out.put("style", style);
        return out;
    }

    public static Moment fromMap(Map<String, Object> map) {
        Object day = map.get("day");
        Object at = map.get("at");
        Object zone = map.get("zone");
        return new Moment(at == null ? null : Instant.parse(at.toString()), zone == null ? null : ZoneId.of(zone.toString()),
                day == null ? null : LocalDate.parse(day.toString()), String.valueOf(map.get("style")));
    }
}
