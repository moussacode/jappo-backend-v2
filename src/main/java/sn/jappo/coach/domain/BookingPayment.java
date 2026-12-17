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
 * Un essai de paiement d'une réservation (étape 52). Une ligne par essai : une fois réglée
 * (SUCCEEDED ou FAILED), elle ne change plus, sauf le drapeau « à rembourser ».
 */
@Entity
@Table(name = "booking_payment")
public class BookingPayment extends TenantEntity {

    public enum Status { PENDING, SUCCEEDED, FAILED }

    public enum Method { MOBILE_MONEY, CARD }

    @Column(name = "booking_id", nullable = false)
    private UUID bookingId;

    @Column(nullable = false)
    private String provider;

    @Column(name = "provider_ref", nullable = false)
    private String providerRef;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Method method;

    private String phone;

    @Column(nullable = false)
    private int amount;

    @Column(nullable = false)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    private Status status;

    @Column(name = "failure_code")
    private String failureCode;

    @Column(name = "refund_due", nullable = false)
    private boolean refundDue;

    @Column(name = "idempotency_key", nullable = false)
    private String idempotencyKey;

    @Column(name = "settled_at")
    private Instant settledAt;

    protected BookingPayment() {
    }

    public BookingPayment(UUID bookingId, String provider, String providerRef, Method method, String phone, int amount,
                          String currency, String idempotencyKey) {
        this.bookingId = bookingId;
        this.provider = provider;
        this.providerRef = providerRef;
        this.method = method;
        this.phone = phone;
        this.amount = amount;
        this.currency = currency;
        this.idempotencyKey = idempotencyKey;
        this.status = Status.PENDING;
    }

    /** L'issue donnée par le prestataire ; faux si elle était déjà connue (confirmation reçue deux fois). */
    public boolean settle(boolean succeeded, String failureCode, Instant now) {
        if (status != Status.PENDING) return false;
        status = succeeded ? Status.SUCCEEDED : Status.FAILED;
        this.failureCode = succeeded ? null : failureCode;
        settledAt = now;
        return true;
    }

    public void markRefundDue() {
        refundDue = true;
    }

    public UUID getBookingId() { return bookingId; }
    public String getProvider() { return provider; }
    public String getProviderRef() { return providerRef; }
    public Method getMethod() { return method; }
    public String getPhone() { return phone; }
    public int getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public Status getStatus() { return status; }
    public String getFailureCode() { return failureCode; }
    public boolean isRefundDue() { return refundDue; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public Instant getSettledAt() { return settledAt; }
}
