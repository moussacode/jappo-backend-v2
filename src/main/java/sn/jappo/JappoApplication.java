package sn.jappo;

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
        SpringApplication.run(JappoApplication.class, args);
    }
}
