package sn.jappo.shared.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/** Lit le jeton d'accès (Authorization: Bearer …). Un jeton invalide laisse la requête anonyme. */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final AccessTokenAuthenticator authenticator;

    public JwtAuthenticationFilter(AccessTokenAuthenticator authenticator) {
        this.authenticator = authenticator;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith("Bearer ")) {
            authenticator.authenticate(header.substring(7)).ifPresent(user -> {
                List<SimpleGrantedAuthority> authorities = user.isPlatformStaff()
                        ? List.of(new SimpleGrantedAuthority("ROLE_" + user.platformRole().name()))
                        : List.of();
                SecurityContextHolder.getContext().setAuthentication(
                        UsernamePasswordAuthenticationToken.authenticated(user, null, authorities));
            });
        }
        chain.doFilter(request, response);
    }
}
