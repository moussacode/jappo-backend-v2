package sn.jappo.deliverable.api;

import jakarta.validation.constraints.Size;
import sn.jappo.cohort.app.People;
import sn.jappo.cohort.domain.DeliverableStatus;
import sn.jappo.deliverable.app.DeliverableService;
import sn.jappo.deliverable.domain.DeliverableComment;
import sn.jappo.deliverable.domain.DeliverableVersion;
import sn.jappo.file.domain.StoredFile;
import sn.jappo.program.domain.Activity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Corps des requêtes et réponses du module Livrables (docs/api.md, § 8.6). */
public final class DeliverableDtos {

    private DeliverableDtos() {
    }

    // ------------------------------------------------------------------ requêtes

    /** Contenu d'un brouillon ou d'un rendu : selon le format, un seul champ compte. */
    public record ContentRequest(UUID fileId, @Size(max = 2048) String url, @Size(max = 100_000) String text,
                                 @Size(max = 50) Map<String, @Size(max = 10_000) String> document) {
        public DeliverableService.Content content() {
            return new DeliverableService.Content(fileId, url, text, document);
        }
    }

    public record CommentRequest(@Size(max = 5000) String body, Integer versionNumber) {
    }

    public record DecisionRequest(@Size(max = 5000) String body, LocalDate correctionDueDate) {
    }

    // ------------------------------------------------------------------ réponses

    public record Person(UUID memberId, String firstName, String lastName) {
        static Person of(UUID id, Map<UUID, People.Person> names) {
            People.Person p = id == null ? null : names.get(id);
            return p == null ? null : new Person(p.memberId(), p.firstName(), p.lastName());
        }
    }

    public record Ref(UUID id, String name) {
    }

    public record FileInfo(String name, String contentType, long size) {
        static FileInfo of(StoredFile f) {
            return f == null ? null : new FileInfo(f.getOriginalName(), f.getContentType(), f.getSizeBytes());
        }
    }

    public record ActivityInfo(UUID id, String title, String description, Activity.Kind kind, boolean required,
                               Activity.DeliverableFormat format, UUID documentTemplateId, String documentTemplateName) {
    }

    public record VersionSummary(int number, Instant submittedAt, Person submittedBy, Activity.DeliverableFormat contentType,
                                 FileInfo file, String url) {
    }

    public record DraftInfo(Activity.DeliverableFormat contentType, String text, Map<String, String> document, Instant updatedAt) {
    }

    public record Rights(boolean canSubmit, boolean canEditDraft, boolean canReview, boolean canReopen, boolean canComment) {
    }

    public record DeliverableResponse(UUID enrollmentId, ActivityInfo activity, Ref project, Ref cohort, Ref step,
                                      DeliverableStatus status, LocalDate dueDate, boolean correctionDue, boolean late,
                                      List<VersionSummary> versions, DraftInfo draft, List<Person> holders, List<Person> reviewers,
                                      Rights rights) {
        public static DeliverableResponse of(DeliverableService.View v, Map<UUID, People.Person> names) {
            var c = v.context();
            var a = c.activity();
            List<VersionSummary> versions = v.versions().stream().map(x -> new VersionSummary(x.getNumber(), x.getSubmittedAt(),
                    Person.of(x.getSubmittedByMemberId(), names), x.getContentType(),
                    FileInfo.of(x.getFileId() == null ? null : v.files().get(x.getFileId())), x.getLinkUrl())).toList();
            DeliverableVersion d = v.draft();
            DraftInfo draft = d == null ? null : new DraftInfo(d.getContentType(), d.getTextBody(),
                    d.getDocumentData() == null ? null : DeliverableService.readDocument(d.getDocumentData()), d.getUpdatedAt());
            var r = v.rights();
            return new DeliverableResponse(c.enrollment().getId(),
                    new ActivityInfo(a.getId(), a.getTitle(), a.getDescription(), a.getKind(), a.isRequired(), a.getDeliverableFormat(),
                            a.getDocumentTemplateId(), v.template() == null ? null : v.template().getName()),
                    new Ref(c.project().getId(), c.project().getName()),
                    new Ref(c.cohort().getId(), c.cohort().getName()),
                    c.step() == null ? null : new Ref(c.step().getId(), c.step().getTitle()),
                    v.status(), v.dueDate(), v.correctionDue(), v.late(), versions, draft,
                    people(c.project().holderIds(), names), people(c.cohort().facilitatorIds(), names),
                    new Rights(r.canSubmit(), r.canEditDraft(), r.canReview(), r.canReopen(), r.canComment()));
        }

        private static List<Person> people(java.util.Set<UUID> ids, Map<UUID, People.Person> names) {
            return ids.stream().map(id -> Person.of(id, names)).filter(java.util.Objects::nonNull)
                    .sorted(java.util.Comparator.comparing(Person::firstName)).toList();
        }
    }

    public record VersionResponse(int number, Instant submittedAt, Person submittedBy, Activity.DeliverableFormat contentType,
                                  String text, String url, FileInfo file, UUID documentTemplateId, Map<String, String> document) {
        public static VersionResponse of(DeliverableVersion v, StoredFile file, Map<UUID, People.Person> names) {
            return new VersionResponse(v.getNumber(), v.getSubmittedAt(), Person.of(v.getSubmittedByMemberId(), names), v.getContentType(),
                    v.getTextBody(), v.getLinkUrl(), FileInfo.of(file), v.getDocumentTemplateId(),
                    v.getDocumentData() == null ? null : DeliverableService.readDocument(v.getDocumentData()));
        }
    }

    public record CommentResponse(UUID id, DeliverableComment.Kind kind, String body, Person author, Integer versionNumber,
                                  LocalDate correctionDueDate, Instant createdAt, Instant editedAt, boolean deleted,
                                  Instant editableUntil) {
        public static CommentResponse of(DeliverableComment c, Map<UUID, People.Person> names, Map<UUID, Integer> numbers,
                                         UUID me, Instant now) {
            boolean mine = c.editableBy(me, now);
            return new CommentResponse(c.getId(), c.getKind(), c.getBody(), Person.of(c.getAuthorMemberId(), names),
                    c.getVersionId() == null ? null : numbers.get(c.getVersionId()), c.getCorrectionDueDate(), c.getCreatedAt(),
                    c.getEditedAt(), c.isDeleted(), mine ? c.getCreatedAt().plus(DeliverableComment.EDIT_WINDOW) : null);
        }
    }

    public record ReviewItem(UUID enrollmentId, Ref project, UUID activityId, String activityTitle, Activity.DeliverableFormat format,
                             int versionNumber, Instant submittedAt) {
        public static ReviewItem of(DeliverableService.Review r) {
            return new ReviewItem(r.enrollment().getId(), new Ref(r.project().getId(), r.project().getName()), r.activity().getId(),
                    r.activity().getTitle(), r.activity().getDeliverableFormat(), r.version().getNumber(), r.version().getSubmittedAt());
        }
    }
}
