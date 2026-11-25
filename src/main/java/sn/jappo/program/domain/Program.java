package sn.jappo.program.domain;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Entity;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Programme : le modèle d'accompagnement sur lequel on lance des cohortes (docs/produit.md, § 6.1).
 * Les coachs éditeurs sont une collection simple (table program_editor, sans identifiant propre).
 */
@Entity
@Table(name = "program")
public class Program extends TenantEntity {

    /** Coach éditeur. La colonne organization_id est recopiée de celle du programme (clé étrangère composée). */
    @Embeddable
    public record Editor(@Column(name = "member_id", nullable = false) UUID memberId,
                         @Column(name = "organization_id", nullable = false) UUID organizationId) {
    }

    @Column(nullable = false, length = 150)
    private String title;

    @Column(columnDefinition = "text")
    private String description;

    @Column(name = "next_program_id")
    private UUID nextProgramId;

    @Column(name = "archived_at")
    private Instant archivedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Version
    @Column(nullable = false)
    private int version;

    @ElementCollection
    @CollectionTable(name = "program_editor", joinColumns = @JoinColumn(name = "program_id"))
    private Set<Editor> editors = new HashSet<>();

    protected Program() {
    }

    public Program(String title, String description) {
        this.title = title;
        this.description = description;
    }

    public void update(String title, String description, UUID nextProgramId) {
        this.title = title;
        this.description = description;
        this.nextProgramId = nextProgramId;
    }

    /** `organizationId` : celle de la structure active (le programme peut ne pas être encore enregistré). */
    public void replaceEditors(Set<UUID> memberIds, UUID organizationId) {
        editors.clear();
        memberIds.forEach(id -> editors.add(new Editor(id, organizationId)));
    }

    public boolean isEditor(UUID memberId) {
        return editors.stream().anyMatch(e -> e.memberId().equals(memberId));
    }

    public Set<UUID> editorIds() {
        return editors.stream().map(Editor::memberId).collect(Collectors.toUnmodifiableSet());
    }

    public void archive(Instant at) { this.archivedAt = at; }
    public void unarchive() { this.archivedAt = null; }
    public void delete(Instant at) { this.deletedAt = at; }
    public void restore() { this.deletedAt = null; }
    public boolean isDeleted() { return deletedAt != null; }
    public boolean isArchived() { return archivedAt != null; }

    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public UUID getNextProgramId() { return nextProgramId; }
    public Instant getArchivedAt() { return archivedAt; }
    public Instant getDeletedAt() { return deletedAt; }
    public int getVersion() { return version; }
}
