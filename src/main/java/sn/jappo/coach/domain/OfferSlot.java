package sn.jappo.coach.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.UUID;

/** Un créneau d'une offre : une date, une heure, des places. Heures en UTC. */
@Entity
@Table(name = "offer_slot")
public class OfferSlot extends TenantEntity {

    @Column(name = "offer_id", nullable = false)
    private UUID offerId;

    @Column(name = "starts_at", nullable = false)
    private Instant startsAt;

    @Column(name = "ends_at", nullable = false)
    private Instant endsAt;

    @Column(nullable = false)
    private int capacity;

    @Column(name = "seats_taken", nullable = false)
    private int seatsTaken;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    protected OfferSlot() {
    }

    public OfferSlot(UUID offerId, Instant startsAt, Instant endsAt, int capacity) {
        this.offerId = offerId;
        this.startsAt = startsAt;
        this.endsAt = endsAt;
        this.capacity = capacity;
    }

    public void cancel(Instant now) {
        if (cancelledAt == null) cancelledAt = now;
    }

    /** Places du créneau, jamais sous le nombre déjà pris. */
    public void resize(int capacity) {
        this.capacity = Math.max(capacity, seatsTaken);
    }

    public UUID getOfferId() { return offerId; }
    public Instant getStartsAt() { return startsAt; }
    public Instant getEndsAt() { return endsAt; }
    public int getCapacity() { return capacity; }
    public int getSeatsTaken() { return seatsTaken; }
    public Instant getCancelledAt() { return cancelledAt; }
    public boolean isCancelled() { return cancelledAt != null; }
}
