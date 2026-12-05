package sn.jappo.cohort.app;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.cohort.domain.Cohort;
import sn.jappo.cohort.domain.Enrollment;
import sn.jappo.cohort.domain.Project;
import sn.jappo.program.domain.Program;
import sn.jappo.program.domain.ProgramRepositories.ProgramRepository;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;

import java.text.Normalizer;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Écran Projets (docs/produit.md, § 7.2) : tous les projets visibles, chacun avec sa participation la
 * plus récente parmi les cohortes retenues par les filtres. La progression se calcule (rien n'est
 * stocké) : filtres, tri et pagination se font donc ici, en mémoire, sur le périmètre de la personne.
 */
@Service
public class ProjectListService {

    /** Champs triables, nom public → comparateur. */
    public enum SortKey { name, program, cohort, progress, currentStep, status, lateCount, pendingReviewCount, daysInStep, lastActivityAt }

    public record Order(SortKey key, boolean descending) {
    }

    /**
     * @param statuses statuts retenus (vide : tous) ; COMPLETED inclut les projets promus
     * @param late     seulement les projets en cours avec au moins une activité en retard
     * @param stalled  seulement les projets en cours bloqués dans leur étape au-delà du seuil
     */
    public record Filters(UUID programId, UUID cohortId, Set<Enrollment.Status> statuses, boolean late, boolean stalled, String q) {
    }

    public record Row(Project project, Enrollment enrollment, Program program, Cohort cohort, Progress.Result progress,
                      List<People.Person> holders, List<People.Person> coaches, boolean stalled, Instant lastActivityAt) {
        public Enrollment.Status status() {
            return enrollment.status();
        }

        public boolean active() {
            return enrollment.isActive();
        }
    }

    /** Nombre de projets par vue (pour les pastilles du filtre), avant les filtres de statut. */
    public record Counts(int all, int inProgress, int late, int stalled, int finished, int stopped) {
    }

    public record Result(List<Row> rows, Counts counts) {
    }

    private final TrackingService tracking;
    private final CohortService cohortService;
    private final ProgramRepository programs;
    private final People people;

    public ProjectListService(TrackingService tracking, CohortService cohortService, ProgramRepository programs, People people) {
        this.tracking = tracking;
        this.cohortService = cohortService;
        this.programs = programs;
        this.people = people;
    }

    /** Toutes les lignes qui répondent aux filtres, triées ; l'appelant pagine (ou exporte tout). */
    @Transactional(readOnly = true)
    public Result list(CurrentMember current, Filters filters, List<Order> orders) {
        Map<UUID, Optional<Program>> found = new HashMap<>();
        List<Cohort> scope = new ArrayList<>();
        for (Cohort cohort : cohortService.list(current, filters.programId(), null)) {
            if (filters.cohortId() != null && !cohort.getId().equals(filters.cohortId())) continue;
            Optional<Program> program = found.computeIfAbsent(cohort.getProgramId(), id -> programs.findById(id).filter(p -> !p.isDeleted()));
            if (program.isPresent()) scope.add(cohort);
        }
        if (scope.isEmpty()) return new Result(List.of(), new Counts(0, 0, 0, 0, 0, 0));
        Map<UUID, Cohort> cohortsById = scope.stream().collect(Collectors.toMap(Cohort::getId, Function.identity()));

        // Participation la plus récente de chaque projet dans le périmètre
        Map<UUID, TrackingService.EnrollmentView> latest = new LinkedHashMap<>();
        for (List<TrackingService.EnrollmentView> views : tracking.views(scope).values()) {
            for (TrackingService.EnrollmentView v : views) {
                latest.merge(v.project().getId(), v, (a, b) ->
                        b.enrollment().getStartedAt().isAfter(a.enrollment().getStartedAt()) ? b : a);
            }
        }

        Set<UUID> memberIds = new HashSet<>();
        latest.values().forEach(v -> {
            memberIds.addAll(v.project().holderIds());
            memberIds.addAll(cohortsById.get(v.enrollment().getCohortId()).facilitatorIds());
        });
        Map<UUID, People.Person> names = people.of(memberIds);
        int threshold = tracking.stalledThreshold();
        String query = normalize(filters.q());

        List<Row> matching = new ArrayList<>();
        for (TrackingService.EnrollmentView v : latest.values()) {
            Cohort cohort = cohortsById.get(v.enrollment().getCohortId());
            List<People.Person> holders = persons(v.project().holderIds(), names);
            if (!query.isEmpty() && !matches(query, v.project().getName(), holders)) continue;
            Progress.Result p = v.progress();
            boolean stalled = v.enrollment().isActive() && !p.finished() && p.daysInStep() > threshold;
            matching.add(new Row(v.project(), v.enrollment(), found.get(cohort.getProgramId()).orElseThrow(), cohort, p, holders,
                    persons(cohort.facilitatorIds(), names), stalled, lastActivity(v)));
        }

        Counts counts = new Counts(matching.size(),
                (int) matching.stream().filter(Row::active).count(),
                (int) matching.stream().filter(r -> r.active() && r.progress().lateCount() > 0).count(),
                (int) matching.stream().filter(Row::stalled).count(),
                (int) matching.stream().filter(r -> r.status() == Enrollment.Status.COMPLETED || r.status() == Enrollment.Status.PROMOTED).count(),
                (int) matching.stream().filter(r -> r.status() == Enrollment.Status.ON_HOLD || r.status() == Enrollment.Status.DROPPED).count());

        Set<Enrollment.Status> statuses = new HashSet<>(filters.statuses());
        if (statuses.contains(Enrollment.Status.COMPLETED)) statuses.add(Enrollment.Status.PROMOTED);
        List<Row> rows = matching.stream()
                .filter(r -> statuses.isEmpty() || statuses.contains(r.status()))
                .filter(r -> !filters.late() || (r.active() && r.progress().lateCount() > 0))
                .filter(r -> !filters.stalled() || r.stalled())
                .sorted(comparator(orders))
                .toList();
        return new Result(rows, counts);
    }

