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
@EnableJpaAuditing(auditorAwareRef = "currentAuditor")
// Les dépôts d'un module sont regroupés dans une classe (ex. AuthRepositories).
@EnableJpaRepositories(basePackages = "sn.jappo", considerNestedRepositories = true)
@EnableScheduling
public class JappoApplication {

    public static void main(String[] args) {
        // Le .env local (jamais versionné) est chargé en propriétés système.
        Dotenv.configure().ignoreIfMissing().load()
                .entries()
                .forEach(e -> System.setProperty(e.getKey(), e.getValue()));
        SpringApplication.run(JappoApplication.class, args);
    }
}
