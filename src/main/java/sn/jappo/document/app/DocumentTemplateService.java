package sn.jappo.document.app;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.document.domain.DocumentTemplate;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Modèles de documents : lecture seule (ils sont créés par migration). */
@Service
public class DocumentTemplateService {

    private final DocumentTemplate.Repository templates;

    public DocumentTemplateService(DocumentTemplate.Repository templates) {
        this.templates = templates;
    }

    @Transactional(readOnly = true)
    public List<DocumentTemplate> list() {
        return templates.findAllByOrderByNameAsc();
    }

    @Transactional(readOnly = true)
    public Optional<DocumentTemplate> find(UUID id) {
        return templates.findById(id);
    }

    @Transactional(readOnly = true)
    public Optional<DocumentTemplate> findByCode(String code) {
        return templates.findByCode(code);
    }
}
