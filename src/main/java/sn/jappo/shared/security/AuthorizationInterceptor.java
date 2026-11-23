package sn.jappo.shared.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import sn.jappo.shared.error.ApiException;

/**
 * Applique @Authorize avant le contrôleur. Fermeture par défaut : une route de structure
 * sans annotation est refusée.
 */
public class AuthorizationInterceptor implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod method)) return true;
        boolean organizationRoute = request.getAttribute(CurrentMember.ATTRIBUTE) != null
                || request.getRequestURI().startsWith(request.getContextPath() + "/api/v1/orgs/");
        Authorize authorize = method.getMethodAnnotation(Authorize.class);
        if (!organizationRoute) {
            if (authorize != null) throw new IllegalStateException("@Authorize sur une route hors structure : " + method);
            return true;
        }
        if (authorize == null) {
            throw ApiException.forbidden("Vous n'avez pas le droit de faire cette action.");
        }
        CurrentMember member = CurrentMember.require();
        if (!authorize.value().allows(member.role())) {
            throw ApiException.forbidden("Vous n'avez pas le droit de faire cette action.");
        }
        return true;
    }
}
