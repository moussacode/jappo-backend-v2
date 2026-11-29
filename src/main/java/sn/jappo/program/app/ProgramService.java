package sn.jappo.program.app;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.MemberRole;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.program.domain.Activity;
import sn.jappo.program.domain.Program;
import sn.jappo.program.domain.ProgramRepositories.ActivityRepository;
import sn.jappo.program.domain.ProgramRepositories.ProgramRepository;
import sn.jappo.program.domain.ProgramRepositories.StepRepository;
import sn.jappo.program.domain.Step;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;

import java.time.Clock;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Programmes de la structure active : liste dans l'ordre de leur chaîne, création, modification,
 * éditeurs, duplication, archivage, corbeille (docs/produit.md, § 6.1).
 */
@Service
public class ProgramService {

    /** Programme avec ses compteurs, pour la barre latérale et l'Accueil. */
    public record ProgramSummary(Program program, int stepCount, int activityCount, int deliverableCount) {
    }

    /** Programme avec tout ce qu'en montre l'écran Programme. */
    public record ProgramDetail(Program program, Program next, List<Member> editors, long cohortCount, boolean canEditContent,
                                int stepCount, int activityCount, int deliverableCount) {
    }

    private final ProgramRepository programs;
    private final StepRepository steps;
    private final ActivityRepository activities;
    private final MemberRepository members;
    private final ProgramPolicy policy;
    private final CohortUsage cohorts;
    private final Clock clock;

    public ProgramService(ProgramRepository programs, StepRepository steps, ActivityRepository activities,
                          MemberRepository members, ProgramPolicy policy, CohortUsage cohorts, Clock clock) {
        this.programs = programs;
        this.steps = steps;
        this.activities = activities;
        this.members = members;
        this.policy = policy;
        this.cohorts = cohorts;
        this.clock = clock;
    }

    /**
     * Programmes actifs (ou archivés), dans l'ordre de leur chaîne : chaque début de chaîne, suivi
     * de ses programmes suivants ; les programmes hors chaîne, par date de création.
     */
    @Transactional(readOnly = true)
    public List<ProgramSummary> list(boolean archived) {
        List<Program> all = programs.findAllByDeletedAtIsNull().stream()
                .filter(p -> p.isArchived() == archived)
                .sorted(Comparator.comparing(Program::getCreatedAt))
                .toList();
        return withCounts(chainOrder(all));
    }

    @Transactional(readOnly = true)
    public ProgramDetail get(CurrentMember current, UUID id) {
        return detail(current, live(id));
    }

    @Transactional
    public ProgramDetail create(CurrentMember current, String title, String description) {
        Program program = programs.save(new Program(title.strip(), blankToNull(description)));
        return detail(current, program);
    }

    @Transactional
    public ProgramDetail update(CurrentMember current, UUID id, int version, String title, String description, UUID nextProgramId) {
        Program program = live(id);
        if (program.getVersion() != version) {
            throw ApiException.conflict("VERSION_CONFLICT", "Quelqu'un a modifié ce programme entre-temps. Rechargez la page.");
        }
        if (nextProgramId != null) checkNext(program, nextProgramId);
        program.update(title.strip(), blankToNull(description), nextProgramId);
        return detail(current, program);
    }

    /** Coachs éditeurs : uniquement des coachs actifs de la structure. */
    @Transactional
    public ProgramDetail replaceEditors(CurrentMember current, UUID id, Set<UUID> memberIds) {
        Program program = live(id);
        Map<UUID, Member> found = members.findAllById(memberIds).stream()
                .collect(Collectors.toMap(Member::getId, Function.identity()));
        for (UUID memberId : memberIds) {
            Member m = found.get(memberId);
            if (m == null || !m.isActive() || m.getRole() != MemberRole.FACILITATOR) {
                throw ApiException.invalid("memberIds", "NOT_A_COACH", "Seuls les coachs de la structure peuvent être éditeurs.");
            }
        }
        program.replaceEditors(memberIds, current.organizationId());
        return detail(current, program);
    }

    /** Copie le programme avec ses étapes, activités et livrables attendus ; sans cohortes ni éditeurs. */
    @Transactional
    public ProgramDetail duplicate(CurrentMember current, UUID id) {
        Program source = live(id);
        Program copy = programs.save(new Program(copyTitle(source.getTitle()), source.getDescription()));
        for (Step step : steps.findAllByProgramIdAndDeletedAtIsNullOrderByPosition(source.getId())) {
            Step stepCopy = steps.save(new Step(copy.getId(), step.getTitle(), step.getDescription(), step.getPosition()));
            for (Activity activity : activities.findAllByStepIdAndDeletedAtIsNullOrderByPosition(step.getId())) {
                Activity duplicate = new Activity(stepCopy.getId(), activity.content(), activity.getPosition());
                duplicate.attachResources(activity.resourceIds(), activity.getOrganizationId());
                activities.save(duplicate);
            }
        }
        return detail(current, copy);
    }

    @Transactional
    public ProgramDetail archive(CurrentMember current, UUID id, boolean archived) {
        Program program = live(id);
        if (archived) program.archive(clock.instant());
        else program.unarchive();
        return detail(current, program);
    }

