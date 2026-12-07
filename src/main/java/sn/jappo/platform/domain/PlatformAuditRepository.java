package sn.jappo.platform.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

/** Journal de la console (écriture ; la lecture passe par PlatformReads). */
public interface PlatformAuditRepository extends JpaRepository<PlatformAuditEntry, UUID> {
}
