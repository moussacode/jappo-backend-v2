package sn.jappo.helpdesk.app;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import sn.jappo.helpdesk.domain.SupportMessage;
import sn.jappo.helpdesk.domain.SupportRepositories.SupportMessageRepository;
import sn.jappo.helpdesk.domain.SupportRepositories.SupportRequestRepository;
import sn.jappo.helpdesk.domain.SupportRequest;
import sn.jappo.helpdesk.domain.SupportRequest.Category;
import sn.jappo.helpdesk.domain.SupportRequest.Status;
import sn.jappo.helpdesk.read.HelpdeskReads;
import sn.jappo.helpdesk.read.HelpdeskReads.Person;
import sn.jappo.shared.config.AppProperties;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.i18n.Languages;
import sn.jappo.shared.i18n.Messages;
import sn.jappo.shared.mail.MailText;
import sn.jappo.shared.mail.Mailer;
import sn.jappo.shared.ratelimit.RateLimiter;
import sn.jappo.shared.security.AuthUser;

import java.time.Clock;
import java.time.Duration;
import java.util.UUID;

/**
 * Demandes d'aide (étape 40). Une personne connectée écrit depuis l'application ; sans compte,
 * depuis la page de connexion (réponses par email). Seule l'équipe de la plateforme les traite :
 * elle répond, ajoute des notes internes, s'attribue la demande et change son état.
 */
@Service
public class HelpdeskService {

    /** Ce que la personne décrit, et le contexte que l'écran ajoute tout seul. */
    public record NewRequest(Category category, String subject, String description, UUID organizationId, String pageUrl,
                             String userAgent) {
    }

    private final SupportRequestRepository requests;
    private final SupportMessageRepository messages;
    private final HelpdeskReads reads;
    private final Mailer mailer;
    private final RateLimiter rateLimiter;
    private final AppProperties properties;
    private final Clock clock;

    public HelpdeskService(SupportRequestRepository requests, SupportMessageRepository messages, HelpdeskReads reads,
                           Mailer mailer, RateLimiter rateLimiter, AppProperties properties, Clock clock) {
        this.requests = requests;
        this.messages = messages;
        this.reads = reads;
        this.mailer = mailer;
        this.rateLimiter = rateLimiter;
        this.properties = properties;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ côté personne

    @Transactional
    public UUID create(AuthUser user, NewRequest body) {
        rateLimiter.check("support:user:" + user.id(), 10, Duration.ofHours(1));
        Person person = reads.person(user.id()).orElseThrow(ApiException::notFound);
        SupportRequest request = requests.save(new SupportRequest(person.id(), person.email(), person.fullName(),
                Languages.orDefault(person.locale()), body.organizationId(), body.category(), body.subject().trim(),
                body.pageUrl(), body.userAgent(), clock.instant()));
        messages.save(new SupportMessage(request.getId(), person.id(), false, false, body.description().trim()));
        notifyStaffNew(request);
        return request.getId();
    }

    /** Sans compte, depuis la page de connexion : limité par adresse IP et par email. */
    @Transactional
    public UUID createAsGuest(String name, String email, String locale, NewRequest body, String ip) {
        String normalized = email.trim().toLowerCase();
        rateLimiter.check("support:ip:" + ip, 5, Duration.ofHours(1));
        rateLimiter.check("support:email:" + normalized, 3, Duration.ofHours(1));
        String lang = Languages.orDefault(locale);
        SupportRequest request = requests.save(new SupportRequest(null, normalized, name.trim(), lang, null, body.category(),
                body.subject().trim(), body.pageUrl(), body.userAgent(), clock.instant()));
        messages.save(new SupportMessage(request.getId(), null, false, false, body.description().trim()));
        mailer.send(normalized, Messages.in(lang, "mail.support.received.subject", "subject", request.getSubject()),
                MailText.body(lang, name.trim(), "mail.support.received.body", "subject", request.getSubject()));
        notifyStaffNew(request);
        return request.getId();
    }

    @Transactional
    public void reply(AuthUser user, UUID requestId, String body) {
        SupportRequest request = own(user, requestId);
        messages.save(new SupportMessage(requestId, user.id(), false, false, body.trim()));
        Status before = request.getStatus();
        request.requesterReplied(clock.instant());
        // La personne relance une demande réglée : l'équipe est prévenue comme pour une nouvelle.
        if (before == Status.RESOLVED) notifyStaffNew(request);
    }

    /** « Mon problème est réglé. » */
    @Transactional
    public void resolveOwn(AuthUser user, UUID requestId) {
        SupportRequest request = own(user, requestId);
        request.changeStatus(Status.RESOLVED);
        request.touch(clock.instant());
    }

    /** Une demande de la personne ; celle d'un autre est introuvable (on ne révèle pas qu'elle existe). */
    public SupportRequest own(AuthUser user, UUID requestId) {
        SupportRequest request = requests.findById(requestId).orElseThrow(ApiException::notFound);
        if (!user.id().equals(request.getRequesterId())) throw ApiException.notFound();
        return request;
    }

    // ------------------------------------------------------------------ côté équipe

    /** Réponse à la personne (par email si elle n'a pas de compte), ou note interne. */
    @Transactional
    public void staffReply(AuthUser staff, UUID requestId, String body, boolean internal) {
        SupportRequest request = requests.findById(requestId).orElseThrow(ApiException::notFound);
        messages.save(new SupportMessage(requestId, staff.id(), true, internal, body.trim()));
        if (internal) {
            request.touch(clock.instant());
            return;
        }
        request.staffReplied(staff.id(), clock.instant());
        String lang = request.getRequesterLocale();
        String key = request.getRequesterId() == null ? "mail.support.replyGuest.body" : "mail.support.reply.body";
        mailer.send(request.getRequesterEmail(), Messages.in(lang, "mail.support.reply.subject", "subject", request.getSubject()),
                MailText.body(lang, firstName(request.getRequesterName()), key, "subject", request.getSubject(), "message", body.trim(),
                        "url", properties.frontendUrl()));
    }

    @Transactional
    public void assign(UUID requestId, UUID staffId) {
        SupportRequest request = requests.findById(requestId).orElseThrow(ApiException::notFound);
        if (staffId != null && reads.staff().stream().noneMatch(p -> p.id().equals(staffId))) {
            throw ApiException.invalid("assigneeId", "NOT_STAFF", "error.support.notStaff");
        }
        request.assign(staffId);
        request.touch(clock.instant());
    }

    @Transactional
    public void changeStatus(UUID requestId, Status status) {
        SupportRequest request = requests.findById(requestId).orElseThrow(ApiException::notFound);
        request.changeStatus(status);
        request.touch(clock.instant());
    }

    private void notifyStaffNew(SupportRequest request) {
        for (Person staff : reads.staff()) {
            String lang = Languages.orDefault(staff.locale());
            mailer.send(staff.email(), Messages.in(lang, "mail.support.new.subject", "subject", request.getSubject()),
                    MailText.body(lang, staff.firstName(), "mail.support.new.body", "name", request.getRequesterName(),
                            "email", request.getRequesterEmail(), "subject", request.getSubject(),
                            "url", properties.frontendUrl(), "id", request.getId().toString()));
        }
    }

    private static String firstName(String fullName) {
        int space = fullName.indexOf(' ');
        return space < 0 ? fullName : fullName.substring(0, space);
    }
}