    /** Tri demandé ; par défaut, les projets en cours d'abord, puis par nom. Le nom départage toujours. */
    private static Comparator<Row> comparator(List<Order> orders) {
        Comparator<Row> byName = Comparator.comparing(r -> r.project().getName(), String.CASE_INSENSITIVE_ORDER);
        if (orders.isEmpty()) return Comparator.comparing((Row r) -> !r.active()).thenComparing(byName);
        Comparator<Row> result = null;
        for (Order o : orders) {
            Comparator<Row> c = switch (o.key()) {
                case name -> byName;
                case program -> Comparator.comparing(r -> r.program().getTitle(), String.CASE_INSENSITIVE_ORDER);
                case cohort -> Comparator.comparing(r -> r.cohort().getName(), String.CASE_INSENSITIVE_ORDER);
                case progress -> Comparator.comparingInt(r -> r.progress().percent());
                // Terminés après la dernière étape
                case currentStep -> Comparator.comparingInt(r -> r.progress().currentStep() == null ? Integer.MAX_VALUE : r.progress().currentStep().getPosition());
                case status -> Comparator.comparingInt(r -> r.status().ordinal());
                case lateCount -> Comparator.comparingInt(r -> r.active() ? r.progress().lateCount() : 0);
                case pendingReviewCount -> Comparator.comparingInt(r -> r.active() ? r.progress().toReview() : 0);
                case daysInStep -> Comparator.comparingLong(r -> r.active() ? r.progress().daysInStep() : 0);
                case lastActivityAt -> Comparator.comparing(Row::lastActivityAt);
            };
            if (o.descending()) c = c.reversed();
            result = result == null ? c : result.thenComparing(c);
        }
        return result.thenComparing(byName);
    }

    public static List<Order> parseSort(List<String> sort) {
        if (sort == null) return List.of();
        // Spring découpe un seul `sort=progress,desc` en deux valeurs : on relit les morceaux un par un,
        // un sens (asc, desc) s'appliquant au champ qui le précède.
        List<Order> orders = new ArrayList<>();
        for (String spec : sort) {
            for (String part : spec.split(",")) {
                String token = part.trim();
                if (token.isEmpty()) continue;
                if (token.equalsIgnoreCase("asc") || token.equalsIgnoreCase("desc")) {
                    if (orders.isEmpty()) throw malformed(token);
                    Order last = orders.removeLast();
                    orders.add(new Order(last.key(), token.equalsIgnoreCase("desc")));
                    continue;
                }
                try {
                    orders.add(new Order(SortKey.valueOf(token), false));
                } catch (IllegalArgumentException e) {
                    throw malformed(token);
                }
            }
        }
        return orders;
    }

    private static ApiException malformed(String token) {
        return new ApiException(org.springframework.http.HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", "error.sortUnavailable", "sort", token);
    }

    /** Dernière trace d'activité : entrée dans la cohorte, activité terminée, livrable rendu. */
    private static Instant lastActivity(TrackingService.EnrollmentView v) {
        Instant last = v.enrollment().getStartedAt();
        for (Progress.StepStatus s : v.progress().steps()) {
            for (Progress.ActivityStatus a : s.activities()) {
                if (a.completedAt() != null && a.completedAt().isAfter(last)) last = a.completedAt();
                if (a.submittedAt() != null && a.submittedAt().isAfter(last)) last = a.submittedAt();
            }
        }
        return last;
    }

    private static List<People.Person> persons(Collection<UUID> ids, Map<UUID, People.Person> names) {
        return ids.stream().map(names::get).filter(Objects::nonNull)
                .sorted(Comparator.comparing(People.Person::firstName).thenComparing(People.Person::lastName)).toList();
    }

    private static boolean matches(String query, String projectName, List<People.Person> holders) {
        if (normalize(projectName).contains(query)) return true;
        return holders.stream().anyMatch(h -> normalize(h.firstName() + " " + h.lastName()).contains(query));
    }

    /** Sans casse ni accents : « eleve » trouve « Élevé ». */
    static String normalize(String text) {
        if (text == null) return "";
        return Normalizer.normalize(text.trim(), Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }
}
