package sn.jappo.file.app;

import org.apache.tika.Tika;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import sn.jappo.file.domain.StoredFile;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentMember;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

/**
 * Téléversement (docs/api.md, § 8.7 et 9) : liste blanche de formats, type lu sur le contenu réel
 * (Tika), 25 Mo au plus, nom de stockage aléatoire. Le fichier reste privé à son auteur tant
 * qu'il n'est rattaché à rien : seul lui peut le joindre (claim).
 */
@Service
public class FileService {

    public static final long MAX_BYTES = 25L * 1024 * 1024;

    /** Types acceptés → libellé court, pour les messages. */
    private static final Map<String, String> ALLOWED = Map.ofEntries(
            Map.entry("application/pdf", "PDF"),
            Map.entry("image/png", "PNG"),
            Map.entry("image/jpeg", "JPEG"),
            Map.entry("image/webp", "WebP"),
            Map.entry("application/msword", "Word"),
            Map.entry("application/vnd.openxmlformats-officedocument.wordprocessingml.document", "Word"),
            Map.entry("application/vnd.ms-excel", "Excel"),
            Map.entry("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", "Excel"),
            Map.entry("application/vnd.ms-powerpoint", "PowerPoint"),
            Map.entry("application/vnd.openxmlformats-officedocument.presentationml.presentation", "PowerPoint"),
            Map.entry("application/vnd.oasis.opendocument.text", "OpenDocument"),
            Map.entry("application/vnd.oasis.opendocument.spreadsheet", "OpenDocument"),
            Map.entry("application/vnd.oasis.opendocument.presentation", "OpenDocument"),
            Map.entry("text/csv", "CSV"),
            Map.entry("text/plain", "Texte"),
            Map.entry("application/zip", "ZIP"));

    private static final Tika TIKA = new Tika();

    private final StoredFile.Repository files;
    private final FileStorage storage;

    public FileService(StoredFile.Repository files, FileStorage storage) {
        this.files = files;
        this.storage = storage;
    }

    /** Fichier prêt à être servi : métadonnées et contenu. */
    public record Download(StoredFile file, InputStream content) {
    }

    @Transactional
    public StoredFile upload(CurrentMember current, MultipartFile upload) {
        if (upload == null || upload.isEmpty()) throw ApiException.invalid("file", "EMPTY", "Le fichier est vide.");
        if (upload.getSize() > MAX_BYTES) throw tooLarge();
        String name = cleanName(upload.getOriginalFilename());
        Path temporary = null;
        try {
            temporary = Files.createTempFile("jappo-upload-", ".tmp");
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            long size;
            try (InputStream in = upload.getInputStream(); OutputStream out = new DigestOutputStream(Files.newOutputStream(temporary), sha)) {
                size = in.transferTo(out);
            }
            if (size == 0) throw ApiException.invalid("file", "EMPTY", "Le fichier est vide.");
            if (size > MAX_BYTES) throw tooLarge();
            String type = detect(temporary, name);
            if (!ALLOWED.containsKey(type)) {
                throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_FILE_TYPE",
                        "Ce type de fichier n'est pas accepté. Formats possibles : PDF, images, Word, Excel, PowerPoint, OpenDocument, CSV, ZIP.");
            }
            String key = current.organizationId() + "/" + UUID.randomUUID();
            storage.store(temporary, key);
            temporary = null;
            return files.save(new StoredFile(key, name, type, size, HexFormat.of().formatHex(sha.digest())));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException ignored) {
                    // Fichier temporaire : le système le nettoiera.
                }
            }
        }
    }

    /**
     * Joindre un fichier à un objet (version de livrable…) : il doit appartenir à la structure et
     * avoir été téléversé par la personne qui le joint.
     */
    @Transactional(readOnly = true)
    public StoredFile claim(CurrentMember current, UUID fileId) {
        StoredFile file = files.findById(fileId).orElseThrow(() -> ApiException.invalid("fileId", "NOT_FOUND", "Ce fichier est introuvable."));
        if (!current.userId().equals(file.getCreatedBy())) {
            throw ApiException.invalid("fileId", "NOT_FOUND", "Ce fichier est introuvable.");
        }
        return file;
    }

    @Transactional(readOnly = true)
    public StoredFile get(UUID fileId) {
        return files.findById(fileId).orElseThrow(ApiException::notFound);
    }

    public Download open(StoredFile file) {
        try {
            return new Download(file, storage.open(file.getStorageKey()));
        } catch (IOException e) {
            throw ApiException.notFound();
        }
    }

    /** Type lu sur le contenu ; le nom ne sert qu'à préciser un conteneur (ZIP → docx, texte → csv). */
    private static String detect(Path path, String name) throws IOException {
        try (InputStream in = Files.newInputStream(path)) {
            return TIKA.detect(in, name);
        }
    }

    private static ApiException tooLarge() {
        return new ApiException(HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE", "Le fichier dépasse 25 Mo.");
    }

    /** Nom d'origine sans chemin ni caractère de contrôle, 255 caractères au plus. */
    static String cleanName(String original) {
        String name = original == null ? "" : original.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).replaceAll("[\\p{Cntrl}]", "").strip();
        if (name.isEmpty()) name = "fichier";
        return name.length() > 255 ? name.substring(name.length() - 255) : name;
    }
}
