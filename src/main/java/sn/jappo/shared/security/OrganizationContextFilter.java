package sn.jappo.shared.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.filter.OncePerRequestFilter;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.Organization;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.organization.domain.OrganizationRepositories.OrganizationRepository;
import sn.jappo.shared.error.Problems;
import sn.jappo.shared.tenant.TenantContext;

import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pour toute route /api/v1/orgs/{orgId}/… : vérifie que la personne connectée est un membre
 * actif de cette structure, puis fixe la structure active (filtre Hibernate) et le membre
 * courant. Sinon : 404, sans révéler l'existence de la structure.
 */
public class OrganizationContextFilter extends OncePerRequestFilter {

    private static final Pattern ORG_PATH = Pattern.compile("^/api/v1/orgs/([0-9a-fA-F-]{36})(/.*)?$");

    private final MemberRepository members;
    private final OrganizationRepository organizations;
    private final Problems problems;

    public OrganizationContextFilter(MemberRepository members, OrganizationRepository organizations, Problems problems) {
        this.members = members;
        this.organizations = organizations;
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
            problems.write(response, HttpStatus.NOT_FOUND, "NOT_FOUND", "Cet élément est introuvable.");
            return;
        }

        TenantContext.set(orgId);
        try {
            Optional<Member> member = members.findByUserId(user.get().id()).filter(Member::isActive);
            if (member.isEmpty()) {
                problems.write(response, HttpStatus.NOT_FOUND, "NOT_FOUND", "Cet élément est introuvable.");
                return;
            }
            if (organizations.findById(orgId).map(Organization::isSuspended).orElse(true)) {
                problems.write(response, HttpStatus.FORBIDDEN, "ORGANIZATION_SUSPENDED",
                        "Cette structure est suspendue. Contactez l'équipe JAPPO.");
                return;
            }
            Member m = member.get();
            request.setAttribute(CurrentMember.ATTRIBUTE, new CurrentMember(m.getId(), orgId, m.getUserId(), m.getRole()));
            chain.doFilter(request, response);
        } finally {
            TenantContext.clear();
        }
    }
}
