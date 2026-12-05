package sn.jappo.program.app;

import jakarta.persistence.EntityManager;
import org.springframework.stereotype.Component;
import sn.jappo.program.domain.Positioned;

import java.util.List;

/**
 * Renumérotation d'une liste ordonnée (étapes d'un programme, activités d'une étape).
 *
 * La base interdit deux éléments vivants à la même position (live_position unique), et MySQL
 * vérifie l'unicité ligne par ligne : décaler 0,1,2 en 1,2,3 échouerait au premier UPDATE.
 * On passe donc par des positions provisoires hors plage, puis on écrit les positions finales.
 */
@Component
public class Ordering {

    /** Au-delà de toute position réelle (SMALLINT : 32 767). */
    static final int PARKING = 10_000;
    /** Position provisoire d'un élément qui arrive dans une liste (création, déplacement). */
    public static final int INCOMING = 30_000;

    private final EntityManager entityManager;

    public Ordering(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** Donne à chaque élément sa position dans la liste (0, 1, 2…). */
    public void renumber(List<? extends Positioned> ordered) {
        boolean changed = false;
        for (int i = 0; i < ordered.size(); i++) {
            if (ordered.get(i).getPosition() != i) changed = true;
        }
        if (!changed) return;
        for (int i = 0; i < ordered.size(); i++) ordered.get(i).setPosition(PARKING + i);
        entityManager.flush();
        for (int i = 0; i < ordered.size(); i++) ordered.get(i).setPosition(i);
        entityManager.flush();
    }

    /** Place un nouvel élément hors plage, le temps de l'insérer dans la liste. */
    public void park(Positioned incoming) {
        incoming.setPosition(INCOMING);
        entityManager.flush();
    }

    /** Index d'insertion borné : null ou au-delà de la fin = en fin de liste. */
    public static int clamp(Integer position, int size) {
        if (position == null || position > size) return size;
        return Math.max(0, position);
    }
}
