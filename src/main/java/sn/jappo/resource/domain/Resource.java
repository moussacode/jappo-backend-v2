package sn.jappo.resource.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * Ressource de la bibliothèque de la structure : un fichier téléversé, ou un lien (docs/produit.md,
 * § 6.11). Elle se joint aux activités ; une ressource déjà jointe s'archive, elle ne se supprime pas.
 */
@Entity
@Table(name = "resource")
public class Resource extends TenantEntity {

    public enum Kind { FILE, LINK }

    @Column(nullable = false, length = 200)
    private String title;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false)
    private Kind kind;

    @Column(name = "file_id", updatable = false)
    private UUID fileId;

    @Column(length = 2048)
    private String url;

    @Column(name = "archived_at")
    private Instant archivedAt;

    protected Resource() {
    }

    public static Resource file(String title, String description, UUID fileId) {
        Resource r = new Resource();
        r.kind = Kind.FILE;
        r.fileId = fileId;
        r.describe(title, description);
        return r;
    }

    public static Resource link(String title, String description, String url) {
        Resource r = new Resource();
        r.kind = Kind.LINK;
        r.url = url;
        r.describe(title, description);
        return r;
    }

    public void describe(String title, String description) {
        this.title = title;
        this.description = description;
    }

    /** Un lien peut changer d'adresse ; un fichier se remplace par une nouvelle ressource. */
    public void moveTo(String url) {
        if (kind == Kind.LINK) this.url = url;
    }

    public void archive(Instant at) {
        this.archivedAt = at;
    }

    public void unarchive() {
        this.archivedAt = null;
    }

    public boolean isArchived() { return archivedAt != null; }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public Kind getKind() { return kind; }
    public UUID getFileId() { return fileId; }
    public String getUrl() { return url; }
    public Instant getArchivedAt() { return archivedAt; }
}
