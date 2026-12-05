package sn.jappo.shared.i18n;

import org.springframework.context.i18n.LocaleContextHolder;

import java.util.List;
import java.util.Locale;

/**
 * Langues de JAPPO. La langue d'une requête vient de l'en-tête Accept-Language que l'écran envoie
 * toujours (voir CoreConfig#localeResolver). Ajouter une langue : l'ajouter ici, à la contrainte
 * des colonnes `locale` (migration) et un fichier de textes côté écran.
 */
public final class Languages {

    public static final String DEFAULT = "fr";
    public static final List<String> SUPPORTED = List.of("fr", "en");
    public static final List<Locale> LOCALES = SUPPORTED.stream().map(Locale::of).toList();

    private Languages() {
    }

    /** Code reconnu (« en », « EN », « en-GB » donnent « en ») ; null s'il n'est pas pris en charge. */
    public static String normalize(String code) {
        if (code == null || code.isBlank()) return null;
        String language = Locale.forLanguageTag(code.strip().replace('_', '-')).getLanguage();
        return SUPPORTED.contains(language) ? language : null;
    }

    /** Langue de la requête en cours, sinon la langue par défaut. */
    public static String current() {
        String language = normalize(LocaleContextHolder.getLocale().toLanguageTag());
        return language == null ? DEFAULT : language;
    }
}
