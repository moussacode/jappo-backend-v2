package sn.jappo.coach.payment;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import sn.jappo.coach.app.BookingPaymentService;
import sn.jappo.coach.read.PaymentReads;

import java.time.Clock;
import java.time.Duration;

/**
 * Tâches de paiement (étape 52) : rendre les places dont le délai de paiement est passé et, avec le
 * prestataire factice, « valider sur le téléphone » les paiements quelques secondes après leur début.
 * Les tests les appellent eux-mêmes (app.payments.initial-delay très long).
 */
@Component
public class PaymentJobs {

    /** Le temps que met la personne à valider sur son téléphone, avec le prestataire factice. */
    static final Duration FAKE_CONFIRMATION = Duration.ofSeconds(3);

    private final BookingPaymentService payments;
    private final PaymentReads reads;
    private final PaymentProvider provider;
    private final Clock clock;

    public PaymentJobs(BookingPaymentService payments, PaymentReads reads, PaymentProvider provider, Clock clock) {
        this.payments = payments;
        this.reads = reads;
        this.provider = provider;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${app.payments.hold-check:PT30S}", initialDelayString = "${app.payments.initial-delay:PT20S}")
    public int expireHolds() {
        return payments.expireHolds();
    }

    @Scheduled(fixedDelayString = "${app.payments.fake-check:PT2S}", initialDelayString = "${app.payments.initial-delay:PT20S}")
    public int settleFakePayments() {
        if (!(provider instanceof FakePaymentProvider)) return 0;
        int done = 0;
        for (PaymentReads.PaymentRef p : reads.pending(FakePaymentProvider.NAME, clock.instant().minus(FAKE_CONFIRMATION))) {
            payments.settle(FakePaymentProvider.NAME, p.providerRef(), FakePaymentProvider.accepts(p.phone()), "DECLINED");
            done++;
        }
        return done;
    }
}
