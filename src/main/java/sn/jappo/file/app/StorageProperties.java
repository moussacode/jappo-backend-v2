package sn.jappo.file.app;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Stockage des fichiers téléversés (app.storage.*). @param dir dossier racine, « storage » par défaut */
@ConfigurationProperties(prefix = "app.storage")
public record StorageProperties(String dir) {

    public StorageProperties {
        dir = dir == null || dir.isBlank() ? "storage" : dir;
    }
}
