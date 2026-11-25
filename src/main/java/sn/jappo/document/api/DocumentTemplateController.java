package sn.jappo.document.api;

import io.swagger.v3.oas.annotations.Operation;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.document.app.DocumentTemplateService;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

/** Modèles de documents (docs/api.md, § 8.1) : toute personne connectée. */
@RestController
@RequestMapping("/api/v1/document-templates")
public class DocumentTemplateController {

    public record DocumentTemplateResponse(UUID id, String code, String name, String description, JsonNode definition,
                                           int definitionVersion) {
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final DocumentTemplateService templates;

    public DocumentTemplateController(DocumentTemplateService templates) {
        this.templates = templates;
    }

    @Operation(summary = "Modèles de documents", description = "BMC, business plan, pitch deck, avec la liste de leurs blocs.")
    @GetMapping
    public List<DocumentTemplateResponse> list() {
        return templates.list().stream()
                .map(t -> new DocumentTemplateResponse(t.getId(), t.getCode(), t.getName(), t.getDescription(),
                        JSON.readTree(t.getDefinition()), t.getDefinitionVersion()))
                .toList();
    }
}
