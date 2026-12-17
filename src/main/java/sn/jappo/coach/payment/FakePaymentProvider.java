package sn.jappo.coach.payment;

import org.springframework.stereotype.Component;
import sn.jappo.shared.security.SecureTokens;

/**
 * Prestataire factice, en attendant les vraies API : le paiement se « valide sur le téléphone »
 * quelques secondes plus tard ({@link FakePaymentSettler}). Un numéro qui finit par 0000 est refusé,
 * pour essayer l'échec.
 */
@Component
public class FakePaymentProvider implements PaymentProvider {

    public static final String NAME = "FAKE";

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public Started start(StartRequest request) {
        return new Started("fake_" + SecureTokens.generate().substring(0, 24));
    }

    /** L'issue simulée : refusé pour un numéro en 0000. */
    static boolean accepts(String phone) {
        return phone == null || !phone.replace(" ", "").endsWith("0000");
    }
}
