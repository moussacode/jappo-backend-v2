package sn.jappo.shared.i18n;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Texte à traduire plus tard : une clé et ses paramètres, rendus dans la langue de celui qui le lit
 * (erreur rendue dans la langue de la requête, notification dans celle du destinataire…).
 * {@code count} non nul : texte au pluriel ({@code key.one} / {@code key.other}).
 *
 * <p>Se range en JSON ({@link #toMap()}, {@link #fromMap(Map)}) : une notification enregistrée garde
 * sa clé et se lit ensuite dans la langue du moment.
 */
public record Text(String key, Map<String, Object> params, Long count) {

    public Text {
        params = params == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(params));
    }

    /** Paramètres par paires nom, valeur. */
    public static Text of(String key, Object... params) {
        return new Text(key, pairs(params), null);
    }

    public static Text plural(String key, long count, Object... params) {
        return new Text(key, pairs(params), count);
    }

    public String in(String language) {
        Object[] flat = flatten();
        return count == null ? Messages.in(language, key, flat) : Messages.pluralIn(language, key, count, flat);
    }

    /** Dans la langue de la requête en cours. */
    public String current() {
        return in(Languages.current());
    }

    /** En français : pour les journaux et les messages d'exception. */
    @Override
    public String toString() {
        return in(Languages.DEFAULT);
    }

    // ------------------------------------------------------------------ JSON

    public Map<String, Object> toMap() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("key", key);
        if (count != null) out.put("count", count);
        if (!params.isEmpty()) {
            Map<String, Object> values = new LinkedHashMap<>();
            params.forEach((name, value) -> values.put(name, switch (value) {
                case null -> null;
                case Text t -> t.toMap();
                case Moment m -> m.toMap();
                default -> value;
            }));
            out.put("params", values);
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    public static Text fromMap(Map<String, Object> map) {
        Map<String, Object> values = new LinkedHashMap<>();
        Object raw = map.get("params");
        if (raw instanceof Map<?, ?> params) {
            ((Map<String, Object>) params).forEach((name, value) -> values.put(name, value instanceof Map<?, ?> nested
                    ? (nested.containsKey("key") ? fromMap((Map<String, Object>) nested) : Moment.fromMap((Map<String, Object>) nested))
                    : value));
        }
        Object count = map.get("count");
        return new Text(String.valueOf(map.get("key")), values, count instanceof Number n ? n.longValue() : null);
    }

    /** Valeur rangée en JSON : un texte ({@code {key…}}) ou une chaîne déjà rédigée (anciennes données). */
    @SuppressWarnings("unchecked")
    public static String render(Object stored, String language) {
        if (stored instanceof Map<?, ?> map && map.containsKey("key")) return fromMap((Map<String, Object>) map).in(language);
        return stored == null ? null : String.valueOf(stored);
    }

    // ------------------------------------------------------------------ interne

    private static Map<String, Object> pairs(Object[] params) {
        if (params.length % 2 != 0) throw new IllegalArgumentException("Paramètres par paires nom, valeur");
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < params.length; i += 2) values.put(String.valueOf(params[i]), params[i + 1]);
        return values;
    }

    private Object[] flatten() {
        Object[] flat = new Object[params.size() * 2];
        int i = 0;
        for (Map.Entry<String, Object> e : params.entrySet()) {
            flat[i++] = e.getKey();
            flat[i++] = e.getValue();
        }
        return flat;
    }
}
