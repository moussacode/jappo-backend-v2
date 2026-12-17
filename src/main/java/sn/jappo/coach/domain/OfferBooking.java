package sn.jappo.coach.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.UUID;

/**
 * Une réservation d'un créneau (étape 44). Depuis l'étape 52, elle est prise avec un compte ; une offre
 * payante attend son paiement (PENDING_PAYMENT, place gardée jusqu'à holdUntil), puis est confirmée
 * une fois payée, ou rendue (EXPIRED) si le délai passe.
 */
@Entity
@Table(name = "offer_booking")
public class OfferBooking extends TenantEntity {

    public enum Status { PENDING_PAYMENT, CONFIRMED, CANCELLED, EXPIRED }

    public enum CancelledBy { BOOKER, COACH }

    @Column(name = "offer_id", nullable = false)
    private UUID offerId;

    @Column(name = "slot_id", nullable = false)
    private UUID slotId;

    @Column(name = "user_id")
    private UUID userId;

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

    @Column(name = "hold_until")
    private Instant holdUntil;

    /** Prix recopié au moment de réserver (null : gratuit). */
    private Integer amount;

    private String currency;

    @Column(name = "paid_at")
    private Instant paidAt;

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

    /** Une réservation avec compte ; payante, elle attend son paiement jusqu'à {@code holdUntil}. */
    public OfferBooking(UUID offerId, UUID slotId, UUID userId, Booker booker, String idempotencyKey, String cancelTokenHash,
                        Integer amount, String currency, Instant holdUntil) {
        this(offerId, slotId, booker, idempotencyKey, cancelTokenHash);
        this.userId = userId;
        if (amount != null && amount > 0) {
            this.amount = amount;
            this.currency = currency;
            this.holdUntil = holdUntil;
            this.status = Status.PENDING_PAYMENT;
        }
    }

    /** Payée : confirmée, avec un nouveau secret d'annulation (celui envoyé par email). */
    /** Nouveau lien d'annulation (l'ancien ne marche plus) : la confirmation repart à une adresse corrigée. */
    public void renewCancelToken(String newCancelTokenHash) {
        cancelTokenHash = newCancelTokenHash;
    }

    public boolean markPaid(Instant now, String newCancelTokenHash) {
        if (status != Status.PENDING_PAYMENT && status != Status.EXPIRED) return false;
        status = Status.CONFIRMED;
        paidAt = now;
        holdUntil = null;
        cancelTokenHash = newCancelTokenHash;
        return true;
    }

    /** Le délai de paiement est passé : la place est rendue. */
    public boolean expire() {
        if (status != Status.PENDING_PAYMENT) return false;
        status = Status.EXPIRED;
        return true;
    }

    /** Un paiement en cours garde la place un peu plus longtemps (validation sur le téléphone). */
    public void keepUntil(Instant until) {
        if (status == Status.PENDING_PAYMENT && (holdUntil == null || holdUntil.isBefore(until))) holdUntil = until;
    }

    /** L'adresse du compte a changé (corrigée avant vérification). */
    public void changeEmail(String email) {
        this.email = email;
    }

    /** Annule ; renvoie faux si c'était déjà fait. */
    public boolean cancel(CancelledBy by, Instant now) {
        if (status == Status.CANCELLED || status == Status.EXPIRED) return false;
        status = Status.CANCELLED;
        cancelledBy = by;
        cancelledAt = now;
        return true;
    }

    public boolean isConfirmed() { return status == Status.CONFIRMED; }
    public boolean isPendingPayment() { return status == Status.PENDING_PAYMENT; }
    public boolean isPaid() { return paidAt != null; }
    public UUID getUserId() { return userId; }
    public Instant getHoldUntil() { return holdUntil; }
    public Integer getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public Instant getPaidAt() { return paidAt; }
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
