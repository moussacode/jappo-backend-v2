package sn.jappo.coach.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import sn.jappo.shared.domain.BaseEntity;

import java.util.UUID;

/** Un coach gardé en favori par une personne inscrite (étape 46). */
@Entity
@Table(name = "client_favorite")
public class ClientFavorite extends BaseEntity {

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "coach_profile_id", nullable = false, updatable = false)
    private UUID coachProfileId;

    protected ClientFavorite() {
    }

    public ClientFavorite(UUID userId, UUID coachProfileId) {
        this.userId = userId;
        this.coachProfileId = coachProfileId;
    }

    public UUID getUserId() { return userId; }
    public UUID getCoachProfileId() { return coachProfileId; }
}
