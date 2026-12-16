package sn.jappo.coach.api;

import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import sn.jappo.file.app.FileService;

import java.time.Duration;

/** Réponse d'une image (photo, couverture) : types d'image sûrs uniquement, rien d'exécutable. */
final class Images {

    private Images() {
    }

    /** Public : l'adresse porte la version (?v=), le navigateur peut la garder un jour. */
    static ResponseEntity<InputStreamResource> publicImage(FileService.Download d) {
        return build(d, CacheControl.maxAge(Duration.ofDays(1)).cachePublic());
    }

    /** Dans l'espace du coach : toujours la dernière. */
    static ResponseEntity<InputStreamResource> privateImage(FileService.Download d) {
        return build(d, CacheControl.noCache().cachePrivate());
    }

    private static ResponseEntity<InputStreamResource> build(FileService.Download d, CacheControl cache) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(d.file().getContentType()))
                .contentLength(d.file().getSizeBytes())
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .cacheControl(cache)
                .body(new InputStreamResource(d.content()));
    }
}
