package sn.jappo.coach.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.UUID;

/** Une réservation d'un créneau, par une personne sans compte (étape 44). */
@Entity
@Table(name = "offer_booking")
public class OfferBooking extends TenantEntity {

    public enum Status { CONFIRMED, CANCELLED }

    public enum CancelledBy { BOOKER, COACH }

    @Column(name = "offer_id", nullable = false)
    private UUID offerId;

    @Column(name = "slot_id", nullable = false)
    private UUID slotId;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private String email;

    private String phone;

    private String note;

    @Column(nullable = false)
    private String locale;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "idempotency_key", nullable = false)
    private String idempotencyKey;

    @Column(name = "cancel_token_hash", nullable = false)
    private String cancelTokenHash;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "cancelled_by")
    private CancelledBy cancelledBy;

    protected OfferBooking() {
    }

    public record Booker(String name, String email, String phone, String note, String locale) {
    }

    public OfferBooking(UUID offerId, UUID slotId, Booker booker, String idempotencyKey, String cancelTokenHash) {
        this.offerId = offerId;
        this.slotId = slotId;
        this.name = booker.name();
        this.email = booker.email();
        this.phone = booker.phone();
        this.note = booker.note();
        this.locale = booker.locale();
        this.idempotencyKey = idempotencyKey;
        this.cancelTokenHash = cancelTokenHash;
        this.status = Status.CONFIRMED;
    }

    /** Annule ; renvoie faux si c'était déjà fait. */
    public boolean cancel(CancelledBy by, Instant now) {
        if (status == Status.CANCELLED) return false;
        status = Status.CANCELLED;
        cancelledBy = by;
        cancelledAt = now;
        return true;
    }

    public boolean isConfirmed() { return status == Status.CONFIRMED; }
    public UUID getOfferId() { return offerId; }
    public UUID getSlotId() { return slotId; }
    public String getName() { return name; }
    public String getEmail() { return email; }
    public String getPhone() { return phone; }
    public String getNote() { return note; }
    public String getLocale() { return locale; }
    public Status getStatus() { return status; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public Instant getCancelledAt() { return cancelledAt; }
    public CancelledBy getCancelledBy() { return cancelledBy; }
}
