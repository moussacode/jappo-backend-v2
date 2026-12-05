package sn.jappo.shared.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.mail.autoconfigure.MailProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import sn.jappo.shared.error.ApiException;

/**
 * Envoi SMTP si un serveur est configuré (MAIL_USERNAME renseigné) ; sinon, en local,
 * le message est écrit dans le journal (sans envoi), pour pouvoir suivre les liens.
 */
@Configuration
public class MailConfig {

    private static final Logger log = LoggerFactory.getLogger(MailConfig.class);

    @Bean
    Mailer mailer(ObjectProvider<JavaMailSender> sender, ObjectProvider<MailProperties> mail) {
        JavaMailSender smtp = sender.getIfAvailable();
        MailProperties properties = mail.getIfAvailable();
        String from = properties == null || properties.getUsername() == null ? "" : properties.getUsername();
        if (smtp == null || from.isBlank()) {
            log.warn("Aucun serveur SMTP configuré : les emails sont écrits dans le journal, pas envoyés.");
            return (to, subject, body) -> log.info("Email (non envoyé) à {} : {}\n{}", to, subject, body);
        }
        return (to, subject, body) -> {
            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(from);
            message.setTo(to);
            message.setSubject(subject);
            message.setText(body);
            try {
                smtp.send(message);
            } catch (MailException e) {
                log.error("Échec d'envoi d'email ({})", subject, e);
                throw new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE, "MAIL_UNAVAILABLE",
                        "L'email n'a pas pu être envoyé. Réessayez dans quelques instants.");
            }
        };
    }
}
