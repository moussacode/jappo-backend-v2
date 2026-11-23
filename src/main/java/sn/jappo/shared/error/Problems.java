package sn.jappo.shared.error;

import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;
import sn.jappo.shared.config.AppProperties;

import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Fabrique du format d'erreur unique (Problem Details, RFC 9457), utilisée par le
 * gestionnaire des contrôleurs et par les filtres de sécurité.
 */
@Component
public class Problems {

    private final String errorBaseUrl;

    public Problems(AppProperties properties) {
        this.errorBaseUrl = properties.errorBaseUrl();
    }

    public ProblemDetail build(HttpStatus status, String code, String title, List<ApiException.FieldError> errors) {
        ProblemDetail problem = ProblemDetail.forStatus(status);
        problem.setType(errorBaseUrl.isEmpty()
                ? URI.create("about:blank")
                : URI.create(errorBaseUrl.replaceAll("/+$", "") + "/" + code.toLowerCase(Locale.ROOT).replace('_', '-')));
        problem.setTitle(title);
        problem.setProperty("code", code);
        if (errors != null && !errors.isEmpty()) problem.setProperty("errors", errors);
        String traceId = MDC.get(TraceIdFilter.MDC_KEY);
        if (traceId != null) problem.setProperty("traceId", traceId);
        return problem;
    }

    /** Écrit une erreur depuis un filtre (hors contrôleur). */
    public void write(HttpServletResponse response, HttpStatus status, String code, String title) throws IOException {
        ProblemDetail problem = build(status, code, title, List.of());
        response.setStatus(status.value());
        response.setContentType("application/problem+json;charset=UTF-8");
        StringBuilder json = new StringBuilder("{");
        appendField(json, "type", problem.getType().toString()).append(',');
        appendField(json, "title", title).append(',');
        json.append("\"status\":").append(status.value()).append(',');
        appendField(json, "code", code);
        Map<String, Object> props = problem.getProperties();
        if (props != null && props.get("traceId") != null) {
            json.append(',');
            appendField(json, "traceId", props.get("traceId").toString());
        }
        response.getWriter().write(json.append('}').toString());
    }

    private static StringBuilder appendField(StringBuilder json, String name, String value) {
        json.append('"').append(name).append("\":\"");
        for (char c : value.toCharArray()) {
            switch (c) {
                case '"' -> json.append("\\\"");
                case '\\' -> json.append("\\\\");
                case '\n' -> json.append("\\n");
                case '\r' -> json.append("\\r");
                case '\t' -> json.append("\\t");
                default -> {
                    if (c < 0x20) json.append(String.format("\\u%04x", (int) c));
                    else json.append(c);
                }
            }
        }
        return json.append('"');
    }
}
