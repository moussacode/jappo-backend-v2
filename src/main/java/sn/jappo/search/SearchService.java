package sn.jappo.search;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.auth.domain.AuthRepositories.UserAccountRepository;
import sn.jappo.auth.domain.UserAccount;
import sn.jappo.cohort.app.CohortService;
import sn.jappo.cohort.app.ProjectListService;
import sn.jappo.cohort.domain.Cohort;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.MemberRole;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.program.domain.Activity;
import sn.jappo.program.domain.Program;
import sn.jappo.program.domain.ProgramRepositories.ActivityRepository;
import sn.jappo.program.domain.ProgramRepositories.ProgramRepository;
import sn.jappo.program.domain.ProgramRepositories.StepRepository;
import sn.jappo.program.domain.Step;
import sn.jappo.shared.security.CurrentMember;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Recherche globale ⌘K (docs/produit.md, § 4) : programmes, cohortes, projets, membres et activités,
 * dans le périmètre de la personne. L'admin voit tout ; un coach, les programmes, ses cohortes et
 * leurs projets (pas la liste des membres, qui vit dans les Paramètres).
 */
@Service
public class SearchService {

    public record CohortHit(Cohort cohort, Program program, Cohort.Status status) {
    }

    public record MemberHit(Member member, UserAccount user) {
    }

    public record ActivityHit(Activity activity, Step step, Program program) {
    }

