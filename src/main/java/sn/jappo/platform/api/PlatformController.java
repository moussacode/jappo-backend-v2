package sn.jappo.platform.api;

import sn.jappo.coach.read.CoachReads;
import sn.jappo.coach.read.ReviewReads;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.platform.api.PlatformDtos.AccountDetail;
import sn.jappo.platform.api.PlatformDtos.HiddenRequest;
import sn.jappo.platform.api.PlatformDtos.OptionalReasonRequest;
import sn.jappo.platform.api.PlatformDtos.OrganizationDetail;
import sn.jappo.platform.api.PlatformDtos.ReasonRequest;
import sn.jappo.platform.api.PlatformDtos.RoleRequest;
import sn.jappo.platform.app.PlatformConsole;
import sn.jappo.platform.read.PlatformReads;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.security.CurrentUser;
import sn.jappo.shared.web.Items;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

/**
 * Console de la plateforme. Droits : équipe de la plateforme (SecurityConfig : support et
 * super-admin) ; les actions réservées au super-admin sont vérifiées par PlatformConsole.
 * docs/api.md, § 8.11.
 */
@Tag(name = "Console de la plateforme")
@RestController
@RequestMapping("/api/v1/admin")
public class PlatformController {

    private static final ZoneId PLATFORM_ZONE = ZoneId.of("Africa/Dakar");
    private static final int HISTORY = 20;

    private final PlatformReads reads;
    private final PlatformConsole console;
    private final CoachReads coachReads;
    private final ReviewReads reviewReads;
    private final Clock clock;

    public PlatformController(PlatformReads reads, PlatformConsole console, CoachReads coachReads, ReviewReads reviewReads, Clock clock) {
        this.reads = reads;
        this.reviewReads = reviewReads;
        this.coachReads = coachReads;
        this.console = console;
        this.clock = clock;
    }

    @Operation(summary = "Chiffres de la plateforme")
    @GetMapping("/overview")
    public PlatformReads.Overview overview() {
        LocalDate first = LocalDate.now(clock.withZone(PLATFORM_ZONE)).withDayOfMonth(1);
        Instant monthStart = first.atStartOfDay(PLATFORM_ZONE).toInstant();
        Instant nextMonthStart = first.plusMonths(1).atStartOfDay(PLATFORM_ZONE).toInstant();
        return reads.overview(clock.instant(), monthStart, nextMonthStart);
    }

    @Operation(summary = "Structures", description = "Les 200 plus récentes ; q cherche dans le nom et l'adresse.")
    @GetMapping("/organizations")
    public Items<PlatformReads.OrganizationRow> organizations(@RequestParam(required = false) String q) {
        return new Items<>(reads.organizations(q));
    }

    @Operation(summary = "Fiche d'une structure : profil, chiffres, membres, historique de la console")
    @GetMapping("/organizations/{id}")
    public OrganizationDetail organization(@PathVariable UUID id) {
        return new OrganizationDetail(reads.organization(id).orElseThrow(ApiException::notFound), reads.members(id),
                reads.audit(id, HISTORY, 0));
    }

    @Operation(summary = "Suspendre une structure (super-admin)")
    @PostMapping("/organizations/{id}/suspend")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void suspend(@PathVariable UUID id, @Valid @RequestBody ReasonRequest body) {
        console.suspendOrganization(CurrentUser.require(), id, body.reason());
    }

    @Operation(summary = "Réactiver une structure (super-admin)")
    @PostMapping("/organizations/{id}/reactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reactivate(@PathVariable UUID id, @Valid @RequestBody OptionalReasonRequest body) {
        console.reactivateOrganization(CurrentUser.require(), id, body.reason());
    }

    @Operation(summary = "Profils publics des coachs", description = "Publiés, masqués compris ; q cherche dans l'adresse, l'accroche, le nom, l'email.")
    @GetMapping("/coaches")
    public Items<CoachReads.ConsoleProfile> coaches(@RequestParam(required = false) String q) {
        return new Items<>(coachReads.consoleProfiles(q));
    }

    @Operation(summary = "Offres des coachs", description = "Publiées un jour, masquées comprises.")
    @GetMapping("/coach-offers")
    public Items<CoachReads.ConsoleOffer> coachOffers(@RequestParam(required = false) String q) {
        return new Items<>(coachReads.consoleOffers(q));
    }

