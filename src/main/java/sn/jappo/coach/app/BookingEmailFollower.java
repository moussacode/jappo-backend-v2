package sn.jappo.coach.app;

import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import sn.jappo.coach.read.PaymentReads;
import sn.jappo.shared.security.AccountEmailChanged;

import java.time.Clock;

/** Une adresse corrigée : les réservations du compte la suivent, pour qu'il les retrouve (étape 52). */
@Component
class BookingEmailFollower {

    private final PaymentReads reads;
    private final OfferBookingService bookings;
    private final Clock clock;

    BookingEmailFollower(PaymentReads reads, OfferBookingService bookings, Clock clock) {
        this.reads = reads;
        this.bookings = bookings;
        this.clock = clock;
    }

    /** Elles suivent la nouvelle adresse, et les confirmations des séances à venir y repartent. */
    @EventListener
    void on(AccountEmailChanged event) {
        reads.moveBookings(event.userId(), event.oldEmail(), event.newEmail());
        var upcoming = reads.upcomingConfirmed(event.userId(), clock.instant());
        // Après validation de la correction : l'espace de chaque coach se lit dans sa propre transaction.
        afterCommit(() -> upcoming.forEach(b -> bookings.resendConfirmation(b.organizationId(), b.id())));
    }

    private static void afterCommit(Runnable work) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            work.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                work.run();
            }
        });
    }
}
