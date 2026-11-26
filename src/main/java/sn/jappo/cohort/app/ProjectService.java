package sn.jappo.cohort.app;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.cohort.domain.Cohort;
import sn.jappo.cohort.domain.CohortRepositories.CohortRepository;
import sn.jappo.cohort.domain.CohortRepositories.EnrollmentRepository;
import sn.jappo.cohort.domain.CohortRepositories.ProjectRepository;
import sn.jappo.cohort.domain.Enrollment;
import sn.jappo.cohort.domain.Project;
import sn.jappo.file.app.FileService;
import sn.jappo.file.domain.StoredFile;
import sn.jappo.organization.app.InvitationService;
import sn.jappo.organization.domain.Invitation;
import sn.jappo.organization.domain.MemberRole;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;

import java.net.URI;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Fiche d'un projet et ses porteurs (docs/api.md, § 8.5). Les porteurs et l'admin la modifient ;
 * les coachs des cohortes du projet la voient. Un porteur invite un co-porteur par email, en retire
 * un, ou annule une invitation ; il reste toujours au moins un porteur.
 */
@Service
public class ProjectService {

    public static final long MAX_LOGO_BYTES = 2L * 1024 * 1024;
    private static final Set<String> LOGO_TYPES = Set.of("image/png", "image/jpeg", "image/webp");

    public record Team(Project project, List<Invitation> invitations, boolean canEdit) {
    }

    private final ProjectRepository projects;
    private final EnrollmentRepository enrollments;
    private final CohortRepository cohorts;
    private final CohortPolicy policy;
    private final FileService files;
    private final InvitationService invitations;

    public ProjectService(ProjectRepository projects, EnrollmentRepository enrollments, CohortRepository cohorts, CohortPolicy policy,
                          FileService files, InvitationService invitations) {
        this.projects = projects;
        this.enrollments = enrollments;
        this.cohorts = cohorts;
        this.policy = policy;
        this.files = files;
        this.invitations = invitations;
    }

    // ------------------------------------------------------------------ droits

    /** Voir : porteur, admin, ou coach d'une cohorte où le projet a participé. Sinon 404. */
    @Transactional(readOnly = true)
    public Project visible(CurrentMember current, UUID projectId) {
        Project project = projects.findById(projectId).orElseThrow(ApiException::notFound);
        if (project.isHeldBy(current.memberId()) || current.is(MemberRole.ADMIN)) return project;
        List<UUID> cohortIds = enrollments.findAllByProjectIdInOrderByStartedAt(List.of(projectId)).stream().map(Enrollment::getCohortId).toList();
        boolean coach = cohorts.findAllById(cohortIds).stream().anyMatch((Cohort c) -> policy.canSee(current, c));
        if (!coach) throw ApiException.notFound();
        return project;
    }

    public static boolean canEdit(CurrentMember current, Project project) {
        return project.isHeldBy(current.memberId()) || current.is(MemberRole.ADMIN);
    }

    private Project editable(CurrentMember current, UUID projectId) {
        Project project = visible(current, projectId);
        if (!canEdit(current, project)) throw ApiException.forbidden("Seuls les porteurs du projet et l'admin modifient sa fiche.");
        return project;
    }

    // ------------------------------------------------------------------ fiche

    @Transactional
    public Project update(CurrentMember current, UUID projectId, int version, Project.Profile raw) {
        Project project = editable(current, projectId);
        if (project.getVersion() != version) {
            throw ApiException.conflict("VERSION_CONFLICT", "Un autre porteur vient de modifier la fiche. Rechargez pour voir ses changements.");
        }
        project.update(new Project.Profile(
                required(raw.name(), "name", 150, "Donnez un nom au projet."),
                optional(raw.tagline(), "tagline", 200),
                optional(raw.description(), "description", 5000),
                optional(raw.sector(), "sector", 100),
                optional(raw.city(), "city", 100),
                website(raw.website())));
        projects.flush();
        return project;
    }

    @Transactional
    public Project setLogo(CurrentMember current, UUID projectId, UUID fileId) {
        Project project = editable(current, projectId);
        StoredFile file = files.claim(current, fileId);
        if (!LOGO_TYPES.contains(file.getContentType())) {
            throw ApiException.invalid("fileId", "IMAGE", "Le logo doit être une image PNG, JPEG ou WebP.");
        }
        if (file.getSizeBytes() > MAX_LOGO_BYTES) throw ApiException.invalid("fileId", "SIZE", "Le logo ne doit pas dépasser 2 Mo.");
        project.setLogo(file.getId());
        projects.flush();
        return project;
    }

    @Transactional
    public Project removeLogo(CurrentMember current, UUID projectId) {
        Project project = editable(current, projectId);
        project.setLogo(null);
        projects.flush();
        return project;
    }

    @Transactional(readOnly = true)
    public FileService.Download logo(CurrentMember current, UUID projectId) {
        Project project = visible(current, projectId);
        if (project.getLogoFileId() == null) throw ApiException.notFound();
        return files.open(files.get(project.getLogoFileId()));
    }

    // ------------------------------------------------------------------ porteurs

    @Transactional(readOnly = true)
    public Team team(CurrentMember current, UUID projectId) {
        Project project = visible(current, projectId);
        boolean editable = canEdit(current, project);
        return new Team(project, editable ? invitations.openForProject(projectId) : List.of(), editable);
    }

    @Transactional
    public Invitation inviteHolder(CurrentMember current, UUID projectId, String email) {
        Project project = editable(current, projectId);
        return invitations.inviteCoHolder(current, projectId, project.getName(), email == null ? "" : email);
    }

    @Transactional
    public void revokeInvitation(CurrentMember current, UUID projectId, UUID invitationId) {
        editable(current, projectId);
        invitations.revokeForProject(projectId, invitationId);
    }

    @Transactional
    public void removeHolder(CurrentMember current, UUID projectId, UUID memberId) {
        Project project = editable(current, projectId);
        project.removeHolder(memberId);
        projects.flush();
    }

    // ------------------------------------------------------------------ validation

    private static String required(String value, String field, int max, String message) {
        String v = optional(value, field, max);
        if (v == null) throw ApiException.invalid(field, "NOT_BLANK", message);
        return v;
    }

    private static String optional(String value, String field, int max) {
        if (value == null || value.isBlank()) return null;
        String v = value.strip();
        if (v.length() > max) throw ApiException.invalid(field, "SIZE", "Ce champ dépasse " + max + " caractères.");
        return v;
    }

    private static String website(String value) {
        String v = optional(value, "website", 2048);
        if (v == null) return null;
        if (!v.matches("(?i)^https?://.*")) v = "https://" + v;
        try {
            URI uri = URI.create(v);
            if (uri.getHost() == null || !uri.getHost().contains(".")) throw new IllegalArgumentException();
        } catch (IllegalArgumentException e) {
            throw ApiException.invalid("website", "URL", "Indiquez l'adresse du site, par exemple agrifresh.sn.");
        }
        return v;
    }
}
