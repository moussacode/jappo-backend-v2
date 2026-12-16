package sn.jappo.file.app;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.List;

/**
 * Ménage des fichiers abandonnés : un fichier téléversé (livrable, logo, message…) puis jamais
 * joint à rien est supprimé au bout de {@link #GRACE} jours, base et disque.
 *
 * <p>Tâche système, hors de toute structure : elle passe par SQL directement. Chaque table qui
 * pointe vers `stored_file` doit figurer dans {@link #REFERENCES} (un test le vérifie) ; s'il en
 * manquait une, la clé étrangère refuserait la suppression et le fichier resterait.
 */
@Component
public class FileJanitor {

    private static final Logger log = LoggerFactory.getLogger(FileJanitor.class);

    /** Délai avant ménage : laisse le temps d'enregistrer un brouillon commencé avec un fichier. */
    public static final Duration GRACE = Duration.ofDays(7);
    private static final int BATCH = 500;

    /** Colonnes qui rattachent un fichier (table, colonne). */
    public static final List<String[]> REFERENCES = List.of(
            new String[] {"resource", "file_id"},
            new String[] {"deliverable_version", "file_id"},
            new String[] {"organization", "logo_file_id"},
            new String[] {"project", "logo_file_id"},
            new String[] {"coach_offer", "cover_file_id"},
            new String[] {"coach_profile", "cover_file_id"},
            new String[] {"message", "file_id"});

    private static final String UNREFERENCED = REFERENCES.stream()
            .map(r -> " AND NOT EXISTS (SELECT 1 FROM " + r[0] + " x WHERE x." + r[1] + " = f.id)")
            .reduce("", String::concat);

    private final JdbcTemplate jdbc;
    private final FileStorage storage;
    private final Clock clock;

    public FileJanitor(JdbcTemplate jdbc, FileStorage storage, Clock clock) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.clock = clock;
    }

    private record Orphan(byte[] id, String key) {
    }

    /** Chaque nuit à 3 h 45. Renvoie le nombre de fichiers supprimés. */
    @Scheduled(cron = "0 45 3 * * *")
    public int purgeAbandoned() {
        Timestamp before = Timestamp.from(clock.instant().minus(GRACE));
        int purged = 0;
        List<Orphan> batch;
        do {
            batch = jdbc.query("SELECT f.id, f.storage_key FROM stored_file f WHERE f.created_at < ?" + UNREFERENCED + " LIMIT " + BATCH,
                    (rs, i) -> new Orphan(rs.getBytes(1), rs.getString(2)), before);
            int done = 0;
            for (Orphan o : batch) {
                try {
                    // La condition est reprise ici : un fichier joint entre-temps n'est pas touché
                    if (jdbc.update("DELETE f FROM stored_file f WHERE f.id = ?" + UNREFERENCED, (Object) o.id()) == 1) {
                        storage.delete(o.key());
                        done++;
                    }
                } catch (DataIntegrityViolationException e) {
                    log.warn("Fichier {} encore rattaché ailleurs : conservé.", o.key());
                }
            }
            purged += done;
            if (done == 0) break;
        } while (batch.size() == BATCH);
        if (purged > 0) log.info("{} fichiers abandonnés supprimés.", purged);
        return purged;
    }
}
