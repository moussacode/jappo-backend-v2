package sn.jappo.deliverable.api;

import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.cohort.app.People;
import sn.jappo.deliverable.api.DeliverableDtos.CommentRequest;
import sn.jappo.deliverable.api.DeliverableDtos.CommentResponse;
import sn.jappo.deliverable.api.DeliverableDtos.ContentRequest;
import sn.jappo.deliverable.api.DeliverableDtos.DecisionRequest;
import sn.jappo.deliverable.api.DeliverableDtos.DeliverableResponse;
import sn.jappo.deliverable.api.DeliverableDtos.ReviewItem;
import sn.jappo.deliverable.api.DeliverableDtos.VersionResponse;
import sn.jappo.deliverable.app.DeliverableService;
import sn.jappo.deliverable.domain.DeliverableComment;
import sn.jappo.deliverable.domain.DeliverableVersion;
import sn.jappo.file.app.FileService;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import sn.jappo.shared.web.Items;

/**
 * Livrables (docs/api.md, § 8.6). Un livrable se désigne par sa participation et son activité :
 * `/enrollments/{enrollmentId}/deliverables/{activityId}`, qu'il ait déjà été commencé ou non.
 */
@RestController
@RequestMapping("/api/v1/orgs/{orgId}")
public class DeliverableController {

    private static final String BASE = "/enrollments/{enrollmentId}/deliverables/{activityId}";

    private final DeliverableService service;
    private final People people;
    private final Clock clock;

