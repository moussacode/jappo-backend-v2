package sn.jappo.coach;

import org.junit.jupiter.api.Test;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Réservations des dates d'une offre, sans compte (docs/api.md, § 8.19). */
class CoachBookingFlowTest extends IntegrationTest {

    private record Setup(Account coach, String offerId, String slug, String soon, String later) {
    }

    /** Un atelier de deux places publié, avec une date dans 3 jours et une autre dans 10 heures. */
    private Setup setup() throws Exception {
        String email = uniqueEmail("coach");
        perform(post("/api/v1/auth/signup"), null, """
                {"firstName":"Awa","lastName":"Ndiaye","email":"%s","password":"%s","kind":"COACH"}
                """.formatted(email, PASSWORD), 202);
        perform(post("/api/v1/auth/email/verify"), null,
                "{\"token\":\"" + mailer.lastToken(email, "/verifier-email?token=") + "\"}", 200);
        Account account = login(email, PASSWORD);
        String orgId = json(perform(get("/api/v1/me"), account.accessToken(), null, 200))
                .get("memberships").get(0).get("organizationId").asString();
        Account coach = new Account(email, account.accessToken(), account.refreshCookie(), UUID.fromString(orgId), null);
        JsonNode created = json(perform(post(org(coach, "/offers")), coach.accessToken(), """
                {"kind":"WORKSHOP","title":"Atelier pitch","online":true,"durationMinutes":120,"currency":"XOF","capacity":2}
                """, 201));
        String id = created.get("id").asString();
        Instant in3days = clock.instant().plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
        Instant in10hours = clock.instant().plus(10, ChronoUnit.HOURS).truncatedTo(ChronoUnit.HOURS);
        JsonNode slots = json(perform(post(org(coach, "/offers/" + id + "/slots")), coach.accessToken(),
                "{\"startsAt\":[\"" + in3days + "\",\"" + in10hours + "\"]}", 200)).get("slots");
        perform(put(org(coach, "/offers/" + id + "/status")), coach.accessToken(), "{\"status\":\"PUBLISHED\"}", 200);
        return new Setup(coach, id, created.get("slug").asString(),
                slots.get(0).get("id").asString(), slots.get(1).get("id").asString());
    }

    private final java.util.Map<String, Account> accounts = new java.util.HashMap<>();

    /** Réserve avec le compte de cette adresse, créé dans la réservation la première fois (étape 52). */
    private JsonNode book(Setup s, String slotId, String email, String key, int status) throws Exception {
        Account account = accounts.get(email);
        if (account == null) {
            account = quickAccount(email);
            accounts.put(email, account);
        }
        return json(perform(post("/api/v1/offers/" + s.slug() + "/bookings"), account.accessToken(), """
                {"slotId":"%s","name":"Fatou Sow","phone":"+221 77 123 45 67","idempotencyKey":"%s"}
                """.formatted(slotId, key), status));
    }

    private int seatsLeft(Setup s, String slotId) throws Exception {
        for (JsonNode slot : json(perform(get("/api/v1/public/offers/" + s.slug()), null, null, 200)).get("slots")) {
            if (slot.get("id").asString().equals(slotId)) return slot.get("seatsLeft").asInt();
        }
        throw new AssertionError("créneau absent");
    }

