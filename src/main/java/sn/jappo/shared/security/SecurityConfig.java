package sn.jappo.shared.security;

import jakarta.servlet.DispatcherType;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.organization.domain.OrganizationRepositories.OrganizationRepository;
import sn.jappo.shared.config.AppProperties;
import sn.jappo.shared.error.Problems;

import java.util.List;

/**
 * Sécurité de l'API : sans session, jeton d'accès en en-tête, une seule origine autorisée.
 * Ordre des filtres : authentification (JWT) → adhésion à la structure du chemin.
 * Les droits par route sont appliqués par @Authorize (AuthorizationInterceptor).
 */
@Configuration
public class SecurityConfig implements WebMvcConfigurer {

    /** Routes accessibles sans connexion (docs/api.md, § 8.1). */
    private static final String[] PUBLIC_POST = {
            "/api/v1/auth/signup", "/api/v1/auth/login", "/api/v1/auth/google", "/api/v1/auth/refresh",
            "/api/v1/auth/logout", "/api/v1/auth/password/forgot", "/api/v1/auth/password/reset",
            "/api/v1/auth/email/verify", "/api/v1/invitations/*/accept",
            "/api/v1/meeting-links/*/requests", "/api/v1/meeting-links/*/requests/*/progress",
    };
    private static final String[] PUBLIC_GET = {
            "/api/v1/invitations/*", "/api/v1/meeting-links/*", "/api/v1/plans", "/actuator/health",
            "/api/v1/openapi.json", "/api/v1/openapi.json/**", "/swagger-ui/**", "/swagger-ui.html",
    };

    private final AppProperties properties;

    public SecurityConfig(AppProperties properties) {
        this.properties = properties;
    }

    @Bean
    SecurityFilterChain api(HttpSecurity http, AccessTokenAuthenticator authenticator, MemberRepository members,
                            OrganizationRepository organizations, Problems problems) throws Exception {
        http
                // Aucune session ni cookie d'authentification : le seul cookie (renouvellement) est
                // protégé par SameSite=Strict et le contrôle de l'origine (AuthController).
                .csrf(csrf -> csrf.disable())
                .cors(cors -> cors.configurationSource(corsSource()))
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(b -> b.disable())
                .formLogin(f -> f.disable())
                .headers(h -> h
                        .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.SAME_ORIGIN))
                        .contentSecurityPolicy(c -> c.policyDirectives("default-src 'none'; frame-ancestors 'none'")))
                .authorizeHttpRequests(auth -> auth
                        // Fin d'une réponse en flux continu (assistant) : second passage interne d'une requête
                        // déjà authentifiée et autorisée ; sans cela, la réponse est coupée à la fin.
                        .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(HttpMethod.POST, PUBLIC_POST).permitAll()
                        .requestMatchers(HttpMethod.GET, PUBLIC_GET).permitAll()
                        // Poignée de main WebSocket : l'authentification se fait à la connexion STOMP.
                        .requestMatchers("/ws", "/ws/**").permitAll()
                        .requestMatchers("/api/v1/admin/**").hasRole("SUPER_ADMIN")
                        .anyRequest().authenticated())
                .exceptionHandling(e -> e
                        .authenticationEntryPoint((req, res, ex) ->
                                problems.write(res, HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "Connexion requise."))
                        .accessDeniedHandler((req, res, ex) ->
                                problems.write(res, HttpStatus.FORBIDDEN, "FORBIDDEN", "Vous n'avez pas le droit de faire cette action.")))
                .addFilterBefore(new JwtAuthenticationFilter(authenticator), UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(new OrganizationContextFilter(members, organizations, problems), JwtAuthenticationFilter.class);
        return http.build();
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new AuthorizationInterceptor()).addPathPatterns("/api/**");
    }

    private CorsConfigurationSource corsSource() {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(List.of(properties.frontendUrl()));
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Requested-With", "Idempotency-Key"));
        config.setExposedHeaders(List.of("Location", "Retry-After", "X-Trace-Id", "Content-Disposition"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
