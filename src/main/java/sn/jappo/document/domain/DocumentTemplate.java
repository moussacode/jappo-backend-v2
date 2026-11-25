package sn.jappo.document.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.jpa.repository.JpaRepository;
import sn.jappo.shared.domain.BaseEntity;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Modèle de document (Business Model Canvas, business plan, pitch deck), commun à toutes les
 * structures. Créés par migration (V2) ; la définition décrit les blocs à remplir.
 */
@Entity
@Table(name = "document_template")
public class DocumentTemplate extends BaseEntity {

    @Column(nullable = false, length = 50)
    private String code;

    @Column(nullable = false, length = 100)
    private String name;

    @Column(length = 1000)
    private String description;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "json")
    private String definition;

    @Column(name = "definition_version", nullable = false)
    private int definitionVersion;

    protected DocumentTemplate() {
    }

    public String getCode() { return code; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public String getDefinition() { return definition; }
    public int getDefinitionVersion() { return definitionVersion; }

    public interface Repository extends JpaRepository<DocumentTemplate, UUID> {
        List<DocumentTemplate> findAllByOrderByNameAsc();

        Optional<DocumentTemplate> findByCode(String code);
    }
}
