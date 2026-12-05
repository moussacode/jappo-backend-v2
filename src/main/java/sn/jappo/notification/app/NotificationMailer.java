package sn.jappo.notification.app;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import sn.jappo.auth.domain.AuthRepositories.UserAccountRepository;
import sn.jappo.auth.domain.UserAccount;
import sn.jappo.notification.domain.Notification;
import sn.jappo.notification.domain.NotificationRepositories.NotificationRepository;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.Organization;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.organization.domain.OrganizationRepositories.OrganizationRepository;
import sn.jappo.shared.config.AppProperties;
import sn.jappo.shared.mail.Mailer;
import sn.jappo.shared.tenant.TenantContext;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import sn.jappo.shared.security.MemberRole;

/**
 * File d'envoi des emails de notification (« outbox ») : toutes les minutes, envoie ce qui est dû,
 * structure par structure. Plusieurs notifications dues pour une même personne partent dans un
 * seul email. Une panne SMTP ne fait jamais échouer l'action de l'utilisateur : on réessaie à la
 * tâche suivante (5 essais au plus).
 */
@Component
public class NotificationMailer {

    private static final Logger log = LoggerFactory.getLogger(NotificationMailer.class);
    private static final int BATCH = 500;

    private final NotificationRepository notifications;
    private final MemberRepository members;
    private final UserAccountRepository users;
    private final OrganizationRepository organizations;
    private final Mailer mailer;
    private final AppProperties properties;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public NotificationMailer(NotificationRepository notifications, MemberRepository members, UserAccountRepository users,
                              OrganizationRepository organizations, Mailer mailer, AppProperties properties,
                              PlatformTransactionManager transactionManager, Clock clock) {
        this.notifications = notifications;
        this.members = members;
        this.users = users;
        this.organizations = organizations;
        this.mailer = mailer;
        this.properties = properties;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${app.notifications.email-delay:PT1M}", initialDelayString = "${app.notifications.email-initial-delay:PT30S}")
    public void scheduled() {
        try {
            sendDue();
        } catch (RuntimeException e) {
            log.error("Envoi des emails de notification interrompu", e);
        }
    }

    /** Envoie tous les emails dus ; renvoie le nombre d'emails envoyés. */
    public int sendDue() {
        int sent = 0;
        for (Organization org : organizations.findAll()) {
            Integer count = TenantContext.callAs(org.getId(), () -> transaction.execute(s -> sendFor(org)));
            sent += count == null ? 0 : count;
        }
        return sent;
    }

    private int sendFor(Organization org) {
        Instant now = clock.instant();
        List<Notification> due = notifications.findAllByEmailedAtIsNullAndEmailDueAtLessThanEqualOrderByCreatedAt(now, Limit.of(BATCH));
        if (due.isEmpty()) return 0;
        Map<UUID, List<Notification>> byRecipient = due.stream()
                .collect(Collectors.groupingBy(Notification::getRecipientMemberId, LinkedHashMap::new, Collectors.toList()));
        Map<UUID, Member> recipients = members.findAllById(byRecipient.keySet()).stream().collect(Collectors.toMap(Member::getId, Function.identity()));
        Map<UUID, UserAccount> accounts = users.findAllById(recipients.values().stream().map(Member::getUserId).toList()).stream()
                .collect(Collectors.toMap(UserAccount::getId, Function.identity()));
        int sent = 0;
        for (Map.Entry<UUID, List<Notification>> entry : byRecipient.entrySet()) {
            Member member = recipients.get(entry.getKey());
            UserAccount user = member == null ? null : accounts.get(member.getUserId());
            if (user == null || !member.isActive()) {
                entry.getValue().forEach(n -> n.emailed(now)); // plus personne à prévenir
                continue;
            }
            try {
                send(org, member, user, entry.getValue());
                entry.getValue().forEach(n -> n.emailed(now));
                sent++;
            } catch (RuntimeException e) {
                log.warn("Email de notification non envoyé (nouvel essai plus tard) : {}", e.getMessage());
                entry.getValue().forEach(Notification::emailFailed);
            }
        }
        return sent;
    }

    private void send(Organization org, Member member, UserAccount user, List<Notification> items) {
        String base = properties.frontendUrl() + "/s/" + org.getSlug() + "/";
        String settings = base + (member.getRole() == sn.jappo.shared.security.MemberRole.PARTICIPANT ? "parcours" : "accueil") + "?panneau=compte";
        StringBuilder body = new StringBuilder("Bonjour ").append(user.getFirstName()).append(",\n\n");
        String subject;
        if (items.size() == 1) {
            Map<String, Object> p = NotificationService.read(items.getFirst().getPayload());
            subject = String.valueOf(p.get("title"));
            body.append(p.get("title")).append(".\n");
            if (p.get("excerpt") != null) body.append("« ").append(p.get("excerpt")).append(" »\n");
            body.append("\nOuvrir dans JAPPO : ").append(url(base, p)).append("\n");
        } else {
            subject = items.size() + " nouveautés sur JAPPO · " + org.getName();
            body.append("Voici ce qui s'est passé sur JAPPO :\n");
            for (Notification n : items) {
                Map<String, Object> p = NotificationService.read(n.getPayload());
                body.append("\n• ").append(p.get("title")).append("\n");
                if (p.get("excerpt") != null) body.append("  « ").append(p.get("excerpt")).append(" »\n");
                body.append("  ").append(url(base, p)).append("\n");
            }
        }
        body.append("\n—\n").append(org.getName()).append(" sur JAPPO.\n")
                .append("Choisir les emails que vous recevez : ").append(settings).append("\n");
        mailer.send(user.getEmail(), subject, body.toString());
    }

    @SuppressWarnings("unchecked")
    private static String url(String base, Map<String, Object> payload) {
        Map<String, Object> link = (Map<String, Object>) payload.get("link");
        if (link == null) return base;
        Map<String, Object> query = (Map<String, Object>) link.getOrDefault("query", Map.of());
        String q = query.entrySet().stream()
                .map(e -> URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8) + "=" + URLEncoder.encode(String.valueOf(e.getValue()), StandardCharsets.UTF_8))
                .collect(Collectors.joining("&"));
        return base + link.get("path") + (q.isEmpty() ? "" : "?" + q);
    }
}
