package sn.jappo.cohort.app;

import sn.jappo.cohort.domain.CohortActivity;
import sn.jappo.cohort.domain.CohortStep;
import sn.jappo.cohort.domain.Enrollment;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Le seul calcul de progression (docs/produit.md, § 6.8 et 6.9). Rien n'est stocké.
 *
 * - Une activité est terminée : avec livrable, quand il est validé (module Livrables, à venir :
 *   d'ici là, jamais) ; sans livrable, quand elle est marquée faite.
 * - Progression = activités obligatoires terminées ÷ activités obligatoires (contenu commun et
 *   activités ponctuelles du projet). Aucune obligatoire : 100 %.
 * - Étape en cours : la première étape qui a une activité obligatoire non terminée.
 * - En retard : échéance passée (fin de journée, fuseau de la structure) et activité non terminée.
 */
public final class Progress {

    public enum ActivityState { DONE, LATE, TODO }

    public record ActivityStatus(CohortActivity activity, LocalDate dueDate, ActivityState state, Instant completedAt) {
    }

    public record StepStatus(CohortStep step, List<ActivityStatus> activities, int required, int done) {
        public boolean complete() {
            return done >= required;
        }
    }

    public record Result(int percent, int required, int done, CohortStep currentStep, int lateCount, long daysInStep,
                         List<StepStatus> steps) {
        public boolean finished() {
            return currentStep == null;
        }
    }

    private Progress() {
    }

    public static Result of(Enrollment enrollment, List<CohortStep> steps, List<CohortActivity> activities,
                            LocalDate cohortStart, LocalDate today, ZoneId zone) {
        List<StepStatus> stepStatuses = new ArrayList<>();
        int required = 0, done = 0, late = 0;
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
                Instant completedAt = completedAt(enrollment, a);
                LocalDate due = a.dueDate(cohortStart);
                ActivityState state = completedAt != null ? ActivityState.DONE
                        : due != null && due.isBefore(today) ? ActivityState.LATE : ActivityState.TODO;
                statuses.add(new ActivityStatus(a, due, state, completedAt));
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
        return new Result(percent, required, done, current, late, Math.max(0, daysInStep), stepStatuses);
    }

    /** Terminée : marquée faite (activité sans livrable). Les livrables validés s'ajouteront ici. */
    private static Instant completedAt(Enrollment enrollment, CohortActivity activity) {
        if (activity.getDeliverableFormat() != null) return null;
        return enrollment.completion(activity.getId()).map(Enrollment.Completion::completedAt).orElse(null);
    }
}
