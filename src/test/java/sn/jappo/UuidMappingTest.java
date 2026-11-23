package sn.jappo;

import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.metamodel.Attribute;
import jakarta.persistence.metamodel.EntityType;
import org.hibernate.engine.spi.SessionFactoryImplementor;
import org.hibernate.persister.entity.AbstractEntityPersister;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import sn.jappo.support.IntegrationTest;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Un seul mapping pour les identifiants : UUID côté Java, BINARY(16) en base
 * (docs/modele-donnees.md, § 14). L'ancien bug (identifiant String en varchar(36)) ne doit pas revenir.
 */
class UuidMappingTest extends IntegrationTest {

    @Autowired
    EntityManagerFactory emf;
    @Autowired
    JdbcTemplate jdbc;

    @Test
    void identifiants_et_references_sont_des_uuid_en_binary_16() {
        SessionFactoryImplementor sf = emf.unwrap(SessionFactoryImplementor.class);
        List<String> failures = new ArrayList<>();
        for (EntityType<?> entity : emf.getMetamodel().getEntities()) {
            AbstractEntityPersister persister = (AbstractEntityPersister)
                    sf.getMappingMetamodel().getEntityDescriptor(entity.getJavaType());
            String table = persister.getTableName();
            for (Attribute<?, ?> attribute : entity.getAttributes()) {
                String name = attribute.getName();
                boolean idLike = name.equals("id") || name.endsWith("Id") || name.equals("createdBy");
                if (!idLike) continue;
                if (attribute.getJavaType() != UUID.class) {
                    failures.add(entity.getName() + "." + name + " est " + attribute.getJavaType().getSimpleName() + " (UUID attendu)");
                    continue;
                }
                String column = persister.getPropertyColumnNames(name).length > 0 ? persister.getPropertyColumnNames(name)[0]
                        : persister.getIdentifierColumnNames()[0];
                Map<String, Object> type = jdbc.queryForMap("""
                        select data_type, character_octet_length from information_schema.columns
                        where table_schema = database() and table_name = ? and column_name = ?""", table, column);
                if (!"binary".equalsIgnoreCase(String.valueOf(type.get("DATA_TYPE")))
                        || ((Number) type.get("CHARACTER_OCTET_LENGTH")).intValue() != 16) {
                    failures.add(table + "." + column + " est " + type + " (binary(16) attendu)");
                }
            }
        }
        assertThat(failures).isEmpty();
        assertThat(emf.getMetamodel().getEntities()).isNotEmpty();
    }
}
