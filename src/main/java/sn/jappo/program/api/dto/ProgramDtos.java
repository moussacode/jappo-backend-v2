package sn.jappo.program.api.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import sn.jappo.organization.domain.Member;
import sn.jappo.program.app.ContentService;
import sn.jappo.program.app.ProgramService;
import sn.jappo.program.domain.Activity;
import sn.jappo.program.domain.Program;
import sn.jappo.program.domain.Step;
import sn.jappo.resource.app.ResourceRef;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Corps des requêtes et réponses du module Programmes (docs/api.md, § 8.3).
 * Les PATCH reçoivent l'état complet des champs modifiables (un champ absent vaut « vide ») :
 * c'est ce qu'envoie l'enregistrement au fil de la saisie, et cela permet d'effacer un champ.
 */
public final class ProgramDtos {

    private ProgramDtos() {
    }

    // ------------------------------------------------------------------ requêtes

    public record CreateProgramRequest(@NotBlank @Size(max = 150) String title, @Size(max = 10_000) String description) {
    }

    public record UpdateProgramRequest(@NotNull Integer version, @NotBlank @Size(max = 150) String title,
                                       @Size(max = 10_000) String description, UUID nextProgramId) {
    }

    public record EditorsRequest(@NotNull @Size(max = 50) Set<UUID> memberIds) {
    }

    public record StepRequest(@NotBlank @Size(max = 150) String title, @Size(max = 10_000) String description,
                              @Min(0) @Max(500) Integer position) {
    }

    public record MoveRequest(UUID stepId, @NotNull @Min(0) @Max(500) Integer position) {
    }

    public record ActivityRequest(@NotBlank @Size(max = 200) String title, @Size(max = 100_000) String description,
                                  @NotNull Activity.Kind kind, Boolean required,
                                  @Min(0) @Max(730) Integer dueOffsetDays,
                                  Activity.DeliverableFormat deliverableFormat, UUID documentTemplateId,
                                  @Min(0) @Max(500) Integer position,
                                  /** Ressources jointes ; absent : inchangées. */
                                  @Size(max = 50) List<UUID> resourceIds) {
        public Activity.Content content() {
            return new Activity.Content(title, description, kind, required == null || required, dueOffsetDays,
                    deliverableFormat, documentTemplateId);
        }
    }

    // ------------------------------------------------------------------ réponses

    public record ProgramSummaryResponse(UUID id, String title, String description, UUID nextProgramId, boolean archived,
                                         int stepCount, int activityCount, int deliverableCount) {
        public static ProgramSummaryResponse of(ProgramService.ProgramSummary s) {
            Program p = s.program();
            return new ProgramSummaryResponse(p.getId(), p.getTitle(), p.getDescription(), p.getNextProgramId(),
                    p.isArchived(), s.stepCount(), s.activityCount(), s.deliverableCount());
        }
    }

    public record ProgramRef(UUID id, String title) {
    }

    public record EditorResponse(UUID memberId, UUID userId) {
    }

    public record ProgramResponse(UUID id, String title, String description, ProgramRef nextProgram, boolean archived,
                                  Instant archivedAt, List<EditorResponse> editors, long cohortCount, boolean canEditContent,
                                  int stepCount, int activityCount, int deliverableCount, int version, Instant createdAt) {
        public static ProgramResponse of(ProgramService.ProgramDetail d) {
            Program p = d.program();
            return new ProgramResponse(p.getId(), p.getTitle(), p.getDescription(),
                    d.next() == null ? null : new ProgramRef(d.next().getId(), d.next().getTitle()),
                    p.isArchived(), p.getArchivedAt(),
                    d.editors().stream().map((Member m) -> new EditorResponse(m.getId(), m.getUserId())).toList(),
                    d.cohortCount(), d.canEditContent(), d.stepCount(), d.activityCount(), d.deliverableCount(),
                    p.getVersion(), p.getCreatedAt());
        }
    }

    public record ActivityResponse(UUID id, UUID stepId, String title, String description, Activity.Kind kind, boolean required,
                                   Integer dueOffsetDays, Activity.DeliverableFormat deliverableFormat, UUID documentTemplateId,
                                   int position, List<ResourceRef> resources) {
        public static ActivityResponse of(Activity a, Map<UUID, ResourceRef> refs) {
            return new ActivityResponse(a.getId(), a.getStepId(), a.getTitle(), a.getDescription(), a.getKind(), a.isRequired(),
                    a.getDueOffsetDays(), a.getDeliverableFormat(), a.getDocumentTemplateId(), a.getPosition(),
                    ResourceRef.sorted(a.resourceIds(), refs));
        }
    }

    public record StepResponse(UUID id, String title, String description, int position, List<ActivityResponse> activities) {
        public static StepResponse of(Step s, List<Activity> activities, Map<UUID, ResourceRef> refs) {
            return new StepResponse(s.getId(), s.getTitle(), s.getDescription(), s.getPosition(),
                    activities.stream().map(a -> ActivityResponse.of(a, refs)).toList());
        }

        public static StepResponse of(ContentService.StepContent c, Map<UUID, ResourceRef> refs) {
            return of(c.step(), c.activities(), refs);
        }
    }

    /** Ressources jointes à ces activités, pour les résoudre en une fois. */
    public static java.util.Set<UUID> resourceIds(List<Activity> activities) {
        java.util.Set<UUID> ids = new HashSet<>();
        activities.forEach(a -> ids.addAll(a.resourceIds()));
        return ids;
    }

    public record ContentResponse(UUID programId, boolean canEdit, List<StepResponse> items) {
        public static ContentResponse of(ContentService.ProgramContent c, Map<UUID, ResourceRef> refs) {
            return new ContentResponse(c.program().getId(), c.canEdit(), c.steps().stream().map(s -> StepResponse.of(s, refs)).toList());
        }
    }
}
