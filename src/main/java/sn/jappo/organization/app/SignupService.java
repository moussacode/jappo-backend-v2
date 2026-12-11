package sn.jappo.organization.app;

import sn.jappo.organization.domain.Organization;
import org.springframework.stereotype.Service;
import sn.jappo.auth.app.AuthService.ClientInfo;
import sn.jappo.auth.app.AuthService.NewAccount;
import sn.jappo.auth.app.AuthService;

import java.util.Optional;
import java.util.UUID;

/**
 * Inscription d'une nouvelle structure : le compte de la personne (module auth), la structure et
 * son administratrice, puis le lien de vérification de l'adresse. L'orchestration vit ici, au-dessus
 * des deux modules, pour que auth ne dépende pas de organization.
 */
@Service
public class SignupService {

    public record SignupCommand(String firstName, String lastName, String email, String password, String organizationName,
                                boolean coach) {
    }

    private final AuthService auth;
    private final OrganizationService organizations;

    public SignupService(AuthService auth, OrganizationService organizations) {
        this.auth = auth;
        this.organizations = organizations;
    }

    /** Nom de l'espace d'un coach : celui qu'il a choisi, sinon son nom. */
    public static String coachSpaceName(String chosen, String firstName, String lastName) {
        return chosen == null || chosen.isBlank() ? (firstName.strip() + " " + lastName.strip()).strip() : chosen.strip();
    }

    /** Hors transaction : chaque étape a la sienne, et un échec annule ce qui a déjà été créé. */
    public void signup(SignupCommand command, ClientInfo client) {
        Optional<UUID> account = auth.register(
                new NewAccount(command.firstName(), command.lastName(), command.email(), command.password()), client);
        if (account.isEmpty()) return;
        UUID userId = account.get();
        try {
            if (command.coach()) {
                organizations.createWithAdmin(coachSpaceName(command.organizationName(), command.firstName(), command.lastName()),
                        Organization.Type.COACH, userId);
            } else {
                organizations.createWithAdmin(command.organizationName(), userId);
            }
        } catch (RuntimeException e) {
            auth.discardRegistration(userId);
            throw e;
        }
        auth.sendVerification(userId);
    }
}
