package sn.jappo;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.validation.Valid;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.shared.domain.BaseEntity;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.tenant.SystemScope;

import java.util.Arrays;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.fields;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

/** Règles d'architecture (docs/api.md, § 11 ; docs/modele-donnees.md, § 14 et 15). */
class ArchitectureTest {

    private static JavaClasses classes;

    @BeforeAll
    static void load() {
        classes = new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS).importPackages("sn.jappo");
    }

    @Test
    void toute_entite_herite_de_la_classe_de_base() {
        classes().that().areAnnotatedWith(Entity.class).should().beAssignableTo(BaseEntity.class).check(classes);
    }

    @Test
    void seule_la_classe_de_base_declare_un_identifiant() {
        fields().that().areAnnotatedWith(Id.class).should().beDeclaredIn(BaseEntity.class).check(classes);
    }

    @Test
    void les_controleurs_n_accedent_pas_aux_depots() {
        noClasses().that().areAnnotatedWith(RestController.class)
                .should().dependOnClassesThat().areAssignableTo(Repository.class).check(classes);
    }

    @Test
    void toute_route_de_structure_porte_authorize() {
        DescribedPredicate<JavaClass> organizationController = DescribedPredicate.describe("contrôleurs de structure",
                c -> c.isAnnotatedWith(RestController.class) && c.isAnnotatedWith(RequestMapping.class)
                        && Arrays.stream(c.getAnnotationOfType(RequestMapping.class).value()).anyMatch(p -> p.startsWith("/api/v1/orgs/")));
        methods().that().areDeclaredInClassesThat(organizationController)
                .and().arePublic()
                .should().beAnnotatedWith(Authorize.class)
                .check(classes);
    }

    @Test
    void tout_corps_de_requete_est_valide() {
        methods().that().areDeclaredInClassesThat().areAnnotatedWith(RestController.class)
                .should(new ArchCondition<>("valider chaque @RequestBody avec @Valid") {
                    @Override
                    public void check(JavaMethod method, ConditionEvents events) {
                        method.getParameters().stream()
                                .filter(p -> p.isAnnotatedWith(RequestBody.class) && !p.isAnnotatedWith(Valid.class))
                                .forEach(p -> events.add(SimpleConditionEvent.violated(method, method.getFullName() + " : @RequestBody sans @Valid")));
                    }
                }).check(classes);
    }

    @Test
    void sql_natif_seulement_dans_les_paquets_de_lecture() {
        methods().that().areAnnotatedWith(Query.class)
                .should(new ArchCondition<>("n'utiliser le SQL natif que dans un paquet « read »") {
                    @Override
                    public void check(JavaMethod method, ConditionEvents events) {
                        boolean nativeQuery = method.getAnnotationOfType(Query.class).nativeQuery();
                        if (nativeQuery && !method.getOwner().getPackageName().contains(".read")) {
                            events.add(SimpleConditionEvent.violated(method, method.getFullName() + " : SQL natif hors d'un paquet read"));
                        }
                    }
                }).check(classes);
    }

    @Test
    void acces_sans_filtre_de_structure_limite() {
        noClasses().that().doNotHaveSimpleName("MembershipsForAccount")
                .and().doNotHaveSimpleName("InvitationService")
                .and().doNotHaveSimpleName("MeetingGuestService")
                .and().doNotHaveSimpleName("SystemScope")
                .should().dependOnClassesThat().areAssignableTo(SystemScope.class)
                .check(classes);
    }

    /**
     * Les modules (sous-paquets directs de sn.jappo, comme les définit Spring Modulith) ne forment
     * aucun cycle : chacun s'appuie sur ceux du dessous, jamais sur ceux du dessus.
     */
    @Test
    void aucun_cycle_entre_modules() {
        slices().matching("sn.jappo.(*)..").should().beFreeOfCycles().check(classes);
    }
}
