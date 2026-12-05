package sn.jappo.auth.app;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.auth.domain.AuthRepositories.UserAccountRepository;
import sn.jappo.auth.domain.UserAccount;

import java.time.Clock;
import sn.jappo.shared.security.PlatformRole;

/**
 * Crée le compte super-admin de la plateforme au démarrage s'il n'existe pas.
 * SUPER_ADMIN_PASSWORD est obligatoire : sans lui, l'application refuse de démarrer.
 */
@Component
public class SuperAdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SuperAdminBootstrap.class);

    private final UserAccountRepository users;
    private final PasswordEncoder encoder;
    private final Clock clock;
    private final String email;
    private final String password;

    public SuperAdminBootstrap(UserAccountRepository users, PasswordEncoder encoder, Clock clock,
                               @Value("${app.super-admin.email}") String email,
                               @Value("${app.super-admin.password:}") String password) {
        if (password == null || password.isBlank()) {
            throw new IllegalStateException("SUPER_ADMIN_PASSWORD doit être défini : l'application refuse de démarrer sans lui.");
        }
        this.users = users;
        this.encoder = encoder;
        this.clock = clock;
        this.email = UserAccount.normalizeEmail(email);
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (users.findByEmail(email).filter(u -> u.getPlatformRole() == PlatformRole.SUPER_ADMIN).isPresent()) return;
        UserAccount admin = users.findByEmail(email).orElseGet(() -> {
            UserAccount created = new UserAccount(email, "Admin", "JAPPO");
            created.setPasswordHash(encoder.encode(password));
            return created;
        });
        admin.promoteToSuperAdmin();
        admin.markEmailVerified(clock.instant());
        users.save(admin);
        log.info("Super-admin de la plateforme prêt : {}", email);
    }
}
