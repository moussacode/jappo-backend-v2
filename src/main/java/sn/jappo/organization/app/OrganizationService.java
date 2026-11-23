package sn.jappo.organization.app;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.MemberRole;
import sn.jappo.organization.domain.Organization;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.organization.domain.OrganizationRepositories.OrganizationRepository;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.tenant.TenantContext;

import java.text.Normalizer;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.Locale;
import java.util.UUID;

/** Structure : création (avec son premier admin), profil et seuils d'alerte. */
@Service
public class OrganizationService {

    public record ProfileUpdate(String name, String description, String email, String phone, String website,
                                String countryCode, String city, String timezone,
                                Integer stalledThresholdDays, Integer reviewDelayDays) {
    }

    private final OrganizationRepository organizations;
    private final MemberRepository members;
    private final Clock clock;
    private final TransactionTemplate transaction;

    public OrganizationService(OrganizationRepository organizations, MemberRepository members, Clock clock,
                               PlatformTransactionManager transactionManager) {
        this.organizations = organizations;
        this.members = members;
        this.clock = clock;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    /**
     * Crée une structure et en fait la personne admin (inscription). Deux transactions :
     * Hibernate fixe la structure active à l'ouverture de la session, l'admin doit donc être
     * créé dans une session ouverte sous la nouvelle structure. Si cette étape échoue, la
     * structure créée est supprimée. À appeler hors transaction.
     */
    public Organization createWithAdmin(String name, UUID adminUserId) {
        Organization organization = transaction.execute(s -> organizations.save(new Organization(name, uniqueSlug(name))));
        try {
            TenantContext.callAs(organization.getId(), () ->
                    transaction.execute(s -> members.save(new Member(adminUserId, MemberRole.ADMIN, clock.instant()))));
        } catch (RuntimeException e) {
            transaction.executeWithoutResult(s -> organizations.deleteById(organization.getId()));
            throw e;
        }
        return organization;
    }

    @Transactional(readOnly = true)
    public Organization current() {
        return organizations.findById(TenantContext.require()).orElseThrow(ApiException::notFound);
    }

    @Transactional
    public Organization update(ProfileUpdate update) {
        Organization organization = current();
        String timezone = update.timezone() == null ? organization.getTimezone() : update.timezone();
        try {
            ZoneId.of(timezone);
        } catch (DateTimeException e) {
            throw ApiException.invalid("timezone", "INVALID_TIMEZONE", "Fuseau horaire inconnu.");
        }
        organization.updateProfile(
                update.name() == null ? organization.getName() : update.name(),
                update.description() == null ? organization.getDescription() : update.description(),
                update.email() == null ? organization.getEmail() : update.email(),
                update.phone() == null ? organization.getPhone() : update.phone(),
                update.website() == null ? organization.getWebsite() : update.website(),
                update.countryCode() == null ? organization.getCountryCode() : update.countryCode().toUpperCase(Locale.ROOT),
                update.city() == null ? organization.getCity() : update.city(),
                timezone);
        int stalled = update.stalledThresholdDays() == null ? organization.getStalledThresholdDays() : update.stalledThresholdDays();
        int review = update.reviewDelayDays() == null ? organization.getReviewDelayDays() : update.reviewDelayDays();
        if (stalled < Organization.STALLED_MIN || stalled > Organization.STALLED_MAX) {
            throw ApiException.invalid("stalledThresholdDays", "RANGE",
                    "Le seuil de blocage doit être compris entre " + Organization.STALLED_MIN + " et " + Organization.STALLED_MAX + " jours.");
        }
        if (review < Organization.REVIEW_MIN || review > Organization.REVIEW_MAX) {
            throw ApiException.invalid("reviewDelayDays", "RANGE",
                    "Le délai de retour doit être compris entre " + Organization.REVIEW_MIN + " et " + Organization.REVIEW_MAX + " jours.");
        }
        organization.updateThresholds(stalled, review);
        return organization;
    }

    private String uniqueSlug(String name) {
        String base = Normalizer.normalize(name, Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("(^-|-$)", "");
        if (base.isEmpty()) base = "structure";
        base = base.substring(0, Math.min(base.length(), 70));
        String slug = base;
        for (int i = 2; organizations.existsBySlug(slug); i++) slug = base + "-" + i;
        return slug;
    }
}
