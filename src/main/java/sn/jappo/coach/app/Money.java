package sn.jappo.coach.app;

import sn.jappo.shared.i18n.Languages;

import java.text.NumberFormat;
import java.util.Locale;

/** Un montant lisible dans un email : « 15 000 FCFA », comme à l'écran (core/coach/coach-labels.ts). */
final class Money {

    private Money() {
    }

    static String label(Integer amount, String currency, String lang) {
        if (amount == null) return "";
        Locale locale = Locale.forLanguageTag(Languages.orDefault(lang).equals("en") ? "en" : "fr");
        String number = NumberFormat.getIntegerInstance(locale).format(amount).replace('\u202f', ' ').replace('\u00a0', ' ');
        String unit = switch (currency == null ? "" : currency) {
            case "XOF", "XAF" -> "FCFA";
            case "KMF" -> "KMF";
            case "MGA" -> "MGA";
            default -> currency;
        };
        return number + " " + unit;
    }
}
