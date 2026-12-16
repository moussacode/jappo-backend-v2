package sn.jappo.coach.app;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import sn.jappo.coach.domain.CoachProfile;
import sn.jappo.coach.domain.CoachRepositories.CoachProfileRepository;
import sn.jappo.coach.read.CoachReads;
import sn.jappo.coach.read.CoachReads.PublicCoach;
import sn.jappo.file.app.FileService;
import sn.jappo.organization.app.OrganizationService;
import sn.jappo.organization.domain.Organization;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.tenant.TenantContext;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Profil public d'un coach indépendant (étape 42) : il le remplit dans son espace, le publie, et
 * partage le lien /c/{slug}. Rien n'est visible tant qu'il n'est pas publié.
 */
@Service
public class CoachProfileService {

    public static final Pattern SLUG = Pattern.compile("^[a-z0-9](?:[a-z0-9-]{1,58}[a-z0-9])$");
    private static final Pattern PHONE = Pattern.compile("^\\+?[0-9 ]{8,20}$");

    private final CoachProfileRepository profiles;
    private final CoachReads reads;
    private final OrganizationService organizations;
    private final FileService files;
    private final CoverImages covers;
    private final Clock clock;
    private final TransactionTemplate readOnly;

    public CoachProfileService(CoachProfileRepository profiles, CoachReads reads, OrganizationService organizations,
                               FileService files, CoverImages covers, Clock clock,
                               PlatformTransactionManager transactionManager) {
        this.profiles = profiles;
        this.reads = reads;
        this.organizations = organizations;
        this.files = files;
        this.covers = covers;
        this.clock = clock;
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
    }

    /** Ce que l'écran montre : le profil enregistré, ou un brouillon à partir de l'espace. */
    public record Draft(CoachProfile profile, boolean saved, Organization space) {
    }

    public record Save(CoachProfile.Details details, boolean published) {
    }

    @Transactional(readOnly = true)
    public Draft mine() {
        Organization space = coachSpace();
        return profiles.findFirstBy()
                .map(p -> new Draft(p, true, space))
                .orElseGet(() -> {
                    CoachProfile draft = new CoachProfile(space.getSlug());
                    draft.update(new CoachProfile.Details(space.getSlug(), null, null, space.getCity(),
                            space.getCountryCode(), List.of(), List.of("fr"), true, false, null, null));
                    return new Draft(draft, false, space);
                });
    }

    @Transactional
    public Draft save(Save command) {
        Organization space = coachSpace();
        CoachProfile.Details d = command.details();
        if (!SLUG.matcher(d.slug()).matches()) throw ApiException.invalid("slug", "FORMAT", "error.coachProfile.slug");
        if (reads.slugTaken(d.slug(), space.getId())) throw ApiException.conflict("SLUG_TAKEN", "error.coachProfile.slugTaken");
        if (d.specialities().size() > CoachProfile.MAX_SPECIALITIES) {
            throw ApiException.invalid("specialities", "TOO_MANY", "error.coachProfile.specialities", "max", CoachProfile.MAX_SPECIALITIES);
        }
        if (!CoachProfile.LANGUAGES.containsAll(d.languages())) {
            throw ApiException.invalid("languages", "UNKNOWN", "error.coachProfile.languages");
        }
        if (d.whatsapp() != null && !PHONE.matcher(d.whatsapp()).matches()) {
            throw ApiException.invalid("whatsapp", "FORMAT", "error.coachProfile.whatsapp");
        }
        if (command.published()) {
            if (d.headline() == null) throw ApiException.invalid("headline", "REQUIRED_TO_PUBLISH", "error.coachProfile.headlineToPublish");
            if (d.specialities().isEmpty()) throw ApiException.invalid("specialities", "REQUIRED_TO_PUBLISH", "error.coachProfile.specialitiesToPublish");
            if (!d.online() && !d.onsite()) throw ApiException.invalid("online", "REQUIRED_TO_PUBLISH", "error.coachProfile.formatToPublish");
        }
        CoachProfile profile = profiles.findFirstBy().orElseGet(() -> new CoachProfile(d.slug()));
        profile.update(d);
        profile.publish(command.published(), clock.instant());
        profiles.saveAndFlush(profile);
        return new Draft(profile, true, space);
    }

    /** La page publique : 404 si elle n'existe pas, n'est pas publiée ou a été masquée. */
    public PublicCoach published(String slug) {
        return reads.published(slug).orElseThrow(ApiException::notFound);
    }

    /** La photo de la page publique : le logo de l'espace du coach. */
    public FileService.Download photo(String slug) {
        PublicCoach coach = published(slug);
        if (coach.photoFileId() == null) throw ApiException.notFound();
        return TenantContext.callAs(coach.organizationId(),
                () -> readOnly.execute(s -> files.open(files.get(coach.photoFileId()))));
    }

    /** Image de couverture de la page : le profil doit déjà être enregistré. */
    @Transactional
    public Draft setCover(CurrentMember current, UUID fileId) {
        Organization space = coachSpace();
        CoachProfile profile = profiles.findFirstBy()
                .orElseThrow(() -> ApiException.conflict("NOT_SAVED", "error.coachProfile.saveFirst"));
        profile.setCover(covers.claim(current, fileId).getId());
        profiles.flush();
        return new Draft(profile, true, space);
    }

    @Transactional
    public Draft removeCover() {
        Organization space = coachSpace();
        CoachProfile profile = profiles.findFirstBy().orElseThrow(ApiException::notFound);
        profile.setCover(null);
        profiles.flush();
        return new Draft(profile, true, space);
    }

    @Transactional(readOnly = true)
    public FileService.Download cover() {
        coachSpace();
        return covers.open(profiles.findFirstBy().map(CoachProfile::getCoverFileId).orElse(null));
    }

    /** La couverture de la page publique. */
    public FileService.Download publicCover(String slug) {
        PublicCoach coach = published(slug);
        return covers.openPublic(coach.organizationId(), coach.coverFileId());
    }

    /** Un profil public n'a de sens que dans l'espace d'un coach indépendant. */
    private Organization coachSpace() {
        Organization space = organizations.current();
        if (!space.isCoachSpace()) throw ApiException.notFound();
        return space;
    }

    public static List<CoachProfile.Speciality> specialities(List<String> codes) {
        List<CoachProfile.Speciality> list = new ArrayList<>();
        for (String code : codes) {
            try {
                list.add(CoachProfile.Speciality.valueOf(code));
            } catch (IllegalArgumentException e) {
                throw ApiException.invalid("specialities", "UNKNOWN", "error.coachProfile.speciality");
            }
        }
        return list;
    }
}
