package sn.jappo.auth.app;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import sn.jappo.auth.domain.AuthRepositories.UserAccountRepository;
import sn.jappo.auth.domain.UserAccount;
import sn.jappo.file.app.FileStorage;
import sn.jappo.shared.error.ApiException;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

/**
 * Photo de profil d'une personne, la même dans toutes ses structures. Le navigateur l'envoie déjà
 * recadrée et réduite ; on n'accepte que PNG, JPEG ou WebP (type lu sur le contenu, pas sur le
 * nom), 1 Mo au plus. Elle se lit par « Mon compte » ou, dans une structure, par ses membres.
 */
@Service
public class AccountPhotoService {

    public static final long MAX_BYTES = 1024L * 1024;

    /** Photo prête à être servie. */
    public record Photo(String contentType, InputStream content, Instant updatedAt) {
    }

    private final UserAccountRepository users;
    private final FileStorage storage;
    private final Clock clock;

    public AccountPhotoService(UserAccountRepository users, FileStorage storage, Clock clock) {
        this.users = users;
        this.storage = storage;
        this.clock = clock;
    }

    @Transactional
    public UserAccount set(UUID userId, MultipartFile upload) {
        if (upload == null || upload.isEmpty()) throw ApiException.invalid("file", "EMPTY", "error.file.empty");
        if (upload.getSize() > MAX_BYTES) throw tooLarge();
        UserAccount user = users.findById(userId).orElseThrow(ApiException::notFound);
        Path temporary = null;
        try {
            temporary = Files.createTempFile("jappo-photo-", ".tmp");
            try (InputStream in = upload.getInputStream()) {
                Files.copy(in, temporary, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            long size = Files.size(temporary);
            if (size == 0) throw ApiException.invalid("file", "EMPTY", "error.file.empty");
            if (size > MAX_BYTES) throw tooLarge();
            String type = detect(temporary);
            if (type == null) throw ApiException.invalid("file", "IMAGE", "error.account.photoType");
            String key = "photos/" + userId + "/" + UUID.randomUUID();
            storage.store(temporary, key);
            temporary = null;
            String previous = user.setPhoto(key, type, clock.instant());
            if (previous != null) storage.delete(previous);
            return user;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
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

    @Transactional
    public UserAccount remove(UUID userId) {
        UserAccount user = users.findById(userId).orElseThrow(ApiException::notFound);
        String previous = user.clearPhoto();
        if (previous != null) storage.delete(previous);
        return user;
    }

    /** La photo de cette personne, ou rien si elle n'en a pas. */
    @Transactional(readOnly = true)
    public Optional<Photo> open(UUID userId) {
        UserAccount user = users.findById(userId).orElse(null);
        if (user == null || user.getPhotoKey() == null) return Optional.empty();
        try {
            return Optional.of(new Photo(user.getPhotoType(), storage.open(user.getPhotoKey()), user.getPhotoUpdatedAt()));
        } catch (IOException e) {
            return Optional.empty();
        }
    }

    /** PNG, JPEG ou WebP d'après les premiers octets ; null sinon. */
    static String detect(Path file) throws IOException {
        byte[] head = new byte[12];
        int read;
        try (InputStream in = Files.newInputStream(file)) {
            read = in.readNBytes(head, 0, head.length);
        }
        if (read >= 8 && Arrays.equals(Arrays.copyOf(head, 8), new byte[] {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'})) return "image/png";
        if (read >= 3 && (head[0] & 0xFF) == 0xFF && (head[1] & 0xFF) == 0xD8 && (head[2] & 0xFF) == 0xFF) return "image/jpeg";
        if (read >= 12 && head[0] == 'R' && head[1] == 'I' && head[2] == 'F' && head[3] == 'F'
                && head[8] == 'W' && head[9] == 'E' && head[10] == 'B' && head[11] == 'P') return "image/webp";
        return null;
    }

    private static ApiException tooLarge() {
        return new ApiException(HttpStatus.PAYLOAD_TOO_LARGE, "FILE_TOO_LARGE", "error.account.photoSize");
    }
}
