package sn.jappo.shared.mail;

/** Envoi d'un email texte. Les messages sont rédigés par les modules (MailTemplates). */
public interface Mailer {

    void send(String to, String subject, String body);
}
