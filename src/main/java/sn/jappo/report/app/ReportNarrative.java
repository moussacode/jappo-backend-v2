package sn.jappo.report.app;

import org.springframework.stereotype.Component;
import sn.jappo.assistant.app.LlmClient;
import sn.jappo.report.app.ReportService.MeetingRow;
import sn.jappo.report.app.ReportService.ProjectRow;
import sn.jappo.report.app.ReportService.Report;
import sn.jappo.report.app.ReportService.StepRow;
import sn.jappo.report.app.ReportService.Summary;

import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import sn.jappo.shared.i18n.Languages;

/**
 * La synthèse rédigée d'un rapport, pour un bailleur (docs/api.md, § 8.14) : quelques paragraphes
 * clairs, écrits par l'assistant à partir des seuls chiffres du rapport. La personne la relit et la
 * modifie avant de l'ajouter au classeur Excel.
 */
@Component
public class ReportNarrative {

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.FRENCH);

    private static final String PROMPT = """
            Tu rédiges la synthèse d'un rapport d'activité d'une structure d'accompagnement
            d'entrepreneurs (incubateur, programme), destiné à un bailleur de fonds.

            RÈGLES :
            - Utilise UNIQUEMENT les chiffres et les faits des données ci-dessous. N'invente rien : ni
              chiffre, ni résultat économique, ni témoignage. Si une donnée manque, n'en parle pas.
            - Ne généralise jamais à tous les projets une information donnée pour un seul (une ville,
              un secteur…) : une information absente pour un projet est inconnue. Ne cite pas de pays
              ni de région qui ne figure pas dans les données.
            - Pour la suite, ne présente aucune action comme décidée ou programmée si elle n'est pas
              dans les données : formule des pistes (« il conviendra de… », « l'accent pourra être mis sur… »).
            - Ton professionnel, factuel et positif sans exagération ; dans la langue demandée ci-dessous ; à la troisième
              personne (« la cohorte », « les porteurs de projet »).
            - 4 à 6 paragraphes courts, dans cet ordre : périmètre et période ; résultats des projets
              (nombre, issues, avancement) ; livrables ; accompagnement collectif (séances, heures,
              présence) ; points d'attention (retards, abandons) ; suite du programme.
            - Chaque paragraphe commence par un titre court suivi de « : » (ex. « Accompagnement : … »).
            - TEXTE BRUT : pas de Markdown, pas d'astérisques ni de dièses, pas de liste à puces.
              Paragraphes séparés par une ligne vide. 250 à 400 mots.
            """;

    private final LlmClient llm;

    public ReportNarrative(LlmClient llm) {
        this.llm = llm;
    }

    /** Rédige la synthèse ; le texte arrive au fil de l'eau. Hors transaction : le rapport est déjà calculé. */
    public String write(Report report, String language, Consumer<String> onDelta) {
        String prompt = PROMPT + "\nLANGUE : rédige toute la synthèse en " + Languages.name(language) + " (titres de paragraphe compris).\n";
        return llm.stream(List.of(new LlmClient.Message("system", prompt), new LlmClient.Message("user", data(report))), 0.3, onDelta)
                .replaceAll("(?s)<think>.*?</think>", "").replace("**", "").strip();
    }

    /** Les données du rapport, lisibles par le modèle. */
    static String data(Report r) {
        Summary s = r.summary();
        StringBuilder b = new StringBuilder("DONNÉES DU RAPPORT\n\n");
        b.append("Rapport : ").append(r.title()).append(" (programme ").append(r.program().getTitle()).append(")\n");
        b.append("Période : du ").append(DAY.format(r.periodStart())).append(" au ").append(DAY.format(r.periodEnd())).append('\n');
        r.cohorts().forEach(c -> b.append("Cohorte ").append(c.getName()).append(" : du ").append(DAY.format(c.getStartDate()))
                .append(" au ").append(DAY.format(c.getPlannedEndDate())).append(", coachs : ")
                .append(String.join(", ", r.facilitators().getOrDefault(c.getId(), List.of()))).append('\n'));
        b.append("\nProjets suivis : ").append(s.projects()).append(" (en cours ").append(s.inProgress()).append(", terminés ")
                .append(s.completed()).append(", terminés et promus au programme suivant ").append(s.promoted()).append(", à revoir ")
                .append(s.onHold()).append(", abandonnés ").append(s.dropped()).append(")\n");
        if (s.averageProgress() != null) b.append("Avancement moyen des projets en cours : ").append(s.averageProgress()).append(" %\n");
        b.append("Projets en cours avec des activités en retard : ").append(s.lateProjects()).append('\n');
        b.append("Livrables : ").append(s.deliverablesExpected()).append(" attendus, ").append(s.deliverablesSubmitted()).append(" rendus, ")
                .append(s.deliverablesApproved()).append(" validés\n");
        b.append("Séances collectives tenues : ").append(s.meetingsHeld()).append(", soit ").append(s.meetingHours())
                .append(" h d'accompagnement");
        if (s.attendanceRate() != null) b.append(", taux de présence ").append(s.attendanceRate()).append(" %");
        b.append("\n\nProjets :\n");
        for (ProjectRow p : r.projects()) {
            b.append("- ").append(p.projectName());
            b.append(" (secteur ").append(p.sector() == null ? "non renseigné" : p.sector())
                    .append(", ville ").append(p.city() == null ? "non renseignée" : p.city()).append(')');
            b.append(" : ").append(ReportExport.status(Languages.DEFAULT, p.status())).append(", avancement ").append(p.progress()).append(" %");
            if (p.currentStep() != null) b.append(", étape « ").append(p.currentStep()).append(" »");
            b.append(", livrables validés ").append(p.deliverablesApproved()).append('/').append(p.deliverablesExpected());
            if (p.meetingsInvited() > 0) b.append(", présent à ").append(p.meetingsAttended()).append(" séance(s) sur ").append(p.meetingsInvited());
            if (p.outcomeReason() != null) b.append(", motif de sortie : ").append(p.outcomeReason());
            b.append('\n');
        }
        if (!r.meetings().isEmpty()) {
            b.append("\nSéances tenues :\n");
            for (MeetingRow m : r.meetings()) {
                b.append("- ").append(m.title()).append(", ").append(DAY.format(m.startsAt().atZone(r.zone()))).append(", ")
                        .append(m.durationMinutes()).append(" min, ").append(m.present()).append(" présents sur ").append(m.invited()).append('\n');
            }
        }
        if (!r.steps().isEmpty()) {
            b.append("\nParcours (étapes) :\n");
            for (StepRow st : r.steps()) {
                b.append("- ").append(st.title()).append(" : ").append(st.current()).append(" projet(s) en cours à cette étape, ")
                        .append(st.passed()).append(" l'ont franchie\n");
            }
        }
        return b.toString();
    }
}
