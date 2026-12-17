package sn.jappo.coach.payment;

import sn.jappo.coach.domain.BookingPayment;

/**
 * Un prestataire de paiement (étape 52). Le vrai (mobile money, carte) remplacera {@link FakePaymentProvider}
 * sans toucher aux écrans : il démarre un paiement, puis annonce son issue plus tard, une fois la
 * personne passée par son téléphone ; cette annonce passe par {@code BookingPaymentService.settle}.
 */
public interface PaymentProvider {

    /** Nom enregistré avec chaque paiement (FAKE, WAVE…). */
    String name();

    /** Démarre un paiement ; rend la référence du prestataire. */
    Started start(StartRequest request);

    record StartRequest(int amount, String currency, BookingPayment.Method method, String phone,
                        String description) {
    }

    record Started(String providerRef) {
    }
}
