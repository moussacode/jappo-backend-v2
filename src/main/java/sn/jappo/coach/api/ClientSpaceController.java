package sn.jappo.coach.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.coach.api.ClientSpaceDtos.BookingResponse;
import sn.jappo.coach.api.ClientSpaceDtos.ProfileRequest;
import sn.jappo.coach.api.ClientSpaceDtos.ProfileResponse;
import sn.jappo.coach.app.ClientSpaceService;
import sn.jappo.shared.web.Items;
import sn.jappo.shared.security.AuthUser;
import sn.jappo.shared.security.CurrentUser;

import java.util.UUID;

/** Mon espace d'entrepreneur : toute personne connectée, avec ou sans structure (étape 46). docs/api.md, § 8.22. */
@Tag(name = "Coachs indépendants")
@RestController
@RequestMapping("/api/v1/me")
public class ClientSpaceController {

    private final ClientSpaceService space;

    public ClientSpaceController(ClientSpaceService space) {
        this.space = space;
    }

    @Operation(summary = "Ma fiche projet", description = "Vide (onboarded = false) tant qu'elle n'a jamais été enregistrée.")
    @GetMapping("/client-profile")
    public ProfileResponse profile() {
        return ProfileResponse.of(space.profile(CurrentUser.require().id()).orElse(null));
    }

    @Operation(summary = "Enregistrer ma fiche projet", description = "Tout est facultatif ; secteur, stade et besoins sont des codes.")
    @PutMapping("/client-profile")
    public ProfileResponse save(@Valid @RequestBody ProfileRequest body) {
        return ProfileResponse.of(space.save(CurrentUser.require().id(), body.command()));
    }

    @Operation(summary = "Mes réservations", description = "Celles prises avec mon adresse email, avec ou sans compte.")
    @GetMapping("/bookings")
    public Items<BookingResponse> bookings() {
        return new Items<>(space.bookings(CurrentUser.require().email()).stream().map(BookingResponse::of).toList());
    }

    @Operation(summary = "Annuler une de mes réservations", description = "Jusqu'à 24 h avant ; 409 TOO_LATE sinon.")
    @PostMapping("/bookings/{id}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable UUID id) {
        AuthUser me = CurrentUser.require();
        space.cancel(id, me.email());
    }

    @Operation(summary = "Mes coachs favoris", description = "Leurs adresses (slugs), les plus récents d'abord.")
    @GetMapping("/favorite-coaches")
    public Items<String> favorites() {
        return new Items<>(space.favorites(CurrentUser.require().id()));
    }

    @Operation(summary = "Garder un coach en favori")
    @PutMapping("/favorite-coaches/{slug}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void addFavorite(@PathVariable String slug) {
        space.addFavorite(CurrentUser.require().id(), slug);
    }

    @Operation(summary = "Retirer un coach des favoris")
    @DeleteMapping("/favorite-coaches/{slug}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void removeFavorite(@PathVariable String slug) {
        space.removeFavorite(CurrentUser.require().id(), slug);
    }
}
