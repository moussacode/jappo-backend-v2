package sn.jappo.shared.i18n;

import org.springframework.context.i18n.LocaleContext;
import org.springframework.context.i18n.LocaleContextHolder;

import java.util.List;
import java.util.Locale;

/**
 * Langues de JAPPO. La langue d'une requête vient de l'en-tête Accept-Language que l'écran envoie
 * toujours (voir CoreConfig#localeResolver). Ajouter une langue : l'ajouter ici, à la contrainte
 * des colonnes `locale` (migration), un fichier i18n/messages_<code>.properties (textes du
 * serveur, voir {@link Messages}) et un fichier de textes côté écran.
 */
public final class Languages {

    public static final String DEFAULT = "fr";
    /** Étape 49 : wolof et shingazidja (comorien de Grande Comore, ISO 639-3 « zdj »). */
    public static final List<String> SUPPORTED = List.of("fr", "en", "wo", "zdj");
    public static final List<Locale> LOCALES = SUPPORTED.stream().map(Locale::of).toList();

    private Languages() {
    }

    /** Code reconnu (« en », « EN », « en-GB » donnent « en ») ; null s'il n'est pas pris en charge. */
    public static String normalize(String code) {
        if (code == null || code.isBlank()) return null;
        String language = Locale.forLanguageTag(code.strip().replace('_', '-')).getLanguage();
        return SUPPORTED.contains(language) ? language : null;
    }

    /**
     * Langue de la requête en cours, sinon la langue par défaut. Hors requête (tâches planifiées),
     * jamais la langue du système du serveur : le français, la référence.
     */
    public static String current() {
        LocaleContext context = LocaleContextHolder.getLocaleContext();
        Locale locale = context == null ? null : context.getLocale();
        String language = locale == null ? null : normalize(locale.toLanguageTag());
        return language == null ? DEFAULT : language;
    }

    /** Code pris en charge, sinon la langue par défaut. */
    public static String orDefault(String code) {
        String language = normalize(code);
        return language == null ? DEFAULT : language;
    }

    /** Nom de la langue, en français (« anglais ») : pour dire à l'assistant, dont les consignes sont en français, dans quelle langue répondre. */
    public static String name(String code) {
        String language = orDefault(code);
        // Java ne nomme pas le shingazidja : on le précise pour l'assistant.
        if (language.equals("zdj")) return "shingazidja (comorien de Grande Comore)";
        return Locale.of(language).getDisplayLanguage(Locale.FRENCH);
    }

    /**
     * Exécute un travail hors de la requête (flux continu, autre fil) dans une langue donnée : les
     * textes rendus pendant ce travail ({@link Messages#t}) suivent cette langue.
     */
    public static void runIn(String language, Runnable work) {
        LocaleContext previous = LocaleContextHolder.getLocaleContext();
        LocaleContextHolder.setLocale(Locale.of(orDefault(language)));
        try {
            work.run();
        } finally {
            LocaleContextHolder.setLocaleContext(previous);
        }
    }
}
