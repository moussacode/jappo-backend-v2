package sn.jappo.coach.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.TenantEntity;

import java.time.Instant;
import java.util.UUID;

/** Échange entre une personne inscrite et un coach, dans l'espace du coach (étape 45b). */
@Entity
@Table(name = "coach_conversation")
public class CoachConversation extends TenantEntity {

    public enum Side { CLIENT, COACH }

    @Column(name = "user_id", nullable = false)
    private UUID userId;

    @Column(name = "last_message_at", nullable = false)
    private Instant lastMessageAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "last_author", nullable = false)
    private Side lastAuthor;

    @Column(name = "last_preview", nullable = false)
    private String lastPreview;

    @Column(name = "client_read_at")
    private Instant clientReadAt;

    @Column(name = "coach_read_at")
    private Instant coachReadAt;

    @Column(name = "blocked_at")
    private Instant blockedAt;

    protected CoachConversation() {
    }

    public CoachConversation(UUID userId) {
        this.userId = userId;
    }

    /** Un message de plus ; rend vrai si le destinataire avait tout lu (il faut alors le prévenir). */
    public boolean record(Side author, String body, Instant now) {
        Side other = author == Side.CLIENT ? Side.COACH : Side.CLIENT;
        boolean otherWasUpToDate = lastMessageAt == null || !unreadFor(other);
        lastMessageAt = now;
        lastAuthor = author;
        String flat = body.replaceAll("\\s+", " ").strip();
        lastPreview = flat.length() > 200 ? flat.substring(0, 199) + "…" : flat;
        // L'auteur a tout vu ; l'autre côté a désormais un message à lire.
        if (author == Side.CLIENT) {
            clientReadAt = now;
            coachReadAt = null;
        } else {
            coachReadAt = now;
            clientReadAt = null;
        }
        return otherWasUpToDate;
    }

    public void read(Side side, Instant now) {
        if (side == Side.CLIENT) clientReadAt = now;
        else coachReadAt = now;
    }

    /** Non lu pour ce côté : le dernier message vient de l'autre et n'a pas été ouvert depuis. */
    public boolean unreadFor(Side side) {
        if (lastAuthor == null || lastAuthor == side) return false;
        return (side == Side.CLIENT ? clientReadAt : coachReadAt) == null;
    }

    public void block(boolean blocked, Instant now) {
        blockedAt = blocked ? (blockedAt == null ? now : blockedAt) : null;
    }

    public UUID getUserId() { return userId; }
    public Instant getLastMessageAt() { return lastMessageAt; }
    public Side getLastAuthor() { return lastAuthor; }
    public String getLastPreview() { return lastPreview; }
    public Instant getBlockedAt() { return blockedAt; }
    public boolean isBlocked() { return blockedAt != null; }
}