    @Operation(summary = "Masquer ou rétablir un profil de coach", description = "Équipe de la plateforme ; motif au journal.")
    @PutMapping("/coaches/{id}/hidden")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void hideCoach(@PathVariable UUID id, @Valid @RequestBody HiddenRequest body) {
        console.setCoachProfileHidden(CurrentUser.require(), id, body.hidden(), body.reason());
    }

    @Operation(summary = "Mettre un coach à la une", description = "Équipe de la plateforme. until : fin de la mise à "
            + "la une (au plus 92 jours) ; null la retire. Noté au journal.")
    @PutMapping("/coaches/{id}/featured")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void featureCoach(@PathVariable UUID id, @Valid @RequestBody PlatformDtos.FeaturedRequest body) {
        console.setCoachProfileFeatured(CurrentUser.require(), id, body.until(), body.reason());
    }

    @Operation(summary = "Masquer ou rétablir une offre", description = "Équipe de la plateforme ; motif au journal.")
    @PutMapping("/coach-offers/{id}/hidden")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void hideOffer(@PathVariable UUID id, @Valid @RequestBody HiddenRequest body) {
        console.setOfferHidden(CurrentUser.require(), id, body.hidden(), body.reason());
    }

    @Operation(summary = "Avis sur les coachs", description = "Les 300 plus récents, masqués d'abord ; q cherche dans le commentaire, le coach, l'auteur.")
    @GetMapping("/coach-reviews")
    public Items<ReviewReads.ConsoleReview> coachReviews(@RequestParam(required = false) String q) {
        return new Items<>(reviewReads.console(q));
    }

    @Operation(summary = "Masquer ou rétablir un avis", description = "Équipe de la plateforme ; motif au journal.")
    @PutMapping("/coach-reviews/{id}/hidden")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void hideReview(@PathVariable UUID id, @Valid @RequestBody HiddenRequest body) {
        console.setReviewHidden(CurrentUser.require(), id, body.hidden(), body.reason());
    }

    @Operation(summary = "Comptes", description = "Les 50 plus récents ; q cherche dans le nom et l'email.")
    @GetMapping("/accounts")
    public Items<PlatformReads.AccountRow> accounts(@RequestParam(required = false) String q) {
        return new Items<>(reads.accounts(q));
    }

    @Operation(summary = "Fiche d'un compte : structures, historique de la console")
    @GetMapping("/accounts/{id}")
    public AccountDetail account(@PathVariable UUID id) {
        return new AccountDetail(reads.account(id).orElseThrow(ApiException::notFound), reads.memberships(id),
                reads.audit(id, HISTORY, 0));
    }

    @Operation(summary = "Envoyer un lien pour choisir un nouveau mot de passe")
    @PostMapping("/accounts/{id}/password-reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void passwordReset(@PathVariable UUID id) {
        console.sendPasswordReset(CurrentUser.require(), id);
    }

    @Operation(summary = "Renvoyer l'email de vérification")
    @PostMapping("/accounts/{id}/verification")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void verification(@PathVariable UUID id) {
        console.sendVerification(CurrentUser.require(), id);
    }

    @Operation(summary = "Bloquer un compte (super-admin)")
    @PostMapping("/accounts/{id}/block")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void block(@PathVariable UUID id, @Valid @RequestBody ReasonRequest body) {
        console.blockAccount(CurrentUser.require(), id, body.reason());
    }

    @Operation(summary = "Débloquer un compte (super-admin)")
    @PostMapping("/accounts/{id}/unblock")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unblock(@PathVariable UUID id, @Valid @RequestBody OptionalReasonRequest body) {
        console.unblockAccount(CurrentUser.require(), id, body.reason());
    }

    @Operation(summary = "Rôle sur la plateforme : USER, SUPPORT ou SUPER_ADMIN (super-admin)")
    @PutMapping("/accounts/{id}/platform-role")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void platformRole(@PathVariable UUID id, @Valid @RequestBody RoleRequest body) {
        console.setPlatformRole(CurrentUser.require(), id, body.role(), body.reason());
    }

    @Operation(summary = "Équipe de la plateforme")
    @GetMapping("/team")
    public Items<PlatformReads.AccountRow> team() {
        return new Items<>(reads.team());
    }

    @Operation(summary = "Journal de la console", description = "Du plus récent au plus ancien, par pages de 50.")
    @GetMapping("/audit")
    public Items<PlatformReads.AuditRow> audit(@RequestParam(defaultValue = "0") int page) {
        return new Items<>(reads.audit(null, 50, Math.max(0, page) * 50));
    }
}
