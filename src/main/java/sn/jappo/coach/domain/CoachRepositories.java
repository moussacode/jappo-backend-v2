package sn.jappo.coach.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

/** Dépôts des coachs indépendants (lectures publiques : coach.read). */
public final class CoachRepositories {

    private CoachRepositories() {
    }

    public interface CoachProfileRepository extends JpaRepository<CoachProfile, UUID> {
        /** Le profil de la structure active (filtre de structure). */
        Optional<CoachProfile> findFirstBy();
    }
}
