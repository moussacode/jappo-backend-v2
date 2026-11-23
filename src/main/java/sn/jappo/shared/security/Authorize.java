package sn.jappo.shared.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Seule façon de protéger une route de structure (/api/v1/orgs/{orgId}/…).
 * Une route de structure sans @Authorize est refusée (fermeture par défaut), et un test
 * d'architecture vérifie que chacune en porte une.
 */
@Documented
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Authorize {
    Action value();
}
