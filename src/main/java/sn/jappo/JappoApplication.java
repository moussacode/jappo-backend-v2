package sn.jappo;

import io.github.cdimascio.dotenv.Dotenv;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableJpaAuditing(auditorAwareRef = "currentAuditor", dateTimeProviderRef = "auditingDateTimeProvider")
// Les dépôts d'un module sont regroupés dans une classe (ex. AuthRepositories).
@EnableJpaRepositories(basePackages = "sn.jappo", considerNestedRepositories = true)
@EnableScheduling
public class JappoApplication {

    public static void main(String[] args) {
        // Le .env local (jamais versionné) complète l'environnement : une variable déjà définie
        // (serveur, script de lancement) garde sa valeur.
        Dotenv.configure().ignoreIfMissing().load()
                .entries()
                .stream()
                .filter(e -> System.getenv(e.getKey()) == null)
                .forEach(e -> System.setProperty(e.getKey(), e.getValue()));
        SpringApplication.run(JappoApplication.class, args);
    }
}
