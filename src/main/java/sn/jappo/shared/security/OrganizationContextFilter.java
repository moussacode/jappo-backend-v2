package sn.jappo.shared.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;
import sn.jappo.shared.error.Problems;
import sn.jappo.shared.tenant.TenantContext;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import sn.jappo.shared.i18n.Messages;

/**
 * Pour toute route /api/v1/orgs/{orgId}/… : vérifie que la personne connectée est un membre
 * actif de cette structure, puis fixe la structure active (filtre Hibernate) et le membre
 * courant. Sinon : 404, sans révéler l'existence de la structure.
 */
public class OrganizationContextFilter extends OncePerRequestFilter {

    private static final Pattern ORG_PATH = Pattern.compile("^/api/v1/orgs/([0-9a-fA-F-]{36})(/.*)?$");

    private final OrganizationAccess access;
    private final Problems problems;

    public OrganizationContextFilter(OrganizationAccess access, Problems problems) {
        this.access = access;
        this.problems = problems;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !ORG_PATH.matcher(request.getRequestURI().substring(request.getContextPath().length())).matches();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Matcher matcher = ORG_PATH.matcher(request.getRequestURI().substring(request.getContextPath().length()));
        if (!matcher.matches()) {
            chain.doFilter(request, response);
            return;
        }
        Optional<AuthUser> user = CurrentUser.optional();
        if (user.isEmpty()) {
            problems.write(response, HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Connexion requise.");
            return;
        }
        UUID orgId;
        try {
            orgId = UUID.fromString(matcher.group(1));
        } catch (IllegalArgumentException e) {
            problems.write(response, HttpStatus.NOT_FOUND, "NOT_FOUND", Messages.t("error.notFound"));
            return;
        }

        TenantContext.set(orgId);
        try {
            Optional<CurrentMember> member = access.activeMember(user.get().id(), orgId);
            if (member.isEmpty()) {
                problems.write(response, HttpStatus.NOT_FOUND, "NOT_FOUND", Messages.t("error.notFound"));
                return;
            }
            if (access.isUnavailable(orgId)) {
                problems.write(response, HttpStatus.FORBIDDEN, "ORGANIZATION_SUSPENDED",
                        Messages.t("error.suspended"));
                return;
            }
            request.setAttribute(CurrentMember.ATTRIBUTE, member.get());
            chain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }
}
