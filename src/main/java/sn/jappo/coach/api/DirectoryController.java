package sn.jappo.coach.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.coach.api.DirectoryDtos.DirectoryCoachResponse;
import sn.jappo.coach.api.DirectoryDtos.DirectoryOfferResponse;
import sn.jappo.coach.app.CoachDirectoryService;
import sn.jappo.coach.app.CoachDirectoryService.Filters;
import sn.jappo.shared.web.Items;
import sn.jappo.shared.web.PageResponse;

import java.util.Objects;

/** Annuaire « Trouver un coach », sans compte (étape 45). docs/api.md, § 8.20. */
@Tag(name = "Coachs indépendants")
@RestController
public class DirectoryController {

    private final CoachDirectoryService directory;

    public DirectoryController(CoachDirectoryService directory) {
        this.directory = directory;
    }

    /** Une page de l'annuaire : de quoi remplir la grille, le reste vient avec « Voir plus ». */
    static final int PAGE_SIZE = 12;

    @Operation(summary = "Coachs publiés", description = "Public, par pages (page, size ; 12 par défaut). Filtres : q, "
            + "speciality, language, country, format (ONLINE, ONSITE), free (au moins une offre gratuite). "
            + "Ceux qu'on peut réserver et les mieux notés d'abord.")
    @GetMapping("/api/v1/public/coaches")
    public PageResponse<DirectoryCoachResponse> coaches(@RequestParam(required = false) String q,
                                                 @RequestParam(required = false) String speciality,
                                                 @RequestParam(required = false) String language,
                                                 @RequestParam(required = false) String country,
                                                 @RequestParam(required = false) String format,
                                                 @RequestParam(defaultValue = "false") boolean free,
                                                 @RequestParam(required = false) Integer page,
                                                 @RequestParam(required = false) Integer size) {
        return PageResponse.slice(directory.coaches(new Filters(q, blank(speciality), blank(language), blank(country), blank(format), free, null)),
                page, size, PAGE_SIZE, DirectoryCoachResponse::of);
    }

    @Operation(summary = "Offres publiées de tous les coachs", description = "Public, par pages. Mêmes filtres, plus "
            + "kind ; les offres avec une date à venir d'abord.")
    @GetMapping("/api/v1/public/offers")
    public PageResponse<DirectoryOfferResponse> offers(@RequestParam(required = false) String q,
                                                @RequestParam(required = false) String speciality,
                                                @RequestParam(required = false) String language,
                                                @RequestParam(required = false) String country,
                                                @RequestParam(required = false) String format,
                                                @RequestParam(required = false) String kind,
                                                @RequestParam(defaultValue = "false") boolean free,
                                                @RequestParam(required = false) Integer page,
                                                @RequestParam(required = false) Integer size) {
        return PageResponse.slice(directory.offers(new Filters(q, blank(speciality), blank(language), blank(country), blank(format), free, blank(kind))),
                page, size, PAGE_SIZE, DirectoryOfferResponse::of);
    }

    @Operation(summary = "Coachs à la une", description = "Public. Choisis par l'équipe de la plateforme, pour une "
            + "durée limitée ; le plus récent d'abord. Souvent vide.")
    @GetMapping("/api/v1/public/featured-coaches")
    public Items<DirectoryDtos.FeaturedCoachResponse> featured() {
        return new Items<>(directory.featured().stream().map(DirectoryDtos.FeaturedCoachResponse::of).toList());
    }

    @Operation(summary = "Agenda des ateliers et programmes", description = "Public, par pages (50 par défaut). Les "
            + "dates à venir, dans l'ordre ; complètes comprises (seatsLeft = 0). Mêmes filtres que les offres ; "
            + "kind : WORKSHOP ou PROGRAM.")
    @GetMapping("/api/v1/public/agenda")
    public PageResponse<DirectoryDtos.AgendaItemResponse> agenda(@RequestParam(required = false) String q,
                                                   @RequestParam(required = false) String speciality,
                                                   @RequestParam(required = false) String language,
                                                   @RequestParam(required = false) String country,
                                                   @RequestParam(required = false) String format,
                                                   @RequestParam(required = false) String kind,
                                                   @RequestParam(defaultValue = "false") boolean free,
                                                   @RequestParam(required = false) Integer page,
                                                   @RequestParam(required = false) Integer size) {
        return PageResponse.slice(directory.agenda(new Filters(q, blank(speciality), blank(language), blank(country), blank(format), free, blank(kind))),
                page, size, PageResponse.DEFAULT_SIZE, DirectoryDtos.AgendaItemResponse::of);
    }

    @Operation(summary = "Pays des coachs publiés", description = "Codes ISO, pour le filtre « Pays » de l'annuaire.")
    @GetMapping("/api/v1/public/coach-countries")
    public Items<String> countries() {
        return new Items<>(directory.coaches(new Filters(null, null, null, null, null, false, null)).stream()
                .map(c -> c.directory().coach().countryCode()).filter(Objects::nonNull).distinct().sorted().toList());
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
