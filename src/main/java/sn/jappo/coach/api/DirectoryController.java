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

/** Annuaire « Trouver un coach », sans compte (étape 45). docs/api.md, § 8.20. */
@Tag(name = "Coachs indépendants")
@RestController
public class DirectoryController {

    private final CoachDirectoryService directory;

    public DirectoryController(CoachDirectoryService directory) {
        this.directory = directory;
    }

    @Operation(summary = "Coachs publiés", description = "Public. Filtres : q, speciality, language, country, "
            + "format (ONLINE, ONSITE), free (au moins une offre gratuite).")
    @GetMapping("/api/v1/public/coaches")
    public Items<DirectoryCoachResponse> coaches(@RequestParam(required = false) String q,
                                                 @RequestParam(required = false) String speciality,
                                                 @RequestParam(required = false) String language,
                                                 @RequestParam(required = false) String country,
                                                 @RequestParam(required = false) String format,
                                                 @RequestParam(defaultValue = "false") boolean free) {
        return new Items<>(directory.coaches(new Filters(q, blank(speciality), blank(language), blank(country), blank(format), free, null))
                .stream().map(DirectoryCoachResponse::of).toList());
    }

    @Operation(summary = "Offres publiées de tous les coachs", description = "Public. Mêmes filtres, plus kind ; "
            + "les offres avec une date à venir d'abord.")
    @GetMapping("/api/v1/public/offers")
    public Items<DirectoryOfferResponse> offers(@RequestParam(required = false) String q,
                                                @RequestParam(required = false) String speciality,
                                                @RequestParam(required = false) String language,
                                                @RequestParam(required = false) String country,
                                                @RequestParam(required = false) String format,
                                                @RequestParam(required = false) String kind,
                                                @RequestParam(defaultValue = "false") boolean free) {
        return new Items<>(directory.offers(new Filters(q, blank(speciality), blank(language), blank(country), blank(format), free, blank(kind)))
                .stream().map(DirectoryOfferResponse::of).toList());
    }

    private static String blank(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }
}
