package sn.jappo.report.app;

import sn.jappo.cohort.domain.Enrollment;
import sn.jappo.meeting.domain.Meeting;
import sn.jappo.report.app.ReportService.MeetingRow;
import sn.jappo.report.app.ReportService.ProjectRow;
import sn.jappo.report.app.ReportService.Report;
import sn.jappo.report.app.ReportService.StepRow;
import sn.jappo.report.app.ReportService.Summary;
import sn.jappo.shared.export.Csv;
import sn.jappo.shared.export.Xlsx.Column;
import sn.jappo.shared.export.Xlsx.Percent;
import sn.jappo.shared.export.Xlsx;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import sn.jappo.shared.i18n.Messages;
import sn.jappo.shared.i18n.Moment;
import sn.jappo.shared.i18n.Languages;

/**
 * Mise en forme d'un rapport : classeur Excel (Synthèse, Projets, Séances, Étapes) ou CSV (la
 * liste des projets, celle qu'on retravaille le plus). Libellés dans la langue de la personne, prêts à transmettre.
 */
public final class ReportExport {

    private static List<Column> projectColumns() {
        return List.of(
            new Column("report.export.col.cohort", 18), new Column("report.export.col.project", 26), new Column("report.export.col.holders", 30), new Column("report.export.col.sector", 18),
            new Column("report.export.col.city", 14), new Column("report.export.col.status", 14), new Column("report.export.col.startedOn", 12), new Column("report.export.col.endedOn", 12),
            new Column("report.export.col.outcomeReason", 28), new Column("report.export.col.progress", 12), new Column("report.export.col.done", 16),
            new Column("report.export.col.required", 17), new Column("report.export.col.currentStep", 24), new Column("report.export.col.late", 18),
            new Column("report.export.col.deliverablesExpected", 18), new Column("report.export.col.deliverablesSubmitted", 16), new Column("report.export.col.deliverablesApproved", 16),
            new Column("report.export.col.meetingsInvited", 16), new Column("report.export.col.meetingsAttended", 17)).stream().map(ReportExport::col).toList();
    }

    /** En-tête de colonne : sa clé, rendue dans la langue de la requête. */
    private static Column col(Column c) {
        return c.title().isEmpty() ? c : new Column(Messages.t(c.title()), c.width());
    }

