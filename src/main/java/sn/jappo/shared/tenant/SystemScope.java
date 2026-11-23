package sn.jappo.shared.tenant;

import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;

/**
 * Accès sans filtre de structure, dans une transaction dédiée. Réservé à ce qui doit
 * réellement traverser les structures : la liste des structures d'une personne
 * (GET /me), l'acceptation d'une invitation par son jeton, les traitements planifiés
 * d'administration. Son usage est limité par un test d'architecture.
 */
@Component
public class SystemScope {

    private final TransactionTemplate transaction;

    public SystemScope(PlatformTransactionManager transactionManager) {
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    public <T> T call(Supplier<T> action) {
        return TenantContext.callAs(TenantContext.ROOT, () -> transaction.execute(status -> action.get()));
    }
}
