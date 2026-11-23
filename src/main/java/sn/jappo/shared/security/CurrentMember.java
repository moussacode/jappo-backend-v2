package sn.jappo.shared.security;

import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import sn.jappo.organization.domain.MemberRole;
import sn.jappo.shared.error.ApiException;

import java.util.UUID;

/** Le membre actif de la requête, dans la structure du chemin /api/v1/orgs/{orgId}/…. */
public record CurrentMember(UUID memberId, UUID organizationId, UUID userId, MemberRole role) {

    static final String ATTRIBUTE = CurrentMember.class.getName();

    public boolean is(MemberRole expected) {
        return role == expected;
    }

    public static CurrentMember require() {
        RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
        Object value = attributes == null ? null : attributes.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST);
        if (value instanceof CurrentMember member) return member;
        throw ApiException.notFound();
    }
}
