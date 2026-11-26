package sn.jappo.file.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.springframework.data.jpa.repository.JpaRepository;
import sn.jappo.shared.domain.TenantEntity;

import java.util.UUID;

/**
 * Fichier téléversé (docs/modele-donnees.md, stored_file). Le nom de stockage est aléatoire ; le
 * type est celui détecté sur le contenu réel, pas celui annoncé par le navigateur. Un fichier ne se
 * télécharge que par l'objet qui le contient (version de livrable, ressource, logo).
 */
@Entity
@Table(name = "stored_file")
public class StoredFile extends TenantEntity {

    @Column(name = "storage_key", nullable = false, updatable = false)
    private String storageKey;

    @Column(name = "original_name", nullable = false, updatable = false)
    private String originalName;

    @Column(name = "content_type", nullable = false, updatable = false, length = 127)
    private String contentType;

    @Column(name = "size_bytes", nullable = false, updatable = false)
    private long sizeBytes;

    @Column(name = "sha256", nullable = false, updatable = false, length = 64, columnDefinition = "char(64)")
    private String sha256;

    protected StoredFile() {
    }

    public StoredFile(String storageKey, String originalName, String contentType, long sizeBytes, String sha256) {
        this.storageKey = storageKey;
        this.originalName = originalName;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.sha256 = sha256;
    }

    public String getStorageKey() { return storageKey; }
    public String getOriginalName() { return originalName; }
    public String getContentType() { return contentType; }
    public long getSizeBytes() { return sizeBytes; }
    public String getSha256() { return sha256; }

    public interface Repository extends JpaRepository<StoredFile, UUID> {
    }
}
