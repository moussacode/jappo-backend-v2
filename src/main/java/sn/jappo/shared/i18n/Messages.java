package sn.jappo.shared.i18n;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;
import java.util.ResourceBundle;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Textes du serveur (erreurs, emails, notifications, rapports…), rangés par clé dans
 * src/main/resources/i18n/messages.properties (français, la référence) et messages_<langue>.properties.
 * Une clé absente d'une langue retombe sur le français : un texte n'est jamais vide.
 *
 * <p>Paramètres nommés entre accolades, comme côté écran : {@code Bonjour {name}}. On les passe par
 * paires nom, valeur : {@code Messages.t("mail.hello", "name", "Awa")}. Une valeur peut être un
 * {@link Text} (traduit dans la même langue) ou une {@link Moment} (date mise en forme selon la langue).
 *
 * <p>Pluriels : {@code key.one} et {@code key.other}, choisis selon la langue (en français, 0 et 1 sont
 * au singulier) ; le nombre est disponible dans le paramètre {@code {count}}.
 *
 * <p>Ajouter une langue : un fichier messages_<code>.properties et le code dans {@link Languages}.
 */
public final class Messages {

    private static final Logger log = LoggerFactory.getLogger(Messages.class);
    private static final String BUNDLE = "i18n/messages";
    private static final ResourceBundle.Control CONTROL =
            ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES);
    private static final Pattern PARAM = Pattern.compile("\\{(\\w+)}");

    private Messages() {
    }

    /** Texte dans la langue de la requête en cours. */
    public static String t(String key, Object... params) {
        return in(Languages.current(), key, params);
    }

    /** Texte au pluriel, dans la langue de la requête en cours. */
    public static String tp(String key, long count, Object... params) {
        return pluralIn(Languages.current(), key, count, params);
    }

    /** Texte dans une langue donnée (email d'une personne, notification…). */
    public static String in(String language, String key, Object... params) {
        return format(language, raw(language, key), toMap(params));
    }

    public static String pluralIn(String language, String key, long count, Object... params) {
        Map<String, Object> values = toMap(params);
        values.put("count", count);
        return format(language, raw(language, key + "." + pluralCategory(language, count)), values);
    }

    /** La clé existe-t-elle (en français, la référence) ? */
    public static boolean has(String key) {
        return bundle(Languages.DEFAULT).containsKey(key);
    }

    /** Texte brut d'une clé (sans paramètres remplacés), ou null s'il manque. */
    public static String rawOrNull(String language, String key) {
        try {
            return bundle(language).getString(key);
        } catch (MissingResourceException e) {
            return null;
        }
    }

    /** « one » ou « other », selon les règles de la langue. */
    static String pluralCategory(String language, long count) {
        return switch (language) {
            case "fr" -> count == 0 || count == 1 ? "one" : "other";
            default -> count == 1 ? "one" : "other";
        };
    }

    /** Date mise en forme selon la langue : le motif vient de la clé {@code date.<style>}. */
    public static String date(String language, TemporalAccessor value, String style) {
        String pattern = raw(language, "date." + style);
        // Java ne connaît pas le shingazidja : ses dates prennent les noms de mois français, comme aux Comores.
        Locale locale = Locale.of(language.equals("zdj") ? "fr" : language);
        return DateTimeFormatter.ofPattern(pattern, locale).format(value);
    }

    public static String date(String language, Instant instant, ZoneId zone, String style) {
        return date(language, instant.atZone(zone), style);
    }

    public static String date(String language, LocalDate day, String style) {
        return date(language, (TemporalAccessor) day, style);
    }

    // ------------------------------------------------------------------ interne

    private static ResourceBundle bundle(String language) {
        String lang = Languages.normalize(language);
        return ResourceBundle.getBundle(BUNDLE, Locale.of(lang == null ? Languages.DEFAULT : lang), CONTROL);
    }

    /** Une clé manquante ne casse jamais une réponse : on la signale et on l'affiche telle quelle (I18nTest l'interdit). */
    private static String raw(String language, String key) {
        String text = rawOrNull(language, key);
        if (text == null) {
            log.warn("Texte manquant dans i18n/messages : {}", key);
            return key;
        }
        return text;
    }

    private static Map<String, Object> toMap(Object[] params) {
        if (params.length % 2 != 0) throw new IllegalArgumentException("Paramètres par paires nom, valeur");
        Map<String, Object> values = new LinkedHashMap<>();
        for (int i = 0; i < params.length; i += 2) values.put(String.valueOf(params[i]), params[i + 1]);
        return values;
    }

    static String format(String language, String text, Map<String, ?> values) {
        if (values.isEmpty() || text.indexOf('{') < 0) return text;
        Matcher m = PARAM.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String name = m.group(1);
            String value = values.containsKey(name) ? render(language, values.get(name)) : m.group();
            m.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        return m.appendTail(out).toString();
    }

    static String render(String language, Object value) {
        if (value == null) return "";
        if (value instanceof Text text) return text.in(language);
        if (value instanceof Moment moment) return moment.in(language);
        return String.valueOf(value);
    }
}