    public DeliverableController(DeliverableService service, People people, Clock clock) {
        this.service = service;
        this.people = people;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ retours

    public record FeedbackResponse(UUID activityId, String activityTitle, sn.jappo.deliverable.domain.DeliverableComment.Kind kind,
                                   String body, DeliverableDtos.Person author, java.time.Instant at) {
    }

    @Operation(summary = "Derniers retours sur les livrables d'un projet", description = "Corrections demandées, validations, "
            + "réouvertures et commentaires de l'équipe, du plus récent au plus ancien (6 au plus). Porteurs, coachs de la cohorte, admin.")
    @Authorize(Action.DELIVERABLE_VIEW)
    @GetMapping("/enrollments/{enrollmentId}/feedback")
    public Items<FeedbackResponse> feedback(@PathVariable UUID orgId, @PathVariable UUID enrollmentId) {
        List<DeliverableService.Feedback> list = service.recentFeedback(CurrentMember.require(), enrollmentId, 6);
        Map<UUID, People.Person> names = people.of(list.stream().map(DeliverableService.Feedback::authorMemberId).collect(java.util.stream.Collectors.toSet()));
        return new Items<>(list.stream().map(f -> new FeedbackResponse(f.activityId(), f.activityTitle(), f.kind(), f.body(),
                DeliverableDtos.Person.of(f.authorMemberId(), names), f.at())).toList());
    }

    // ------------------------------------------------------------------ livrable

    @Operation(summary = "Un livrable", description = "Statut, échéance effective, versions (sans contenu), brouillon (porteur), droits.")
    @Authorize(Action.DELIVERABLE_VIEW)
    @GetMapping(BASE)
    public DeliverableResponse get(@PathVariable UUID orgId, @PathVariable UUID enrollmentId, @PathVariable UUID activityId) {
        return respond(service.get(CurrentMember.require(), enrollmentId, activityId));
    }

    @Operation(summary = "Enregistrer le brouillon", description = "Texte ou document modèle ; visible des porteurs seulement.")
    @Authorize(Action.DELIVERABLE_SUBMIT)
    @PutMapping(BASE + "/draft")
    public DeliverableResponse saveDraft(@PathVariable UUID orgId, @PathVariable UUID enrollmentId, @PathVariable UUID activityId,
                                         @Valid @RequestBody ContentRequest request) {
        return respond(service.saveDraft(CurrentMember.require(), enrollmentId, activityId, request.content()));
    }

    @Operation(summary = "Abandonner le brouillon")
    @Authorize(Action.DELIVERABLE_SUBMIT)
    @DeleteMapping(BASE + "/draft")
    public DeliverableResponse deleteDraft(@PathVariable UUID orgId, @PathVariable UUID enrollmentId, @PathVariable UUID activityId) {
        return respond(service.deleteDraft(CurrentMember.require(), enrollmentId, activityId));
    }

    @Operation(summary = "Rendre", description = "Crée la version suivante, figée ; le livrable passe à « Rendu ». 409 si le statut ne le permet pas. "
            + "En-tête Idempotency-Key facultatif (64 caractères au plus) : la même clé renvoyée ne crée pas de seconde version.")
    @Authorize(Action.DELIVERABLE_SUBMIT)
    @PostMapping(BASE + "/submissions")
    @ResponseStatus(HttpStatus.CREATED)
    public DeliverableResponse submit(@PathVariable UUID orgId, @PathVariable UUID enrollmentId, @PathVariable UUID activityId,
                                      @Valid @RequestBody ContentRequest request,
                                      @RequestHeader(value = "Idempotency-Key", required = false) String submissionKey) {
        return respond(service.submit(CurrentMember.require(), enrollmentId, activityId, request.content(), submissionKey));
    }

    @Operation(summary = "Contenu d'une version")
    @Authorize(Action.DELIVERABLE_VIEW)
    @GetMapping(BASE + "/versions/{number}")
    public VersionResponse version(@PathVariable UUID orgId, @PathVariable UUID enrollmentId, @PathVariable UUID activityId,
                                   @PathVariable int number) {
        DeliverableVersion v = service.version(CurrentMember.require(), enrollmentId, activityId, number);
        Map<UUID, People.Person> names = people.of(v.getSubmittedByMemberId() == null ? Set.of() : Set.of(v.getSubmittedByMemberId()));
        return VersionResponse.of(v, service.fileOf(v), names);
    }

    @Operation(summary = "Fichier d'une version", description = "Toujours en pièce jointe, avec X-Content-Type-Options: nosniff.")
    @Authorize(Action.DELIVERABLE_VIEW)
    @GetMapping(BASE + "/versions/{number}/file")
    public ResponseEntity<InputStreamResource> file(@PathVariable UUID orgId, @PathVariable UUID enrollmentId, @PathVariable UUID activityId,
                                                    @PathVariable int number) {
        FileService.Download download = service.file(CurrentMember.require(), enrollmentId, activityId, number);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(download.file().getContentType()))
                .contentLength(download.file().getSizeBytes())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(download.file().getOriginalName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore().cachePrivate())
                .body(new InputStreamResource(download.content()));
    }

    // ------------------------------------------------------------------ relecture

    @Operation(summary = "Demander une correction", description = "Commentaire obligatoire, échéance de correction facultative.")
    @Authorize(Action.DELIVERABLE_REVIEW)
    @PostMapping(BASE + "/request-changes")
    public DeliverableResponse requestChanges(@PathVariable UUID orgId, @PathVariable UUID enrollmentId, @PathVariable UUID activityId,
                                              @Valid @RequestBody DecisionRequest request) {
        return respond(service.requestChanges(CurrentMember.require(), enrollmentId, activityId, request.body(), request.correctionDueDate()));
    }

    @Operation(summary = "Valider", description = "Commentaire facultatif. L'activité est terminée.")
    @Authorize(Action.DELIVERABLE_REVIEW)
    @PostMapping(BASE + "/approve")
    public DeliverableResponse approve(@PathVariable UUID orgId, @PathVariable UUID enrollmentId, @PathVariable UUID activityId,
                                       @Valid @RequestBody DecisionRequest request) {
        return respond(service.approve(CurrentMember.require(), enrollmentId, activityId, request.body()));
    }

    @Operation(summary = "Rouvrir un livrable validé", description = "Commentaire obligatoire ; le livrable repasse à « À corriger ».")
    @Authorize(Action.DELIVERABLE_REVIEW)
    @PostMapping(BASE + "/reopen")
    public DeliverableResponse reopen(@PathVariable UUID orgId, @PathVariable UUID enrollmentId, @PathVariable UUID activityId,
                                      @Valid @RequestBody DecisionRequest request) {
        return respond(service.reopen(CurrentMember.require(), enrollmentId, activityId, request.body()));
    }

