package sn.jappo.cohort.app;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.cohort.domain.CohortActivity;
import sn.jappo.cohort.domain.CohortRepositories.CohortActivityRepository;
import sn.jappo.cohort.domain.CohortRepositories.CohortStepRepository;
import sn.jappo.cohort.domain.CohortRepositories.EnrollmentRepository;
import sn.jappo.cohort.domain.CohortRepositories.ProjectRepository;
import sn.jappo.cohort.domain.CohortStep;
import sn.jappo.cohort.domain.Enrollment;
import sn.jappo.cohort.domain.Project;
import sn.jappo.resource.app.ResourceRef;
import sn.jappo.resource.app.ResourceService;
import sn.jappo.resource.domain.Resource;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Les ressources d'un entrepreneur (page Ressources) : celles que ses coachs ont jointes aux
 * activités de ses projets, et les siennes, privées ou partagées avec les porteurs d'un projet.
 */
@Service
public class PersonalResourceService {

    /** Une ressource reçue, avec l'activité (et l'étape) qui la porte. */
    public record Received(ResourceRef resource, Project project, CohortStep step, CohortActivity activity) {
    }

    /** Une ressource personnelle : la sienne, ou celle d'un co-porteur. */
    public record Personal(ResourceRef resource, Resource entity, People.Person owner, boolean mine, Project sharedWith) {
    }

    public record Library(List<Project> projects, List<Received> received, List<Personal> personal) {
    }

    private final ResourceService library;
    private final ProjectRepository projects;
    private final EnrollmentRepository enrollments;
    private final CohortStepRepository steps;
    private final CohortActivityRepository activities;
    private final People people;

    public PersonalResourceService(ResourceService library, ProjectRepository projects, EnrollmentRepository enrollments,
                                   CohortStepRepository steps, CohortActivityRepository activities, People people) {
        this.library = library;
        this.projects = projects;
        this.enrollments = enrollments;
        this.steps = steps;
        this.activities = activities;
        this.people = people;
    }

    @Transactional(readOnly = true)
    public Library mine(CurrentMember current) {
        List<Project> mine = projects.findAllByHolder(current.memberId());
        Map<UUID, Project> projectsById = mine.stream().collect(Collectors.toMap(Project::getId, Function.identity()));

        // Participation la plus récente de chaque projet : ses activités (communes, ou propres au projet)
        Map<UUID, Enrollment> latest = new HashMap<>();
        if (!mine.isEmpty()) {
            for (Enrollment e : enrollments.findAllByProjectIdInOrderByStartedAt(projectsById.keySet())) latest.put(e.getProjectId(), e);
        }
        Set<UUID> cohortIds = latest.values().stream().map(Enrollment::getCohortId).collect(Collectors.toSet());
        Map<UUID, CohortStep> stepsById = cohortIds.isEmpty() ? Map.of() : steps.findAllByCohortIdIn(cohortIds).stream()
                .collect(Collectors.toMap(CohortStep::getId, Function.identity()));
        List<Object[]> attached = cohortIds.isEmpty() ? List.of() : activities.attachedResources(cohortIds);

        List<Resource> personal = library.personal(current.memberId(), projectsById.keySet());
        Set<UUID> ids = new HashSet<>();
        attached.forEach(row -> ids.add((UUID) row[1]));
        personal.forEach(r -> ids.add(r.getId()));
        Map<UUID, ResourceRef> refs = library.refs(ids);

        List<Received> received = new ArrayList<>();
        for (Object[] row : attached) {
            CohortActivity activity = (CohortActivity) row[0];
            ResourceRef ref = refs.get((UUID) row[1]);
            if (ref == null) continue;
            for (Enrollment e : latest.values()) {
                if (!e.getCohortId().equals(activity.getCohortId()) || !activity.appliesTo(e.getId())) continue;
                received.add(new Received(ref, projectsById.get(e.getProjectId()), stepsById.get(activity.getCohortStepId()), activity));
            }
        }
        received.sort(Comparator.comparing((Received r) -> r.project().getName(), String.CASE_INSENSITIVE_ORDER)
                .thenComparingInt(r -> r.step() == null ? 0 : r.step().getPosition())
                .thenComparingInt(r -> r.activity().getPosition())
                .thenComparing(r -> r.resource().title(), String.CASE_INSENSITIVE_ORDER));

        Map<UUID, People.Person> owners = people.of(personal.stream().map(Resource::getOwnerMemberId).collect(Collectors.toSet()));
        List<Personal> own = personal.stream()
                .map(r -> new Personal(refs.get(r.getId()), r, owners.get(r.getOwnerMemberId()), r.getOwnerMemberId().equals(current.memberId()),
                        r.getProjectId() == null ? null : projectsById.get(r.getProjectId())))
                .filter(p -> p.resource() != null)
                .toList();
        mine = mine.stream().sorted(Comparator.comparing(Project::getName, String.CASE_INSENSITIVE_ORDER)).toList();
        return new Library(mine, received, own);
    }

    /** Ajoute une ressource à soi ; `projectId` : la partager tout de suite avec les porteurs de ce projet. */
    @Transactional
    public Personal create(CurrentMember current, String title, String description, UUID fileId, String url, UUID projectId) {
        UUID id = library.createPersonal(current, title, description, fileId, url, checkProject(current, projectId));
        return find(current, id);
    }

    /** Titre, description, adresse d'un lien, partage : l'auteur seulement. */
    @Transactional
    public Personal update(CurrentMember current, UUID id, String title, String description, String url, UUID projectId) {
        library.updatePersonal(current, id, title, description, url, checkProject(current, projectId));
        return find(current, id);
    }

    @Transactional
    public void delete(CurrentMember current, UUID id) {
        library.deletePersonal(current, id);
    }

    private Personal find(CurrentMember current, UUID id) {
        return mine(current).personal().stream().filter(p -> p.entity().getId().equals(id)).findFirst().orElseThrow(ApiException::notFound);
    }

    /** On ne partage qu'avec un projet que l'on porte. */
    private UUID checkProject(CurrentMember current, UUID projectId) {
        if (projectId == null) return null;
        projects.findById(projectId).filter(p -> p.isHeldBy(current.memberId()))
                .orElseThrow(() -> ApiException.invalid("projectId", "NOT_A_HOLDER", "Vous ne pouvez partager qu'avec un projet que vous portez."));
        return projectId;
    }
}