    public record Result(List<Program> programs, List<CohortHit> cohorts, List<ProjectListService.Row> projects,
                         List<MemberHit> members, List<ActivityHit> activities, List<sn.jappo.resource.domain.Resource> resources) {
        static Result empty() {
            return new Result(List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
        }
    }

    private final ProgramRepository programs;
    private final StepRepository steps;
    private final ActivityRepository activities;
    private final CohortService cohorts;
    private final ProjectListService projects;
    private final MemberRepository members;
    private final UserAccountRepository users;
    private final sn.jappo.resource.domain.ResourceRepository resourceRepository;

    public SearchService(ProgramRepository programs, StepRepository steps, ActivityRepository activities, CohortService cohorts,
                         ProjectListService projects, MemberRepository members, UserAccountRepository users,
                         sn.jappo.resource.domain.ResourceRepository resourceRepository) {
        this.resourceRepository = resourceRepository;
        this.programs = programs;
        this.steps = steps;
        this.activities = activities;
        this.cohorts = cohorts;
        this.projects = projects;
        this.members = members;
        this.users = users;
    }

    /** Au plus {@code limit} résultats par groupe, les plus proches d'abord (début du nom, puis début d'un mot). */
    @Transactional(readOnly = true)
    public Result search(CurrentMember current, String query, int limit) {
        String q = normalize(query);
        if (q.isEmpty()) return Result.empty();

        Map<UUID, Program> live = programs.findAllByDeletedAtIsNull().stream()
                .collect(Collectors.toMap(Program::getId, Function.identity()));

        // Les programmes archivés après les actifs
        List<Program> programHits = best(live.values().stream(), Program::getTitle, q, limit, Comparator.comparing(Program::isArchived));

        // Les cohortes closes après les autres
        LocalDate today = cohorts.today();
        List<CohortHit> cohortHits = best(cohorts.list(current, null, null).stream().filter(c -> live.containsKey(c.getProgramId())),
                Cohort::getName, q, limit, Comparator.comparing((Cohort c) -> c.status(today) == Cohort.Status.CLOSED)).stream()
                .map(c -> new CohortHit(c, live.get(c.getProgramId()), c.status(today))).toList();

        // Projets : par nom ou par porteur, en cours d'abord (même règle que l'écran Projets)
        List<ProjectListService.Row> projectHits = projects.list(current,
                        new ProjectListService.Filters(null, null, Set.of(), false, false, query), List.of())
                .rows().stream().limit(limit).toList();

        List<MemberHit> memberHits = current.is(MemberRole.ADMIN) ? members(q, query, limit) : List.of();

        // Activités des programmes actifs (non archivés)
        Map<UUID, Program> active = live.values().stream().filter(p -> !p.isArchived())
                .collect(Collectors.toMap(Program::getId, Function.identity()));
        Map<UUID, Step> stepsById = active.isEmpty() ? Map.of() : steps.findAllByProgramIdInAndDeletedAtIsNull(active.keySet()).stream()
                .collect(Collectors.toMap(Step::getId, Function.identity()));
        List<Activity> candidates = stepsById.isEmpty() ? List.of()
                : activities.findAllByStepIdInAndDeletedAtIsNullOrderByPosition(stepsById.keySet());
        List<ActivityHit> activityHits = best(candidates.stream(), Activity::getTitle, q, limit, (a, b) -> 0).stream()
                .map(a -> {
                    Step step = stepsById.get(a.getStepId());
                    return new ActivityHit(a, step, active.get(step.getProgramId()));
                }).toList();

        // Bibliothèque (hors archivées) : titre et description, les plus proches par le titre
        String like = "%" + query.strip().toLowerCase(Locale.ROOT) + "%";
        List<sn.jappo.resource.domain.Resource> resourceHits = best(resourceRepository.search(false, null, like,
                        PageRequest.of(0, Math.min(limit * 4, 100))).getContent().stream(), sn.jappo.resource.domain.Resource::getTitle, q, limit,
                (a, b) -> 0);

        return new Result(programHits, cohortHits, projectHits, memberHits, activityHits, resourceHits);
    }

    /** Par nom ou email ; trouvés par le nom d'abord. */
    private List<MemberHit> members(String q, String query, int limit) {
        String like = "%" + query.strip().toLowerCase(Locale.ROOT) + "%";
        List<Member> found = members.search(EnumSet.allOf(MemberRole.class), like, PageRequest.of(0, Math.min(limit * 4, 100))).getContent();
        Map<UUID, UserAccount> accounts = users.findAllById(found.stream().map(Member::getUserId).toList()).stream()
                .collect(Collectors.toMap(UserAccount::getId, Function.identity()));
        return found.stream().filter(m -> accounts.containsKey(m.getUserId()))
                .map(m -> new MemberHit(m, accounts.get(m.getUserId())))
                .sorted(Comparator.comparingInt((MemberHit h) -> {
                            int byName = score(normalize(h.user().getFirstName() + " " + h.user().getLastName()), q);
                            return byName < 0 ? 3 : byName;
                        })
                        .thenComparing(h -> h.user().getFirstName(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(h -> h.user().getLastName(), String.CASE_INSENSITIVE_ORDER))
                .limit(limit).toList();
    }

    /** Éléments dont le texte contient la recherche, triés par proximité, puis par {@code then}, puis par texte. */
    private static <T> List<T> best(Stream<T> items, Function<T, String> text, String q, int limit, Comparator<T> then) {
        record Scored<T>(T item, int score, String text) {
        }
        Comparator<Scored<T>> order = Comparator.<Scored<T>>comparingInt(Scored::score)
                .thenComparing(Scored::item, then)
                .thenComparing(Scored::text, String.CASE_INSENSITIVE_ORDER);
        return items.map(i -> new Scored<>(i, score(normalize(text.apply(i)), q), text.apply(i)))
                .filter(s -> s.score() >= 0)
                .sorted(order)
                .limit(limit).map(Scored::item).toList();
    }

    /** 0 : le texte commence par la recherche ; 1 : un de ses mots commence par elle ; 2 : il la contient ; -1 : absente. */
    static int score(String text, String q) {
        if (text.startsWith(q)) return 0;
        int at = text.indexOf(q);
        if (at < 0) return -1;
        while (at > 0) {
            if (!Character.isLetterOrDigit(text.charAt(at - 1))) return 1;
            at = text.indexOf(q, at + 1);
        }
        return 2;
    }

    /** Sans casse ni accents : « eleve » trouve « Élevé ». */
    static String normalize(String text) {
        if (text == null) return "";
        return Normalizer.normalize(text.strip(), Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }
}
