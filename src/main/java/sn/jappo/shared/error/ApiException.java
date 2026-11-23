package sn.jappo.shared.error;

import org.springframework.http.HttpStatus;

import java.time.Duration;
import java.util.List;

/**
 * Erreur métier ou d'accès, convertie en Problem Details (RFC 9457) par ProblemHandler.
 * Le message est en français, prêt à afficher ; le code est stable, pour le front-end.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final List<FieldError> errors;
    private final Duration retryAfter;

    public record FieldError(String field, String code, String message) {
    }

    public ApiException(HttpStatus status, String code, String message) {
        this(status, code, message, List.of(), null);
    }

    private ApiException(HttpStatus status, String code, String message, List<FieldError> errors, Duration retryAfter) {
        super(message);
        this.status = status;
        this.code = code;
        this.errors = errors;
        this.retryAfter = retryAfter;
    }

    public static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "Cet élément est introuvable.");
    }

    public static ApiException forbidden(String message) {
        return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", message);
    }

    public static ApiException unauthenticated(String message) {
        return new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", message);
    }

    public static ApiException conflict(String code, String message) {
        return new ApiException(HttpStatus.CONFLICT, code, message);
    }

    public static ApiException invalid(String field, String code, String message) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED",
                "Certaines informations sont invalides.", List.of(new FieldError(field, code, message)), null);
    }

    public static ApiException rateLimited(Duration retryAfter) {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED",
                "Trop de tentatives. Réessayez dans quelques instants.", List.of(), retryAfter);
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public List<FieldError> errors() {
        return errors;
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
