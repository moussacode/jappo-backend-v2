package sn.jappo.coach;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import sn.jappo.coach.payment.PaymentJobs;
import sn.jappo.support.IntegrationTest;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Réserver avec un compte créé dans la réservation, puis payer (étape 52, docs/api.md § 8.25). */
class BookingPaymentFlowTest extends IntegrationTest {

    @Autowired
    PaymentJobs jobs;

    @Autowired
    JdbcTemplate jdbc;

    private record Setup(Account coach, String offerId, String slug, String first, String second, String third) {
    }

    /** Un atelier payant de deux places à 15 000 FCFA, avec trois dates dans 3, 4 et 5 jours. */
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
                {"kind":"WORKSHOP","title":"Atelier trésorerie","online":true,"durationMinutes":120,"priceAmount":15000,
                 "currency":"XOF","capacity":2}
                """, 201));
        String id = created.get("id").asString();
        Instant day = clock.instant().plus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.HOURS);
        JsonNode slots = json(perform(post(org(coach, "/offers/" + id + "/slots")), coach.accessToken(),
                "{\"startsAt\":[\"" + day + "\",\"" + day.plus(1, ChronoUnit.DAYS) + "\",\"" + day.plus(2, ChronoUnit.DAYS) + "\"]}",
                200)).get("slots");
        perform(put(org(coach, "/offers/" + id + "/status")), coach.accessToken(), "{\"status\":\"PUBLISHED\"}", 200);
        return new Setup(coach, id, created.get("slug").asString(), slots.get(0).get("id").asString(),
                slots.get(1).get("id").asString(), slots.get(2).get("id").asString());
    }

    private JsonNode book(Setup s, Account who, String slotId, int status) throws Exception {
        return json(perform(post("/api/v1/offers/" + s.slug() + "/bookings"), who.accessToken(), """
                {"slotId":"%s","name":"Fatou Sow","phone":"+221 77 123 45 67","idempotencyKey":"%s"}
                """.formatted(slotId, UUID.randomUUID()), status));
    }

    private JsonNode pay(Account who, JsonNode booking, String phone, int status) throws Exception {
        return json(perform(post("/api/v1/me/bookings/" + booking.get("id").asString() + "/payments"), who.accessToken(), """
                {"method":"MOBILE_MONEY","phone":%s,"idempotencyKey":"%s"}
                """.formatted(phone == null ? "null" : "\"" + phone + "\"", UUID.randomUUID()), status));
    }

    private JsonNode payment(Account who, JsonNode payment) throws Exception {
        return json(perform(get("/api/v1/me/payments/" + payment.get("id").asString()), who.accessToken(), null, 200));
    }

    /** Le téléphone « valide » : le prestataire factice répond quelques secondes après. */
    private void phoneConfirms() {
        clock.advance(Duration.ofSeconds(5));
        jobs.settleFakePayments();
    }

    private int seatsLeft(Setup s, String slotId) throws Exception {
        for (JsonNode slot : json(perform(get("/api/v1/public/offers/" + s.slug()), null, null, 200)).get("slots")) {
            if (slot.get("id").asString().equals(slotId)) return slot.get("seatsLeft").asInt();
        }
        throw new AssertionError("créneau absent");
    }

    @Test
    void compte_cree_dans_la_reservation_puis_paiement_reussi() throws Exception {
        Setup s = setup();
        String email = uniqueEmail("fatou");

        // Le compte se crée dans la réservation : session ouverte tout de suite, lien de vérification envoyé
        Account fatou = quickAccount(email);
        assertThat(mailer.lastToken(email, "/verifier-email?token=")).isNotBlank();
        assertThat(json(perform(get("/api/v1/me"), fatou.accessToken(), null, 200)).get("emailVerified").asBoolean()).isFalse();
        assertThat(json(perform(post("/api/v1/auth/quick-signup"), null, """
                {"firstName":"Autre","lastName":"Personne","email":"%s","password":"%s"}
                """.formatted(email, PASSWORD), 409)).get("code").asString()).isEqualTo("ACCOUNT_EXISTS");

        // Payante : la place est gardée 10 minutes, rien n'est encore envoyé
        int mails = mailer.to(email).size();
        JsonNode booked = book(s, fatou, s.first(), 201);
        assertThat(booked.get("status").asString()).isEqualTo("PENDING_PAYMENT");
        assertThat(booked.get("email").asString()).isEqualTo(email);
        assertThat(booked.get("amount").asInt()).isEqualTo(15000);
        assertThat(booked.get("cancelToken").isNull()).isTrue();
        assertThat(Instant.parse(booked.get("holdUntil").asString())).isEqualTo(clock.instant().plus(Duration.ofMinutes(10)));
        assertThat(seatsLeft(s, s.first())).isEqualTo(1);
        assertThat(mailer.to(email)).hasSize(mails);
        // Revenir sur la même date reprend la même réservation, sans prendre une autre place
        assertThat(book(s, fatou, s.first(), 201).get("id").asString()).isEqualTo(booked.get("id").asString());
        assertThat(seatsLeft(s, s.first())).isEqualTo(1);
        // Le coach ne voit pas encore ce paiement en cours
        assertThat(json(perform(get(org(s.coach(), "/offers/" + s.offerId() + "/bookings")), s.coach().accessToken(), null, 200))
                .get("items")).isEmpty();

        // Mobile money sans numéro : refusé ; avec : en attente de validation sur le téléphone
        assertThat(pay(fatou, booked, null, 422).get("code").asString()).isEqualTo("VALIDATION_FAILED");
        JsonNode started = pay(fatou, booked, "+221 77 123 45 67", 201);
        assertThat(started.get("status").asString()).isEqualTo("PENDING");
        assertThat(started.get("amount").asInt()).isEqualTo(15000);
        // Un second clic ne déclenche pas une seconde demande sur le téléphone
        assertThat(pay(fatou, booked, "+221 77 123 45 67", 201).get("id").asString()).isEqualTo(started.get("id").asString());
        // Une autre personne ne voit pas ce paiement
        Account other = quickAccount(uniqueEmail("omar"));
        perform(get("/api/v1/me/payments/" + started.get("id").asString()), other.accessToken(), null, 404);
        perform(post("/api/v1/me/bookings/" + booked.get("id").asString() + "/payments"), other.accessToken(),
                "{\"method\":\"CARD\",\"idempotencyKey\":\"" + UUID.randomUUID() + "\"}", 404);

        phoneConfirms();
        JsonNode done = payment(fatou, started);
        assertThat(done.get("status").asString()).isEqualTo("SUCCEEDED");
        assertThat(done.get("bookingStatus").asString()).isEqualTo("CONFIRMED");
        // Une confirmation reçue deux fois ne compte qu'une fois
        int afterPaid = mailer.to(email).size();
        jobs.settleFakePayments();
        assertThat(mailer.to(email)).hasSize(afterPaid);

        // L'email de confirmation porte le reçu et le lien d'annulation ; le coach est prévenu
        var confirmation = mailer.to(email).getLast();
        assertThat(confirmation.body()).contains("15").contains("FCFA").contains("fake_").contains("/reservation/");
        // Adresse pas encore vérifiée : le billet porte aussi le lien pour la vérifier
        assertThat(confirmation.body()).contains("/verifier-email?token=");
        assertThat(mailer.to(s.coach().email()).getLast().subject()).contains("Atelier trésorerie");
        JsonNode mine = json(perform(get("/api/v1/me/bookings"), fatou.accessToken(), null, 200)).get("items").get(0);
        assertThat(mine.get("status").asString()).isEqualTo("CONFIRMED");
        assertThat(mine.get("paidAt").isNull()).isFalse();
        assertThat(mine.get("amount").asInt()).isEqualTo(15000);
        assertThat(pay(fatou, booked, "+221 77 123 45 67", 409).get("code").asString()).isEqualTo("ALREADY_PAID");
        assertThat(json(perform(get(org(s.coach(), "/offers/" + s.offerId() + "/bookings")), s.coach().accessToken(), null, 200))
                .get("items")).hasSize(1);

        // Le coach retire la réservation payée : le paiement est marqué à rembourser (étape 54)
        perform(delete(org(s.coach(), "/offers/" + s.offerId() + "/bookings/" + booked.get("id").asString())),
                s.coach().accessToken(), null, 200);
        assertThat(jdbc.queryForObject("SELECT refund_due FROM booking_payment WHERE id = UUID_TO_BIN(?)", Boolean.class,
                started.get("id").asString())).isTrue();
    }

    @Test
    void paiement_refuse_puis_reessaye() throws Exception {
        Setup s = setup();
        Account awa = quickAccount(uniqueEmail("awa"));
        JsonNode booked = book(s, awa, s.second(), 201);

        JsonNode refused = pay(awa, booked, "+221 77 000 0000", 201);
        phoneConfirms();
        JsonNode result = payment(awa, refused);
        assertThat(result.get("status").asString()).isEqualTo("FAILED");
        assertThat(result.get("failureCode").asString()).isEqualTo("DECLINED");
        assertThat(result.get("bookingStatus").asString()).isEqualTo("PENDING_PAYMENT");

        JsonNode retry = pay(awa, booked, "+221 77 555 66 77", 201);
        assertThat(retry.get("id").asString()).isNotEqualTo(refused.get("id").asString());
        phoneConfirms();
        assertThat(payment(awa, retry).get("bookingStatus").asString()).isEqualTo("CONFIRMED");
    }

    @Test
    void place_rendue_quand_le_delai_passe_et_paiement_arrive_en_retard() throws Exception {
        Setup s = setup();
        Account kofi = quickAccount(uniqueEmail("kofi"));
        JsonNode booked = book(s, kofi, s.third(), 201);
        assertThat(seatsLeft(s, s.third())).isEqualTo(1);

        // Le délai passe sans paiement : on ne peut plus payer, la place revient, la réservation disparaît
        clock.advance(Duration.ofMinutes(11));
        assertThat(pay(kofi, booked, "+221 77 123 45 67", 409).get("code").asString()).isEqualTo("HOLD_EXPIRED");
        assertThat(jobs.expireHolds()).isGreaterThanOrEqualTo(1);
        assertThat(seatsLeft(s, s.third())).isEqualTo(2);
        assertThat(json(perform(get("/api/v1/me/bookings"), kofi.accessToken(), null, 200)).get("items")).isEmpty();
        assertThat(pay(kofi, booked, "+221 77 123 45 67", 409).get("code").asString()).isEqualTo("NOT_PAYABLE");

        // Nouvelle réservation ; le téléphone ne répond pas pendant 40 minutes : la place est rendue,
        // puis le paiement réussit quand même : la place est reprise, la réservation confirmée.
        JsonNode again = book(s, kofi, s.third(), 201);
        assertThat(again.get("id").asString()).isNotEqualTo(booked.get("id").asString());
        JsonNode slow = pay(kofi, again, "+221 77 123 45 67", 201);
        clock.advance(Duration.ofMinutes(40));
        jobs.expireHolds();
        assertThat(seatsLeft(s, s.third())).isEqualTo(2);
        jobs.settleFakePayments();
        // (le jeton de session du test a expiré avec ces 40 minutes : on lit la base)
        assertThat(jdbc.queryForObject("SELECT status FROM offer_booking WHERE id = UUID_TO_BIN(?)", String.class,
                again.get("id").asString())).isEqualTo("CONFIRMED");
        assertThat(seatsLeft(s, s.third())).isEqualTo(1);
    }

    @Test
    void adresse_mal_tapee_corrigee_apres_la_reservation() throws Exception {
        Setup s = setup();
        String typo = uniqueEmail("aminata").replace("@", "@gmial.");
        Account aminata = quickAccount(typo);
        book(s, aminata, s.first(), 201);
        // Une autre date déjà payée : son billet est parti à la mauvaise adresse
        pay(aminata, book(s, aminata, s.second(), 201), "+221 77 123 45 67", 201);
        phoneConfirms();
        int coachMails = mailer.to(s.coach().email()).size();

        // Corrigée : les réservations suivent, le lien de vérification et le billet partent à la bonne adresse
        String right = uniqueEmail("aminata");
        JsonNode me = json(perform(put("/api/v1/me/email"), aminata.accessToken(), "{\"email\":\"" + right.toUpperCase() + "\"}", 200));
        assertThat(me.get("email").asString()).isEqualTo(right);
        JsonNode mine = json(perform(get("/api/v1/me/bookings"), aminata.accessToken(), null, 200)).get("items");
        assertThat(mine).hasSize(2);
        assertThat(mine.findValuesAsString("status")).containsExactlyInAnyOrder("PENDING_PAYMENT", "CONFIRMED");
        assertThat(mailer.to(right)).anySatisfy(m -> assertThat(m.body()).contains("fake_").contains("/reservation/"));
        assertThat(mailer.to(s.coach().email())).hasSize(coachMails);

        // Adresse déjà prise par un autre compte : refusé
        Account taken = quickAccount(uniqueEmail("pris"));
        assertThat(json(perform(put("/api/v1/me/email"), aminata.accessToken(), "{\"email\":\"" + taken.email() + "\"}", 409))
                .get("code").asString()).isEqualTo("EMAIL_TAKEN");

        // Une fois vérifiée, on ne la change plus par ici
        perform(post("/api/v1/auth/email/verify"), null,
                "{\"token\":\"" + mailer.lastToken(right, "/verifier-email?token=") + "\"}", 200);
        assertThat(json(perform(put("/api/v1/me/email"), aminata.accessToken(), "{\"email\":\"" + uniqueEmail("encore") + "\"}", 409))
                .get("code").asString()).isEqualTo("EMAIL_VERIFIED");
    }

    @Test
    void compte_non_verifie_se_connecte_mais_ne_voit_pas_les_reservations_d_une_autre_adresse() throws Exception {
        Setup s = setup();
        // Une réservation prise sans compte (avant l'étape 52) par Khady, qui n'a pas de compte
        String khady = uniqueEmail("khady");
        Account booker = quickAccount(uniqueEmail("prise"));
        JsonNode booked = book(s, booker, s.first(), 201);
        jdbc.update("UPDATE offer_booking SET user_id = NULL, email = ? WHERE id = UUID_TO_BIN(?)", khady, booked.get("id").asString());

        // Quelqu'un crée un compte avec son adresse : il entre, mais ne voit ni n'annule sa réservation
        Account intruder = quickAccount(khady);
        login(khady, PASSWORD);
        assertThat(json(perform(get("/api/v1/me/bookings"), intruder.accessToken(), null, 200)).get("items")).isEmpty();
        perform(post("/api/v1/me/bookings/" + booked.get("id").asString() + "/cancel"), intruder.accessToken(), null, 404);
        pay(intruder, booked, "+221 77 123 45 67", 404);
        // Ni ne la fait passer sur une autre adresse en « corrigeant » la sienne
        String elsewhere = uniqueEmail("ailleurs");
        perform(put("/api/v1/me/email"), intruder.accessToken(), "{\"email\":\"" + elsewhere + "\"}", 200);
        assertThat(jdbc.queryForObject("SELECT email FROM offer_booking WHERE id = UUID_TO_BIN(?)", String.class,
                booked.get("id").asString())).isEqualTo(khady);
        perform(put("/api/v1/me/email"), intruder.accessToken(), "{\"email\":\"" + khady + "\"}", 200);

        // Khady, la vraie, vérifie son adresse (le lien arrive dans sa boîte) : la réservation apparaît
        perform(post("/api/v1/auth/email/verify"), null,
                "{\"token\":\"" + mailer.lastToken(khady, "/verifier-email?token=") + "\"}", 200);
        JsonNode mine = json(perform(get("/api/v1/me/bookings"), login(khady, PASSWORD).accessToken(), null, 200)).get("items");
        assertThat(mine).hasSize(1);
        assertThat(mine.get(0).get("id").asString()).isEqualTo(booked.get("id").asString());
    }
}
