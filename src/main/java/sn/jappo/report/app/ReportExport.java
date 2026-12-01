package sn.jappo.report.app;

import sn.jappo.cohort.domain.Enrollment;
import sn.jappo.meeting.domain.Meeting;
import sn.jappo.report.app.ReportService.MeetingRow;
import sn.jappo.report.app.ReportService.ProjectRow;
import sn.jappo.report.app.ReportService.Report;
import sn.jappo.report.app.ReportService.StepRow;
import sn.jappo.report.app.ReportService.Summary;
import sn.jappo.shared.export.Csv;
import sn.jappo.shared.export.Xlsx;
import sn.jappo.shared.export.Xlsx.Column;
import sn.jappo.shared.export.Xlsx.Percent;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Mise en forme d'un rapport : classeur Excel (Synthèse, Projets, Séances, Étapes) ou CSV (la
 * liste des projets, celle qu'on retravaille le plus). Libellés en français, prêts à transmettre.
 */
public final class ReportExport {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("d MMMM yyyy 'à' HH'h'mm", Locale.FRENCH);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.FRENCH);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH'h'mm");

    private static final List<Column> PROJECT_COLUMNS = List.of(
            new Column("Cohorte", 18), new Column("Projet", 26), new Column("Porteurs", 30), new Column("Secteur", 18),
            new Column("Ville", 14), new Column("Statut", 14), new Column("Entrée", 12), new Column("Sortie", 12),
            new Column("Motif de sortie", 28), new Column("Avancement", 12), new Column("Activités faites", 16),
            new Column("Activités requises", 17), new Column("Étape en cours", 24), new Column("Activités en retard", 18),
            new Column("Livrables attendus", 18), new Column("Livrables rendus", 16), new Column("Livrables validés", 16),
            new Column("Séances (invité)", 16), new Column("Séances (présent)", 17));

    private ReportExport() {
    }

    public static byte[] xlsx(Report r) {
        return xlsx(r, null);
    }

    /** Avec la synthèse rédigée (relue par la personne) en première feuille, si elle est donnée. */
    public static byte[] xlsx(Report r, String narrative) {
        List<Xlsx.Sheet> sheets = new ArrayList<>();
        if (narrative != null && !narrative.isBlank()) {
            List<List<Object>> rows = new ArrayList<>();
            rows.add(List.of(new Xlsx.Bold("Synthèse · " + r.title())));
            rows.add(List.of());
            for (String paragraph : narrative.strip().split("\\n\\s*\\n")) {
                rows.add(List.of(new Xlsx.Paragraph(paragraph.strip().replaceAll("\\s*\\n\\s*", " "))));
                rows.add(List.of());
            }
            sheets.add(new Xlsx.Sheet("Synthèse rédigée", List.of(new Column("", 110)), rows, false));
        }
        sheets.addAll(sheets(r));
        return Xlsx.write(sheets);
    }

    private static List<Xlsx.Sheet> sheets(Report r) {
        return List.of(
                new Xlsx.Sheet("Synthèse", List.of(new Column("", 42), new Column("", 48)), summaryRows(r), false),
                new Xlsx.Sheet("Projets", PROJECT_COLUMNS, r.projects().stream().map(ReportExport::projectRow).toList()),
                new Xlsx.Sheet("Séances", List.of(new Column("Cohorte", 18), new Column("Date", 12), new Column("Heure", 8),
                        new Column("Séance", 32), new Column("Format", 12), new Column("Durée (min)", 12), new Column("Projet", 22),
                        new Column("Animée par", 22), new Column("Attendus", 10), new Column("Présents", 10), new Column("Présence", 10)),
                        r.meetings().stream().map(m -> meetingRow(r, m)).toList()),
                new Xlsx.Sheet("Étapes", List.of(new Column("Étape", 32), new Column("Projets en cours à cette étape", 28),
                        new Column("Projets qui l'ont franchie", 26)),
                        r.steps().stream().map(ReportExport::stepRow).toList()));
    }

    public static byte[] csv(Report r) {
        return Csv.write(PROJECT_COLUMNS.stream().map(Column::title).toList(), r.projects().stream().map(ReportExport::projectRow).toList());
    }

    /** « rapport-cohorte-2026-b-2026-11-30 » : sans accents ni espaces. */
    public static String fileName(Report r, LocalDate today, String extension) {
        String slug = Normalizer.normalize(r.title(), Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        return "rapport-" + (slug.isEmpty() ? "jappo" : slug) + "-" + today + "." + extension;
    }

    private static List<List<Object>> summaryRows(Report r) {
        Summary s = r.summary();
        List<List<Object>> rows = new ArrayList<>();
        rows.add(row("Rapport", new Xlsx.Bold(r.title())));
        rows.add(row("Programme", r.program().getTitle()));
        rows.add(row("Cohortes", String.join(", ", r.cohorts().stream().map(c -> c.getName()).toList())));
        rows.add(row("Coachs", String.join(", ", r.facilitators().values().stream().flatMap(List::stream).distinct().toList())));
        rows.add(row("Période", "Du " + DAY.format(r.periodStart()) + " au " + DAY.format(r.periodEnd())));
        rows.add(row("Établi le", STAMP.format(r.generatedAt().atZone(r.zone()))));
        rows.add(List.of());
        rows.add(List.of(new Xlsx.Bold("Projets")));
        rows.add(row("Projets suivis", s.projects()));
        rows.add(row("En cours", s.inProgress()));
        rows.add(row("Terminés", s.completed()));
        rows.add(row("Terminés et promus au programme suivant", s.promoted()));
        rows.add(row("À revoir", s.onHold()));
        rows.add(row("Abandonnés", s.dropped()));
        rows.add(row("Avancement moyen des projets en cours", s.averageProgress() == null ? null : new Percent(s.averageProgress())));
        rows.add(row("Projets en cours avec du retard", s.lateProjects()));
        rows.add(List.of());
        rows.add(List.of(new Xlsx.Bold("Livrables")));
        rows.add(row("Attendus", s.deliverablesExpected()));
        rows.add(row("Rendus", s.deliverablesSubmitted()));
        rows.add(row("Validés", s.deliverablesApproved()));
        rows.add(List.of());
        rows.add(List.of(new Xlsx.Bold("Séances")));
        rows.add(row("Séances tenues", s.meetingsHeld()));
        rows.add(row("Heures d'accompagnement collectif", s.meetingHours()));
        rows.add(row("Taux de présence", s.attendanceRate() == null ? null : new Percent(s.attendanceRate())));
        return rows;
    }

    private static List<Object> projectRow(ProjectRow p) {
        return Arrays.asList(p.cohortName(), p.projectName(), String.join(", ", p.holders()), p.sector(), p.city(), status(p.status()),
                p.startedOn(), p.endedOn(), p.outcomeReason(), new Percent(p.progress()), p.done(), p.required(),
                p.currentStep() == null ? (p.status() == Enrollment.Status.IN_PROGRESS ? "Parcours terminé" : null) : p.currentStep(),
                p.lateActivities(), p.deliverablesExpected(), p.deliverablesSubmitted(), p.deliverablesApproved(),
                p.meetingsInvited(), p.meetingsAttended());
    }

    private static List<Object> meetingRow(Report r, MeetingRow m) {
        var at = m.startsAt().atZone(r.zone());
        return Arrays.asList(m.cohortName(), at.toLocalDate(), TIME.format(at), m.title(),
                m.mode() == Meeting.Mode.ONLINE ? "En visio" : "En présentiel", m.durationMinutes(), m.projectName(), m.host(),
                m.invited(), m.present(), m.attendanceRate() == null ? null : new Percent(m.attendanceRate()));
    }

    private static List<Object> stepRow(StepRow s) {
        return Arrays.asList(s.title(), s.current(), s.passed());
    }

    private static List<Object> row(String label, Object value) {
        return Arrays.asList(label, value);
    }

    static String status(Enrollment.Status status) {
        return switch (status) {
            case IN_PROGRESS -> "En cours";
            case COMPLETED -> "Terminé";
            case PROMOTED -> "Terminé · promu";
            case ON_HOLD -> "À revoir";
            case DROPPED -> "Abandonné";
        };
    }
}
