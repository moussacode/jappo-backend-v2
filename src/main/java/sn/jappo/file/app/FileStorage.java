package sn.jappo.file.app;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Stockage des contenus de fichiers sur le disque local (dossier `app.storage.dir`, hors du dépôt).
 * Seul endroit qui touche au disque : passer plus tard à un stockage objet (S3, R2…) ne changera
 * que cette classe.
 */
@Component
public class FileStorage {

    private final Path root;

    public FileStorage(@Value("${app.storage.dir:storage}") String dir) {
        this.root = Path.of(dir).toAbsolutePath().normalize();
    }

    /** Déplace un fichier temporaire sous sa clé définitive. */
    public void store(Path temporary, String key) {
        Path target = resolve(key);
        try {
            Files.createDirectories(target.getParent());
            Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public InputStream open(String key) throws IOException {
        return Files.newInputStream(resolve(key));
    }

    public void delete(String key) {
        try {
            Files.deleteIfExists(resolve(key));
        } catch (IOException ignored) {
            // Un fichier orphelin sur le disque n'est pas grave : il n'est plus référencé.
        }
    }

    /** Une clé ne sort jamais du dossier racine. */
    private Path resolve(String key) {
        Path path = root.resolve(key).normalize();
        if (!path.startsWith(root)) throw new IllegalArgumentException("Clé de stockage invalide");
        return path;
    }
}
