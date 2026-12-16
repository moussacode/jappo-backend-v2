package sn.jappo.coach.app;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.jappo.file.app.FileService;
import sn.jappo.file.domain.StoredFile;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.tenant.TenantContext;

import java.util.Set;
import java.util.UUID;

/**
 * Images de couverture des offres et des pages de coach (étape 48) : une photo déjà téléversée,
 * PNG, JPEG ou WebP, 3 Mo au plus. Servies au public dans l'espace du coach qui les porte.
 */
@Component
class CoverImages {

    static final long MAX_BYTES = 3L * 1024 * 1024;
    private static final Set<String> TYPES = Set.of("image/png", "image/jpeg", "image/webp");

    private final FileService files;
    private final TransactionTemplate readOnly;

    CoverImages(FileService files, PlatformTransactionManager transactionManager) {
        this.files = files;
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
    }

    /** Le fichier choisi par la personne connectée, vérifié. */
    StoredFile claim(CurrentMember current, UUID fileId) {
        StoredFile file = files.claim(current, fileId);
        if (!TYPES.contains(file.getContentType())) throw ApiException.invalid("fileId", "IMAGE", "error.cover.type");
        if (file.getSizeBytes() > MAX_BYTES) throw ApiException.invalid("fileId", "SIZE", "error.cover.size");
        return file;
    }

    /** Dans l'espace courant (le coach qui modifie son offre ou sa page). */
    FileService.Download open(UUID fileId) {
        if (fileId == null) throw ApiException.notFound();
        return files.open(files.get(fileId));
    }

    /** Pour le public : lu dans l'espace du coach. */
    FileService.Download openPublic(UUID organizationId, UUID fileId) {
        if (fileId == null) throw ApiException.notFound();
        return TenantContext.callAs(organizationId, () -> readOnly.execute(s -> files.open(files.get(fileId))));
    }
}
