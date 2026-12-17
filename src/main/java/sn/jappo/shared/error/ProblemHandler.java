package sn.jappo.shared.error;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import jakarta.validation.ConstraintViolationException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import sn.jappo.shared.i18n.Languages;

import java.util.List;

import static sn.jappo.shared.i18n.Messages.t;

/** Toutes les erreurs des contrôleurs passent ici : un seul format, aucune trace technique. */
@RestControllerAdvice
public class ProblemHandler {

    private static final Logger log = LoggerFactory.getLogger(ProblemHandler.class);
    private final Problems problems;

    public ProblemHandler(Problems problems) {
        this.problems = problems;
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<ProblemDetail> api(ApiException e) {
        ResponseEntity.BodyBuilder response = ResponseEntity.status(e.status());
        if (e.retryAfter() != null) {
            response.header(HttpHeaders.RETRY_AFTER, String.valueOf(Math.max(1, e.retryAfter().toSeconds())));
        }
        String language = Languages.current();
        return response.body(problems.build(e.status(), e.code(), e.message(language), e.errors(language)));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ProblemDetail> invalidBody(MethodArgumentNotValidException e) {
        List<ApiException.FieldError> errors = e.getBindingResult().getFieldErrors().stream()
                .map(f -> new ApiException.FieldError(f.getField(), codeOf(f.getCode()), f.getDefaultMessage()))
                .toList();
        return validation(errors);
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    ResponseEntity<ProblemDetail> invalidParameters(HandlerMethodValidationException e) {
        List<ApiException.FieldError> errors = e.getParameterValidationResults().stream()
                .flatMap(r -> r.getResolvableErrors().stream()
                        .map(err -> new ApiException.FieldError(r.getMethodParameter().getParameterName(),
                                codeOf(err.getCodes() == null ? null : err.getCodes()[err.getCodes().length - 1]),
                                err.getDefaultMessage())))
                .toList();
        return validation(errors);
    }

    /** Contrainte posée sur un paramètre d'URL ou de requête (@Size sur ?invite=…, par exemple). */
    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<ProblemDetail> invalidConstraints(ConstraintViolationException e) {
        List<ApiException.FieldError> errors = e.getConstraintViolations().stream()
                .map(v -> {
                    String path = v.getPropertyPath().toString();
                    String field = path.substring(path.lastIndexOf('.') + 1);
                    String constraint = v.getConstraintDescriptor().getAnnotation().annotationType().getSimpleName();
                    return new ApiException.FieldError(field, codeOf(constraint), v.getMessage());
                })
                .toList();
        return validation(errors);
    }

    /** Requête mal formée : corps illisible, paramètre manquant ou du mauvais type, envoi de fichier tronqué. */
    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            ServletRequestBindingException.class, MultipartException.class, MissingServletRequestPartException.class})
    ResponseEntity<ProblemDetail> malformed(Exception e) {
        return of(HttpStatus.BAD_REQUEST, "MALFORMED_REQUEST", t("error.malformed"));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ProblemDetail> unsupportedType(HttpMediaTypeNotSupportedException e) {
        return of(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", t("error.malformed"));
    }

    @ExceptionHandler(HttpMediaTypeNotAcceptableException.class)
    ResponseEntity<ProblemDetail> notAcceptable(HttpMediaTypeNotAcceptableException e) {
        return ResponseEntity.status(HttpStatus.NOT_ACCEPTABLE).build();
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ProblemDetail> method(HttpRequestMethodNotSupportedException e) {
        return of(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", t("error.methodNotAllowed"));
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ProblemDetail> noRoute(NoResourceFoundException e) {
        return of(HttpStatus.NOT_FOUND, "NOT_FOUND", t("error.notFound"));
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ProblemDetail> denied(AccessDeniedException e) {
        return of(HttpStatus.FORBIDDEN, "FORBIDDEN", t("error.forbidden"));
    }

    @ExceptionHandler(org.springframework.web.multipart.MaxUploadSizeExceededException.class)
    ResponseEntity<ProblemDetail> tooLarge(org.springframework.web.multipart.MaxUploadSizeExceededException e) {
        return of(HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE", t("error.fileTooLarge"));
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    ResponseEntity<ProblemDetail> versionConflict(ObjectOptimisticLockingFailureException e) {
        return of(HttpStatus.CONFLICT, "VERSION_CONFLICT", t("error.versionConflict"));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<ProblemDetail> integrity(DataIntegrityViolationException e) {
        log.warn("Contrainte de base de données violée : {}", e.getMostSpecificCause().getMessage());
        return of(HttpStatus.CONFLICT, "CONFLICT", t("error.conflict"));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception e) {
        log.error("Erreur inattendue", e);
        return of(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", t("error.unexpected"));
    }

    private ResponseEntity<ProblemDetail> validation(List<ApiException.FieldError> errors) {
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT)
                .body(problems.build(HttpStatus.UNPROCESSABLE_CONTENT, "VALIDATION_FAILED",
                        t("error.invalid"), errors));
    }

    private ResponseEntity<ProblemDetail> of(HttpStatus status, String code, String title) {
        return ResponseEntity.status(status).body(problems.build(status, code, title, List.of()));
    }

    /** NotBlank → NOT_BLANK, Size → SIZE… */
    private static String codeOf(String constraint) {
        if (constraint == null) return "INVALID";
        return constraint.replaceAll("([a-z])([A-Z])", "$1_$2").toUpperCase();
    }
}
