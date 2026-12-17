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
import sn.jappo.coach.api.ClientSpaceDtos.ReviewRequest;
import sn.jappo.coach.api.ClientSpaceDtos.ReviewResponse;
import sn.jappo.coach.api.ClientSpaceDtos.SuggestionResponse;
import sn.jappo.coach.app.ClientSpaceService;
import sn.jappo.coach.app.CoachReviewService;
import sn.jappo.coach.domain.CoachReview;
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
    private final CoachReviewService reviews;

    public ClientSpaceController(ClientSpaceService space, CoachReviewService reviews) {
        this.space = space;
        this.reviews = reviews;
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

    @Operation(summary = "Mes réservations", description = "Celles prises avec mon compte ; une fois mon adresse vérifiée, "
            + "aussi celles prises avec elle avant d'avoir un compte.")
    @GetMapping("/bookings")
    public Items<BookingResponse> bookings() {
        AuthUser me = CurrentUser.require();
        return new Items<>(space.bookings(me.id(), me.email()).stream().map(BookingResponse::of).toList());
    }

    @Operation(summary = "Annuler une de mes réservations", description = "Jusqu'à 24 h avant ; 409 TOO_LATE sinon.")
    @PostMapping("/bookings/{id}/cancel")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable UUID id) {
        AuthUser me = CurrentUser.require();
        space.cancel(id, me.id(), me.email());
    }

    @Operation(summary = "Noter une séance passée", description = "Une fois par réservation, après la séance. "
            + "409 TOO_EARLY, ALREADY_REVIEWED ou NOT_REVIEWABLE (annulée) ; 404 si la réservation n'est pas à mon adresse.")
    @PostMapping("/bookings/{id}/review")
    @ResponseStatus(HttpStatus.CREATED)
    public ReviewResponse review(@PathVariable UUID id, @Valid @RequestBody ReviewRequest body) {
        AuthUser me = CurrentUser.require();
        CoachReview review = reviews.review(me.id(), me.email(), id, body.rating(), body.comment());
        return new ReviewResponse(review.getId(), review.getRating());
    }

    @Operation(summary = "Coachs proposés", description = "Six coachs choisis selon ma fiche projet (besoins, secteur), "
            + "avec la raison : NEED, SECTOR, TOP_RATED ou null.")
    @GetMapping("/suggested-coaches")
    public Items<SuggestionResponse> suggestions() {
        return new Items<>(space.suggestions(CurrentUser.require().id()).stream().map(SuggestionResponse::of).toList());
    }

    @Operation(summary = "Mes coachs favoris", description = "Leurs adresses (slugs), les plus récents d'abord.")
    @GetMapping("/favorite-coaches")
    public Items<String> favorites() {
        return new Items<>(space.favorites(CurrentUser.require().id()));
    }

    @Operation(summary = "Les cartes de mes coachs favoris", description = "Comme dans l'annuaire, dans l'ordre des favoris.")
    @GetMapping("/favorite-coaches/cards")
    public Items<DirectoryDtos.DirectoryCoachResponse> favoriteCards() {
        return new Items<>(space.favoriteCards(CurrentUser.require().id()).stream().map(DirectoryDtos.DirectoryCoachResponse::of).toList());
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
