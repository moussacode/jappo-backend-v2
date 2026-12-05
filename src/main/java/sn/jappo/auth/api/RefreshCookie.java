package sn.jappo.auth.api;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;
import sn.jappo.auth.app.RefreshTokenService;
import sn.jappo.shared.config.AppProperties;
import sn.jappo.shared.error.ApiException;

import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Optional;

/**
 * Cookie du jeton de renouvellement : httpOnly, SameSite=Strict, limité à /api/v1/auth.
 * Les routes qui le lisent exigent aussi l'en-tête X-Requested-With: jappo et une origine
 * égale au front-end (protection CSRF en plus de SameSite).
 */
@Component
public class RefreshCookie {

    static final String NAME = "jappo_refresh";
    static final String CSRF_HEADER = "X-Requested-With";
    static final String CSRF_VALUE = "jappo";
    private static final String PATH = "/api/v1/auth";

    private final AppProperties properties;
    private final Clock clock;

    public RefreshCookie(AppProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    public String set(RefreshTokenService.Issued issued) {
        return ResponseCookie.from(NAME, issued.token())
                .httpOnly(true)
                .secure(properties.cookieSecure())
                .sameSite("Strict")
                .path(PATH)
                .maxAge(Duration.between(clock.instant(), issued.expiresAt()))
                .build().toString();
    }

    public String clear() {
        return ResponseCookie.from(NAME, "").httpOnly(true).secure(properties.cookieSecure())
                .sameSite("Strict").path(PATH).maxAge(0).build().toString();
    }

    public Optional<String> read(HttpServletRequest request) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) return Optional.empty();
        return Arrays.stream(cookies).filter(c -> NAME.equals(c.getName())).map(Cookie::getValue)
                .filter(v -> !v.isBlank()).findFirst();
    }

    /** Refuse une requête qui ne vient pas du front-end (protection CSRF des routes à cookie). */
    public void checkOrigin(HttpServletRequest request) {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        boolean sameOrigin = origin == null || origin.equals(properties.frontendUrl());
        if (!CSRF_VALUE.equals(request.getHeader(CSRF_HEADER)) || !sameOrigin) {
            throw ApiException.forbidden("error.auth.refused");
        }
    }
}
