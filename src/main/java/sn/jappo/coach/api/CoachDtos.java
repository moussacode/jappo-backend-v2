package sn.jappo.coach.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import sn.jappo.coach.app.CoachProfileService.Draft;
import sn.jappo.coach.domain.CoachProfile;
import sn.jappo.coach.read.CoachReads.PublicCoach;

import java.time.Instant;
import java.util.List;

/** Échanges du profil public d'un coach (docs/api.md, § 8.17). */
public final class CoachDtos {

    private CoachDtos() {
    }

    public record CoachProfileRequest(
            @NotBlank @Size(max = 60) String slug,
            @Size(max = 160) String headline,
            @Size(max = 3000) String bio,
            @Size(max = 100) String city,
            @Pattern(regexp = "^$|^[A-Za-z]{2}$", message = "{validation.country}") String countryCode,
            @NotNull @Size(max = 20) List<@NotBlank @Size(max = 30) String> specialities,
            @NotNull @Size(max = 10) List<@NotBlank @Size(max = 5) String> languages,
            boolean online,
            boolean onsite,
            @Size(max = 30) String whatsapp,
            @Size(max = 255) @Pattern(regexp = "^$|^https?://.*", message = "{validation.url}") String linkedinUrl,
            boolean published) {
    }

    public record CoachProfileResponse(boolean saved, String slug, String headline, String bio, String city,
                                       String countryCode, List<String> specialities, List<String> languages,
                                       boolean online, boolean onsite, String whatsapp, String linkedinUrl,
                                       boolean published, Instant publishedAt, boolean hidden, boolean hasPhoto,
                                       List<String> specialityOptions, List<String> languageOptions, String coverKey) {
        public static CoachProfileResponse of(Draft d) {
            CoachProfile p = d.profile();
            return new CoachProfileResponse(d.saved(), p.getSlug(), p.getHeadline(), p.getBio(), p.getCity(),
                    p.getCountryCode(), p.getSpecialities(), p.getLanguages(), p.isOnline(), p.isOnsite(),
                    p.getWhatsapp(), p.getLinkedinUrl(), p.isPublished(), p.getPublishedAt(), p.getHiddenAt() != null,
                    d.space().getLogoFileId() != null,
                    java.util.Arrays.stream(CoachProfile.Speciality.values()).map(Enum::name).toList(),
                    CoachProfile.LANGUAGES, OfferDtos.keyOf(p.getCoverFileId()));
        }
    }

    public record PublicCoachResponse(String slug, String firstName, String lastName, String activityName,
                                      String headline, String bio, String city, String countryCode,
                                      List<String> specialities, List<String> languages, boolean online,
                                      boolean onsite, String linkedinUrl, boolean hasPhoto,
                                      List<OfferDtos.PublicOfferResponse> offers, String coverKey,
                                      DirectoryDtos.CoachProofResponse proof) {
        public static PublicCoachResponse of(PublicCoach c, List<OfferDtos.PublicOfferResponse> offers,
                                             sn.jappo.coach.read.CoachReads.CoachProof proof) {
            return new PublicCoachResponse(c.slug(), c.firstName(), c.lastName(), c.activityName(), c.headline(),
                    c.bio(), c.city(), c.countryCode(), c.specialities(), c.languages(), c.online(), c.onsite(),
                    c.linkedinUrl(), c.photoFileId() != null, offers, OfferDtos.keyOf(c.coverFileId()),
                    DirectoryDtos.CoachProofResponse.of(proof));
        }
    }
}
