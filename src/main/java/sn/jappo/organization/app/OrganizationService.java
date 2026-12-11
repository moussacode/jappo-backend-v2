package sn.jappo.organization.app;

import sn.jappo.shared.i18n.Languages;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import sn.jappo.file.app.FileService;
import sn.jappo.file.domain.StoredFile;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.Organization;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.organization.domain.OrganizationRepositories.OrganizationRepository;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.security.MemberRole;
import sn.jappo.shared.tenant.TenantContext;

import java.text.Normalizer;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.Year;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/** Structure : création (avec son premier admin), profil, logo et seuils d'alerte. */
@Service
public class OrganizationService {

    /**
     * Modification partielle : null laisse le champ tel quel ; une chaîne vide efface un champ
     * facultatif ; `foundedYear` à 0 efface l'année.
     */
    public record ProfileUpdate(String name, String description, String email, String phone, String website,
                                String countryCode, String city, String timezone,
                                Integer stalledThresholdDays, Integer reviewDelayDays,
                                String type, Integer foundedYear, String linkedinUrl, String address, String defaultLocale) {
    }

    public static final long MAX_LOGO_BYTES = 2L * 1024 * 1024;
    private static final Set<String> LOGO_TYPES = Set.of("image/png", "image/jpeg", "image/webp");

    private final OrganizationRepository organizations;
    private final MemberRepository members;
    private final Clock clock;
    private final TransactionTemplate transaction;
    private final FileService files;

    public OrganizationService(OrganizationRepository organizations, MemberRepository members, Clock clock,
                               PlatformTransactionManager transactionManager, FileService files) {
        this.files = files;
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
        return createWithAdmin(name, null, adminUserId);
    }

    /** {@code type} COACH : l'espace d'un coach indépendant (étape 41). */
    public Organization createWithAdmin(String name, Organization.Type type, UUID adminUserId) {
        Organization organization = transaction.execute(s -> {
            Organization created = withLanguage(new Organization(name, uniqueSlug(name)));
            if (type != null) created.updateDetails(type, null, null, null);
            return organizations.save(created);
        });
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
            throw ApiException.invalid("timezone", "INVALID_TIMEZONE", "error.timezone");
        }
        if (update.name() != null && update.name().isBlank()) {
            throw ApiException.invalid("name", "REQUIRED", "error.organization.name");
        }
        organization.updateProfile(
                update.name() == null ? organization.getName() : update.name(),
                or(update.description(), organization.getDescription()),
                or(update.email(), organization.getEmail()),
                or(update.phone(), organization.getPhone()),
                or(update.website(), organization.getWebsite()),
                update.countryCode() == null ? organization.getCountryCode() : blankToNull(update.countryCode().toUpperCase(Locale.ROOT)),
                or(update.city(), organization.getCity()),
                timezone);
        organization.updateDetails(
                update.type() == null || organization.isCoachSpace() ? organization.getType() : type(update.type()),
                update.foundedYear() == null ? organization.getFoundedYear() : foundedYear(update.foundedYear()),
                or(update.linkedinUrl(), organization.getLinkedinUrl()),
                or(update.address(), organization.getAddress()));
        int stalled = update.stalledThresholdDays() == null ? organization.getStalledThresholdDays() : update.stalledThresholdDays();
        int review = update.reviewDelayDays() == null ? organization.getReviewDelayDays() : update.reviewDelayDays();
        if (stalled < Organization.STALLED_MIN || stalled > Organization.STALLED_MAX) {
            throw ApiException.invalid("stalledThresholdDays", "RANGE",
                    "error.organization.stalledRange", "min", Organization.STALLED_MIN, "max", Organization.STALLED_MAX);
        }
        if (review < Organization.REVIEW_MIN || review > Organization.REVIEW_MAX) {
            throw ApiException.invalid("reviewDelayDays", "RANGE",
                    "error.organization.reviewRange", "min", Organization.REVIEW_MIN, "max", Organization.REVIEW_MAX);
        }
        organization.updateThresholds(stalled, review);
        if (update.defaultLocale() != null) {
            String language = Languages.normalize(update.defaultLocale());
            if (language == null) throw ApiException.invalid("defaultLocale", "UNSUPPORTED", "error.language");
            organization.setDefaultLocale(language);
        }
        return organization;
    }

    /** Logo : image PNG, JPEG ou WebP déjà téléversée, 2 Mo au plus. */
    @Transactional
    public Organization setLogo(CurrentMember current, UUID fileId) {
        Organization organization = current();
        StoredFile file = files.claim(current, fileId);
        if (!LOGO_TYPES.contains(file.getContentType())) {
            throw ApiException.invalid("fileId", "IMAGE", "error.organization.logoType");
        }
        if (file.getSizeBytes() > MAX_LOGO_BYTES) throw ApiException.invalid("fileId", "SIZE", "error.organization.logoSize");
        organization.setLogo(file.getId());
        organizations.flush();
        return organization;
    }

    @Transactional
    public Organization removeLogo() {
        Organization organization = current();
        organization.setLogo(null);
        organizations.flush();
        return organization;
    }

    @Transactional(readOnly = true)
    public FileService.Download logo() {
        Organization organization = current();
        if (organization.getLogoFileId() == null) throw ApiException.notFound();
        return files.open(files.get(organization.getLogoFileId()));
    }

    /** Champ facultatif : null le laisse tel quel, une chaîne vide l'efface. */
    private static String or(String value, String current) {
        return value == null ? current : blankToNull(value);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static Organization.Type type(String value) {
        if (value.isBlank()) return null;
        try {
            Organization.Type type = Organization.Type.valueOf(value);
            if (type == Organization.Type.COACH) throw new IllegalArgumentException("COACH");
            return type;
        } catch (IllegalArgumentException e) {
            throw ApiException.invalid("type", "UNKNOWN_TYPE", "error.organization.type");
        }
    }

    private Integer foundedYear(int year) {
        if (year == 0) return null;
        int now = Year.now(clock).getValue();
        if (year < 1900 || year > now) {
            throw ApiException.invalid("foundedYear", "RANGE", "error.organization.foundedYear", "max", now);
        }
        return year;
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

    /** Une structure créée prend la langue de la personne qui l'inscrit. */
    private static Organization withLanguage(Organization organization) {
        organization.setDefaultLocale(Languages.current());
        return organization;
    }
}
