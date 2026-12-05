package sn.jappo.shared.error;

import org.springframework.http.HttpStatus;
import sn.jappo.shared.i18n.Text;

import java.time.Duration;
import java.util.List;

/**
 * Erreur métier ou d'accès, convertie en Problem Details (RFC 9457) par ProblemHandler.
 * Le message est une clé de i18n/messages.properties (avec ses paramètres, par paires nom, valeur),
 * rendue dans la langue de la requête ; le code est stable, pour le front-end.
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final Text text;
    private final List<FieldProblem> fields;
    private final Duration retryAfter;

    /** Erreur sur un champ, telle qu'envoyée à l'écran (message déjà traduit). */
    public record FieldError(String field, String code, String message) {
    }

    /** Erreur sur un champ, avant traduction. */
    public record FieldProblem(String field, String code, Text message) {

        FieldError in(String language) {
            return new FieldError(field, code, message.in(language));
        }
    }

    public ApiException(HttpStatus status, String code, String key, Object... params) {
        this(status, code, Text.of(key, params), List.of(), null);
    }

    private ApiException(HttpStatus status, String code, Text text, List<FieldProblem> fields, Duration retryAfter) {
        super(text.toString());
        this.status = status;
        this.code = code;
        this.text = text;
        this.fields = fields;
        this.retryAfter = retryAfter;
    }

    public static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND, "NOT_FOUND", "error.notFound");
    }

    public static ApiException forbidden(String key, Object... params) {
        return new ApiException(HttpStatus.FORBIDDEN, "FORBIDDEN", key, params);
    }

    public static ApiException unauthenticated(String key, Object... params) {
        return new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", key, params);
    }

    public static ApiException conflict(String code, String key, Object... params) {
        return new ApiException(HttpStatus.CONFLICT, code, key, params);
    }

    public static ApiException invalid(String field, String code, String key, Object... params) {
        return new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED", Text.of("error.invalid"),
                List.of(new FieldProblem(field, code, Text.of(key, params))), null);
    }

    public static ApiException rateLimited(Duration retryAfter) {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", Text.of("error.rateLimited"), List.of(), retryAfter);
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public Text text() {
        return text;
    }

    /** Message dans une langue. */
    public String message(String language) {
        return text.in(language);
    }

    public List<FieldError> errors(String language) {
        return fields.stream().map(f -> f.in(language)).toList();
    }

    /** Erreurs de champ avant traduction (pour les reprendre ailleurs, par exemple l'assistant). */
    public List<FieldProblem> fieldProblems() {
        return fields;
    }

    public Duration retryAfter() {
        return retryAfter;
    }
}
