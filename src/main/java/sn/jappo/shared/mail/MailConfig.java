package sn.jappo.shared.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.mail.autoconfigure.MailProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import sn.jappo.shared.error.ApiException;

/**
 * Deux façons d'envoyer, choisies par MAIL_MODE :
 * <ul>
 *   <li>{@code terminal} (par défaut) : rien ne part, chaque email est écrit en entier dans le terminal
 *       du serveur, liens compris. On peut ainsi tester avec de vraies adresses sans rien envoyer.</li>
 *   <li>{@code smtp} : envoi réel par le serveur SMTP du .env (MAIL_HOST, MAIL_USERNAME, MAIL_PASSWORD).</li>
 * </ul>
 */
@Configuration
public class MailConfig {

    private static final Logger log = LoggerFactory.getLogger(MailConfig.class);
    private static final Logger terminal = LoggerFactory.getLogger("jappo.email");
    private static final String RULE = "─".repeat(72);

    @Bean
    Mailer mailer(Environment env, ObjectProvider<JavaMailSender> sender, ObjectProvider<MailProperties> mail) {
        String mode = env.getProperty("app.mail.mode", "terminal").trim().toLowerCase();
        if (!mode.equals("smtp")) {
            log.info("Emails en mode terminal : ils sont affichés ici, rien n'est envoyé (MAIL_MODE=smtp pour envoyer).");
            return MailConfig::print;
        }
        JavaMailSender smtp = sender.getIfAvailable();
        MailProperties properties = mail.getIfAvailable();
        String from = properties == null || properties.getUsername() == null ? "" : properties.getUsername();
        if (smtp == null || from.isBlank()) {
            log.warn("MAIL_MODE=smtp mais MAIL_USERNAME est vide : les emails sont affichés dans le terminal, pas envoyés.");
            return MailConfig::print;
        }
        log.info("Emails envoyés par SMTP ({}).", properties.getHost());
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
                        "error.mail.unavailable");
            }
        };
    }

    /** Un email lisible dans le terminal : destinataire, objet, puis le texte tel qu'il serait reçu. */
    static void print(String to, String subject, String body) {
        terminal.info("""
                
                ┌{}
                │ EMAIL (simulé, non envoyé)
                │ À      : {}
                │ Objet  : {}
                ├{}
                {}
                └{}""", RULE, to, subject, RULE, indent(body), RULE);
    }

    private static String indent(String body) {
        return body == null ? "│" : body.strip().lines().map(line -> "│ " + line).reduce((a, b) -> a + "\n" + b).orElse("│");
    }
}