    // ------------------------------------------------------------------ fil

    @Operation(summary = "Fil du livrable", description = "Messages et décisions, du plus ancien au plus récent.")
    @Authorize(Action.DELIVERABLE_VIEW)
    @GetMapping(BASE + "/comments")
    public Items<CommentResponse> comments(@PathVariable UUID orgId, @PathVariable UUID enrollmentId, @PathVariable UUID activityId) {
        CurrentMember me = CurrentMember.require();
        List<DeliverableComment> thread = service.comments(me, enrollmentId, activityId);
        return new Items<>(thread(thread, me));
    }

    @Operation(summary = "Commenter", description = "Peut citer une version (versionNumber).")
    @Authorize(Action.DELIVERABLE_VIEW)
    @PostMapping(BASE + "/comments")
    @ResponseStatus(HttpStatus.CREATED)
    public CommentResponse comment(@PathVariable UUID orgId, @PathVariable UUID enrollmentId, @PathVariable UUID activityId,
                                   @Valid @RequestBody CommentRequest request) {
        CurrentMember me = CurrentMember.require();
        return thread(List.of(service.comment(me, enrollmentId, activityId, request.body(), request.versionNumber())), me).getFirst();
    }

    @Operation(summary = "Modifier son message", description = "Par son auteur, dans les 15 minutes.")
    @Authorize(Action.DELIVERABLE_VIEW)
    @PatchMapping(BASE + "/comments/{commentId}")
    public CommentResponse editComment(@PathVariable UUID orgId, @PathVariable UUID enrollmentId, @PathVariable UUID activityId,
                                       @PathVariable UUID commentId, @Valid @RequestBody CommentRequest request) {
        CurrentMember me = CurrentMember.require();
        return thread(List.of(service.editComment(me, enrollmentId, activityId, commentId, request.body())), me).getFirst();
    }

    @Operation(summary = "Supprimer son message", description = "Par son auteur, dans les 15 minutes ; il reste « message supprimé ».")
    @Authorize(Action.DELIVERABLE_VIEW)
    @DeleteMapping(BASE + "/comments/{commentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteComment(@PathVariable UUID orgId, @PathVariable UUID enrollmentId, @PathVariable UUID activityId,
                              @PathVariable UUID commentId) {
        service.deleteComment(CurrentMember.require(), enrollmentId, activityId, commentId);
    }

    // ------------------------------------------------------------------ à relire

    @Operation(summary = "Livrables à relire d'une cohorte", description = "Rendus en attente de retour, du plus ancien au plus récent.")
    @Authorize(Action.COHORT_VIEW)
    @GetMapping("/cohorts/{cohortId}/reviews")
    public Items<ReviewItem> reviews(@PathVariable UUID orgId, @PathVariable UUID cohortId) {
        return new Items<>(service.reviews(CurrentMember.require(), cohortId).stream().map(ReviewItem::of).toList());
    }

    // ------------------------------------------------------------------ interne

    private DeliverableResponse respond(DeliverableService.View v) {
        Set<UUID> ids = new HashSet<>(v.context().project().holderIds());
        ids.addAll(v.context().cohort().facilitatorIds());
        v.versions().forEach(x -> ids.add(x.getSubmittedByMemberId()));
        return DeliverableResponse.of(v, people.of(ids));
    }

    private List<CommentResponse> thread(List<DeliverableComment> thread, CurrentMember me) {
        Set<UUID> authors = new HashSet<>();
        thread.forEach(c -> authors.add(c.getAuthorMemberId()));
        Map<UUID, People.Person> names = people.of(authors);
        Map<UUID, Integer> numbers = service.versionNumbers(thread);
        var now = clock.instant();
        return thread.stream().map(c -> CommentResponse.of(c, names, numbers, me.memberId(), now)).toList();
    }
}