    @Test
    void reserver_avec_son_compte_puis_annuler_par_le_lien() throws Exception {
        Setup s = setup();
        String alice = uniqueEmail("alice");
        String key = UUID.randomUUID().toString();

        JsonNode booked = book(s, s.later(), alice, key, 201);
        assertThat(booked.get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(booked.get("cancelToken").asString()).isNotBlank();
        assertThat(booked.get("coachName").asString()).isEqualTo("Awa Ndiaye");
        String token = mailer.lastToken(alice, "/reservation/");
        assertThat(mailer.to(s.coach().email()).getLast().subject()).contains("Atelier pitch");

        // Double envoi du même formulaire : la même réservation, sans nouveau secret ni place prise
        JsonNode replay = book(s, s.later(), alice, key, 201);
        assertThat(replay.get("id").asString()).isEqualTo(booked.get("id").asString());
        assertThat(replay.get("cancelToken").isNull()).isTrue();
        assertThat(seatsLeft(s, s.later())).isEqualTo(1);

        // Même adresse, même date : refusé ; deuxième personne : la dernière place ; troisième : complet
        assertThat(book(s, s.later(), alice, UUID.randomUUID().toString(), 409).get("code").asString()).isEqualTo("ALREADY_BOOKED");
        book(s, s.later(), uniqueEmail("bob"), UUID.randomUUID().toString(), 201);
        assertThat(book(s, s.later(), uniqueEmail("carol"), UUID.randomUUID().toString(), 409).get("code").asString())
                .isEqualTo("SLOT_FULL");
        assertThat(seatsLeft(s, s.later())).isZero();

        // Annuler par le lien : la place se libère, le coach est prévenu
        JsonNode info = json(perform(get("/api/v1/public/bookings/" + token), null, null, 200));
        assertThat(info.get("cancellable").asBoolean()).isTrue();
        int coachMails = mailer.to(s.coach().email()).size();
        JsonNode cancelled = json(perform(post("/api/v1/public/bookings/cancel"), null, "{\"token\":\"" + token + "\"}", 200));
        assertThat(cancelled.get("status").asString()).isEqualTo("CANCELLED");
        assertThat(cancelled.get("cancelledBy").asString()).isEqualTo("BOOKER");
        assertThat(seatsLeft(s, s.later())).isEqualTo(1);
        assertThat(mailer.to(s.coach().email())).hasSize(coachMails + 1);
        perform(get("/api/v1/public/bookings/not-a-token"), null, null, 404);

        // Le coach voit les réservations, annulées comprises
        JsonNode list = json(perform(get(org(s.coach(), "/offers/" + s.offerId() + "/bookings")), s.coach().accessToken(), null, 200));
        assertThat(list.get("items")).hasSize(2);
    }

    @Test
    void trop_tard_pour_annuler_moins_de_24_heures_avant() throws Exception {
        Setup s = setup();
        String dave = uniqueEmail("dave");
        book(s, s.soon(), dave, UUID.randomUUID().toString(), 201);
        String token = mailer.lastToken(dave, "/reservation/");
        assertThat(json(perform(get("/api/v1/public/bookings/" + token), null, null, 200)).get("cancellable").asBoolean()).isFalse();
        assertThat(json(perform(post("/api/v1/public/bookings/cancel"), null, "{\"token\":\"" + token + "\"}", 409))
                .get("code").asString()).isEqualTo("TOO_LATE");
    }

    @Test
    void le_coach_annule_une_date_et_les_inscrits_sont_prevenus() throws Exception {
        Setup s = setup();
        String eva = uniqueEmail("eva");
        String fode = uniqueEmail("fode");
        book(s, s.later(), eva, UUID.randomUUID().toString(), 201);
        JsonNode second = book(s, s.later(), fode, UUID.randomUUID().toString(), 201);

        // Le coach retire une réservation : la personne est prévenue, la place se libère
        perform(delete(org(s.coach(), "/offers/" + s.offerId() + "/bookings/" + second.get("id").asString())),
                s.coach().accessToken(), null, 200);
        assertThat(mailer.to(fode).getLast().subject()).startsWith("Annulé");
        assertThat(seatsLeft(s, s.later())).isEqualTo(1);

        // Le créneau a des réservations : il est annulé, pas supprimé ; Eva est prévenue
        JsonNode offer = json(perform(delete(org(s.coach(), "/offers/" + s.offerId() + "/slots/" + s.later())),
                s.coach().accessToken(), null, 200));
        boolean cancelled = false;
        for (JsonNode slot : offer.get("slots")) if (slot.get("id").asString().equals(s.later())) cancelled = slot.get("cancelled").asBoolean();
        assertThat(cancelled).isTrue();
        assertThat(mailer.to(eva).getLast().subject()).startsWith("Annulé");
        assertThat(mailer.to(eva).getLast().body()).contains("/o/" + s.slug());
        assertThat(book(s, s.later(), uniqueEmail("gus"), UUID.randomUUID().toString(), 409).get("code").asString())
                .isEqualTo("SLOT_UNAVAILABLE");
        JsonNode list = json(perform(get(org(s.coach(), "/offers/" + s.offerId() + "/bookings")), s.coach().accessToken(), null, 200));
        for (JsonNode b : list.get("items")) assertThat(b.get("cancelledBy").asString()).isEqualTo("COACH");
    }
}