    /** Corbeille, si aucune cohorte ; sinon il faut archiver. Les programmes qui le suivaient ne le suivent plus. */
    @Transactional
    public void delete(UUID id) {
        Program program = live(id);
        if (cohorts.countCohorts(id) > 0) {
            throw ApiException.conflict("HAS_HISTORY", "Ce programme a des cohortes : archivez-le plutôt que de le supprimer.");
        }
        program.delete(clock.instant());
    }

    @Transactional
    public ProgramDetail restore(CurrentMember current, UUID id) {
        Program program = programs.findById(id).filter(Program::isDeleted).orElseThrow(ApiException::notFound);
        program.restore();
        return detail(current, program);
    }

    /** Programme visible (non supprimé) de la structure active. */
    @Transactional(readOnly = true)
    public Program live(UUID id) {
        return programs.findById(id).filter(p -> !p.isDeleted()).orElseThrow(ApiException::notFound);
    }

    // ------------------------------------------------------------------ interne

    private ProgramDetail detail(CurrentMember current, Program program) {
        programs.flush(); // la version renvoyée doit être celle d'après la modification
        Program next = program.getNextProgramId() == null ? null
                : programs.findById(program.getNextProgramId()).filter(p -> !p.isDeleted()).orElse(null);
        List<Member> editors = members.findAllById(program.editorIds()).stream().filter(Member::isActive).toList();
        ProgramSummary counts = withCounts(List.of(program)).getFirst();
        return new ProgramDetail(program, next, editors, cohorts.countCohorts(program.getId()),
                policy.canEditContent(current, program), counts.stepCount(), counts.activityCount(), counts.deliverableCount());
    }

    /** Le programme suivant existe, n'est pas lui-même, et la chaîne ne boucle pas (A → B → A). */
    private void checkNext(Program program, UUID nextId) {
        Map<UUID, Program> byId = programs.findAllByDeletedAtIsNull().stream()
                .collect(Collectors.toMap(Program::getId, Function.identity()));
        if (!byId.containsKey(nextId)) {
            throw ApiException.invalid("nextProgramId", "NOT_FOUND", "Ce programme n'existe pas.");
        }
        Set<UUID> seen = new HashSet<>(Set.of(program.getId()));
        for (UUID cursor = nextId; cursor != null; cursor = byId.containsKey(cursor) ? byId.get(cursor).getNextProgramId() : null) {
            if (!seen.add(cursor)) {
                throw ApiException.invalid("nextProgramId", "CHAIN_LOOP",
                        "Ce choix créerait une boucle : ce programme mène déjà à celui-ci.");
            }
        }
    }

    private static List<Program> chainOrder(List<Program> all) {
        Map<UUID, Program> byId = new HashMap<>();
        all.forEach(p -> byId.put(p.getId(), p));
        Set<UUID> pointedTo = all.stream().map(Program::getNextProgramId).filter(Objects::nonNull).collect(Collectors.toSet());
        LinkedHashSet<Program> ordered = new LinkedHashSet<>();
        for (Program head : all) {
            if (pointedTo.contains(head.getId())) continue;
            for (Program p = head; p != null && ordered.add(p); p = byId.get(p.getNextProgramId())) {
                // suit la chaîne depuis son début
            }
        }
        ordered.addAll(all); // programmes restants (chaîne dont le début est archivé, par exemple)
        return new ArrayList<>(ordered);
    }

    private List<ProgramSummary> withCounts(List<Program> list) {
        if (list.isEmpty()) return List.of();
        List<Step> liveSteps = steps.findAllByProgramIdInAndDeletedAtIsNull(list.stream().map(Program::getId).toList());
        Map<UUID, UUID> programOfStep = liveSteps.stream().collect(Collectors.toMap(Step::getId, Step::getProgramId));
        List<Activity> liveActivities = liveSteps.isEmpty() ? List.of()
                : activities.findAllByStepIdInAndDeletedAtIsNullOrderByPosition(programOfStep.keySet());
        Map<UUID, Long> stepCounts = liveSteps.stream().collect(Collectors.groupingBy(Step::getProgramId, Collectors.counting()));
        Map<UUID, Long> activityCounts = liveActivities.stream()
                .collect(Collectors.groupingBy(a -> programOfStep.get(a.getStepId()), Collectors.counting()));
        Map<UUID, Long> deliverableCounts = liveActivities.stream().filter(a -> a.getDeliverableFormat() != null)
                .collect(Collectors.groupingBy(a -> programOfStep.get(a.getStepId()), Collectors.counting()));
        return list.stream().map(p -> new ProgramSummary(p,
                stepCounts.getOrDefault(p.getId(), 0L).intValue(),
                activityCounts.getOrDefault(p.getId(), 0L).intValue(),
                deliverableCounts.getOrDefault(p.getId(), 0L).intValue())).toList();
    }

    private static String copyTitle(String title) {
        String copy = title + " (copie)";
        return copy.length() <= 150 ? copy : copy.substring(0, 150);
    }

    static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