    private static List<Column> cols(Column... columns) {
        return Arrays.stream(columns).map(ReportExport::col).toList();
    }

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
            rows.add(List.of(new Xlsx.Bold(Messages.t("report.export.narrativeTitle", "title", r.title()))));
            rows.add(List.of());
            for (String paragraph : narrative.strip().split("\\n\\s*\\n")) {
                rows.add(List.of(new Xlsx.Paragraph(paragraph.strip().replaceAll("\\s*\\n\\s*", " "))));
                rows.add(List.of());
            }
            sheets.add(new Xlsx.Sheet(Messages.t("report.export.sheet.narrative"), List.of(new Column("", 110)), rows, false));
        }
        sheets.addAll(sheets(r));
        return Xlsx.write(sheets);
    }

    private static List<Xlsx.Sheet> sheets(Report r) {
        return List.of(
                new Xlsx.Sheet(Messages.t("report.export.sheet.summary"), List.of(new Column("", 42), new Column("", 48)), summaryRows(r), false),
                new Xlsx.Sheet(Messages.t("report.export.sheet.projects"), projectColumns(), r.projects().stream().map(ReportExport::projectRow).toList()),
                new Xlsx.Sheet(Messages.t("report.export.sheet.meetings"), cols(new Column("report.export.col.cohort", 18), new Column("report.export.col.date", 12), new Column("report.export.col.time", 8),
                        new Column("report.export.col.meeting", 32), new Column("report.export.col.format", 12), new Column("report.export.col.duration", 12), new Column("report.export.col.project", 22),
                        new Column("report.export.col.host", 22), new Column("report.export.expected", 10), new Column("report.export.col.present", 10), new Column("report.export.col.attendance", 10)),
                        r.meetings().stream().map(m -> meetingRow(r, m)).toList()),
                new Xlsx.Sheet(Messages.t("report.export.sheet.steps"), cols(new Column("report.export.col.step", 32), new Column("report.export.col.stepCurrent", 28),
                        new Column("report.export.col.stepPassed", 26)),
                        r.steps().stream().map(ReportExport::stepRow).toList()));
    }

    public static byte[] csv(Report r) {
        return Csv.write(projectColumns().stream().map(Column::title).toList(), r.projects().stream().map(ReportExport::projectRow).toList());
    }

    /** « rapport-cohorte-2026-b-2026-11-30 » : sans accents ni espaces. */
    public static String fileName(Report r, LocalDate today, String extension) {
        String slug = Normalizer.normalize(r.title(), Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", "");
        return Messages.t("report.export.fileName") + "-" + (slug.isEmpty() ? "jappo" : slug) + "-" + today + "." + extension;
    }

    private static List<List<Object>> summaryRows(Report r) {
        Summary s = r.summary();
        List<List<Object>> rows = new ArrayList<>();
        rows.add(row("report.export.report", new Xlsx.Bold(r.title())));
        rows.add(row("report.export.program", r.program().getTitle()));
        rows.add(row("report.export.cohorts", String.join(", ", r.cohorts().stream().map(c -> c.getName()).toList())));
        rows.add(row("report.export.coaches", String.join(", ", r.facilitators().values().stream().flatMap(List::stream).distinct().toList())));
        String lang = Languages.current();
        rows.add(row("report.export.period", Messages.t("report.export.periodRange",
                "start", Moment.of(r.periodStart(), "long"), "end", Moment.of(r.periodEnd(), "long"))));
        rows.add(row("report.export.generatedAt", Messages.date(lang, r.generatedAt(), r.zone(), "stamp")));
        rows.add(List.of());
        rows.add(List.of(new Xlsx.Bold(Messages.t("report.export.sheet.projects"))));
        rows.add(row("report.export.projectsFollowed", s.projects()));
        rows.add(row("status.enrollment.inProgress", s.inProgress()));
        rows.add(row("report.export.completedCount", s.completed()));
        rows.add(row("report.export.promotedCount", s.promoted()));
        rows.add(row("status.enrollment.onHold", s.onHold()));
        rows.add(row("report.export.droppedCount", s.dropped()));
        rows.add(row("report.export.averageProgress", s.averageProgress() == null ? null : new Percent(s.averageProgress())));
        rows.add(row("report.export.lateProjects", s.lateProjects()));
        rows.add(List.of());
        rows.add(List.of(new Xlsx.Bold(Messages.t("report.export.deliverables"))));
        rows.add(row("report.export.expected", s.deliverablesExpected()));
        rows.add(row("report.export.submitted", s.deliverablesSubmitted()));
        rows.add(row("report.export.approved", s.deliverablesApproved()));
        rows.add(List.of());
        rows.add(List.of(new Xlsx.Bold(Messages.t("report.export.sheet.meetings"))));
        rows.add(row("report.export.meetingsHeld", s.meetingsHeld()));
        rows.add(row("report.export.meetingHours", s.meetingHours()));
        rows.add(row("report.export.attendanceRate", s.attendanceRate() == null ? null : new Percent(s.attendanceRate())));
        return rows;
    }

    private static List<Object> projectRow(ProjectRow p) {
        return Arrays.asList(p.cohortName(), p.projectName(), String.join(", ", p.holders()), p.sector(), p.city(), status(Languages.current(), p.status()),
                p.startedOn(), p.endedOn(), p.outcomeReason(), new Percent(p.progress()), p.done(), p.required(),
                p.currentStep() == null ? (p.status() == Enrollment.Status.IN_PROGRESS ? Messages.t("report.export.journeyFinished") : null) : p.currentStep(),
                p.lateActivities(), p.deliverablesExpected(), p.deliverablesSubmitted(), p.deliverablesApproved(),
                p.meetingsInvited(), p.meetingsAttended());
    }

    private static List<Object> meetingRow(Report r, MeetingRow m) {
        var at = m.startsAt().atZone(r.zone());
        return Arrays.asList(m.cohortName(), at.toLocalDate(), Messages.date(Languages.current(), at, "time"), m.title(),
                Messages.t(m.mode() == Meeting.Mode.ONLINE ? "report.export.online" : "report.export.inPerson"), m.durationMinutes(), m.projectName(), m.host(),
                m.invited(), m.present(), m.attendanceRate() == null ? null : new Percent(m.attendanceRate()));
    }

    private static List<Object> stepRow(StepRow s) {
        return Arrays.asList(s.title(), s.current(), s.passed());
    }

    /** Ligne de la synthèse : libellé (clé) et valeur. */
    private static List<Object> row(String label, Object value) {
        return Arrays.asList(Messages.t(label), value);
    }

    static String status(String language, Enrollment.Status status) {
        return Messages.in(language, switch (status) {
            case IN_PROGRESS -> "status.enrollment.inProgress";
            case COMPLETED -> "status.enrollment.completed";
            case PROMOTED -> "report.export.promoted";
            case ON_HOLD -> "status.enrollment.onHold";
            case DROPPED -> "status.enrollment.dropped";
        });
    }
}
