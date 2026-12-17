package sn.jappo.shared.mail;

import sn.jappo.shared.i18n.Messages;

/**
 * Corps d'un email dans la langue du destinataire : salutation, texte de la clé, signature.
 * Les textes sont dans i18n/messages.properties (racine {@code mail.}).
 */
public final class MailText {

    private MailText() {
    }

    /** {@code name} vide : « Bonjour, » sans prénom (personne invitée, sans compte). */
    public static String body(String language, String name, String key, Object... params) {
        return hello(language, name) + "\n\n" + Messages.in(language, key, params) + "\n\n" + Messages.in(language, "mail.signature");
    }

    /** Comme {@link #body}, avec un paragraphe de plus avant la signature (null : aucun). */
    public static String bodyWith(String language, String name, String extra, String key, Object... params) {
        String more = extra == null || extra.isBlank() ? "" : "\n\n" + extra;
        return hello(language, name) + "\n\n" + Messages.in(language, key, params) + more + "\n\n" + Messages.in(language, "mail.signature");
    }

    public static String hello(String language, String name) {
        return name == null || name.isBlank() ? Messages.in(language, "mail.hello") : Messages.in(language, "mail.helloName", "name", name);
    }
}
