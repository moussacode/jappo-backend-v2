package sn.jappo.auth.api;

import org.springframework.core.io.InputStreamResource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import sn.jappo.auth.app.AccountPhotoService.Photo;

import java.util.Optional;

/**
 * Photo de profil servie telle quelle (types d'image sûrs uniquement, jamais interprétée), ou
 * 204 si la personne n'en a pas : l'interface affiche alors ses initiales, sans erreur.
 * L'ETag (date de la photo) permet au navigateur de la garder tant qu'elle ne change pas.
 */
public final class PhotoResponses {

    private PhotoResponses() {
    }

    public static ResponseEntity<InputStreamResource> of(Optional<Photo> photo) {
        if (photo.isEmpty()) return ResponseEntity.noContent().build();
        Photo p = photo.get();
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(p.contentType()))
                .eTag("\"" + p.updatedAt().toEpochMilli() + "\"")
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; sandbox")
                .cacheControl(CacheControl.noCache().cachePrivate())
                .body(new InputStreamResource(p.content()));
    }
}
