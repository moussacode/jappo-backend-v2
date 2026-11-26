package sn.jappo.cohort.app;

import sn.jappo.cohort.domain.CohortActivity;
import sn.jappo.cohort.domain.CohortStep;
import sn.jappo.cohort.domain.DeliverableStatus;
import sn.jappo.cohort.domain.Enrollment;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Le seul calcul de progression (docs/produit.md, § 6.8 et 6.9). Rien n'est stocké.
 *
 * - Une activité est terminée : avec livrable, quand il est validé ; sans livrable, quand elle
 *   est marquée faite.
 * - Progression = activités obligatoires terminées ÷ activités obligatoires (contenu commun et
 *   activités ponctuelles du projet). Aucune obligatoire : 100 %.
 * - Étape en cours : la première étape qui a une activité obligatoire non terminée.
 * - En retard : échéance passée (fin de journée, fuseau de la structure) et activité non terminée.
 *   Un livrable rendu, qui attend le coach, n'est pas en retard ; un livrable à corriger suit
 *   l'échéance de correction si le coach en a fixé une.
 */
public final class Progress {

    public enum ActivityState { DONE, LATE, TODO }

    /** `deliverable` : statut du livrable (null sans livrable attendu). */
    public record ActivityStatus(CohortActivity activity, LocalDate dueDate, ActivityState state, Instant completedAt,
                                 DeliverableStatus deliverable, int versionCount, Instant submittedAt) {
    }

    public record StepStatus(CohortStep step, List<ActivityStatus> activities, int required, int done) {
        public boolean complete() {
            return done >= required;
        }
    }

    /** `toReview` : livrables rendus qui attendent le retour du coach. */
    public record Result(int percent, int required, int done, CohortStep currentStep, int lateCount, long daysInStep,
                         int toReview, List<StepStatus> steps) {
        public boolean finished() {
            return currentStep == null;
        }
    }

    private Progress() {
    }

    /** @param deliverables état des livrables de cette participation, par activité */
    public static Result of(Enrollment enrollment, List<CohortStep> steps, List<CohortActivity> activities,
                            Map<UUID, DeliverableStates.State> deliverables, LocalDate cohortStart, LocalDate today, ZoneId zone) {
        List<StepStatus> stepStatuses = new ArrayList<>();
        int required = 0, done = 0, late = 0, toReview = 0;
        CohortStep current = null;
        Instant enteredCurrent = enrollment.getStartedAt();
        Instant lastDoneBefore = enrollment.getStartedAt();

        for (CohortStep step : steps.stream().sorted(Comparator.comparingInt(CohortStep::getPosition)).toList()) {
            List<ActivityStatus> statuses = new ArrayList<>();
            int stepRequired = 0, stepDone = 0;
            Instant stepLastDone = null;
            for (CohortActivity a : activities.stream()
                    .filter(a -> a.getCohortStepId().equals(step.getId()) && a.isLive() && a.appliesTo(enrollment.getId()))
                    .sorted(Comparator.comparingInt(CohortActivity::getPosition)).toList()) {
                DeliverableStates.State d = a.getDeliverableFormat() == null ? null : deliverables.get(a.getId());
                DeliverableStatus deliverable = a.getDeliverableFormat() == null ? null : d == null ? DeliverableStatus.TO_SUBMIT : d.status();
                Instant completedAt = completedAt(enrollment, a, d);
                LocalDate due = a.dueDate(cohortStart);
                if (deliverable == DeliverableStatus.CHANGES_REQUESTED && d.correctionDueDate() != null) due = d.correctionDueDate();
                ActivityState state = completedAt != null ? ActivityState.DONE
                        : deliverable != DeliverableStatus.SUBMITTED && due != null && due.isBefore(today) ? ActivityState.LATE
                        : ActivityState.TODO;
                if (deliverable == DeliverableStatus.SUBMITTED) toReview++;
                statuses.add(new ActivityStatus(a, due, state, completedAt, deliverable,
                        d == null ? 0 : d.versionCount(), d == null ? null : d.submittedAt()));
                if (state == ActivityState.LATE) late++;
                if (a.isRequired()) {
                    stepRequired++;
                    if (completedAt != null) {
                        stepDone++;
                        if (stepLastDone == null || completedAt.isAfter(stepLastDone)) stepLastDone = completedAt;
                    }
                }
            }
            required += stepRequired;
            done += stepDone;
            StepStatus status = new StepStatus(step, statuses, stepRequired, stepDone);
            stepStatuses.add(status);
            if (current == null) {
                if (!status.complete()) {
                    current = step;
                    enteredCurrent = lastDoneBefore;
                } else if (stepLastDone != null) {
                    lastDoneBefore = stepLastDone;
                }
            }
        }
        int percent = required == 0 ? 100 : (int) Math.floor(done * 100.0 / required);
        long daysInStep = current == null ? 0 : ChronoUnit.DAYS.between(enteredCurrent.atZone(zone).toLocalDate(), today);
        return new Result(percent, required, done, current, late, Math.max(0, daysInStep), toReview, stepStatuses);
    }

    /** Terminée : livrable validé, ou activité sans livrable marquée faite. */
    private static Instant completedAt(Enrollment enrollment, CohortActivity activity, DeliverableStates.State deliverable) {
        if (activity.getDeliverableFormat() != null) {
            if (deliverable == null || deliverable.status() != DeliverableStatus.APPROVED) return null;
            return deliverable.approvedAt() != null ? deliverable.approvedAt() : enrollment.getStartedAt();
        }
        return enrollment.completion(activity.getId()).map(Enrollment.Completion::completedAt).orElse(null);
    }
}
