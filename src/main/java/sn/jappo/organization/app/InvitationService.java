package sn.jappo.organization.app;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import sn.jappo.auth.app.PasswordPolicy;
import sn.jappo.auth.domain.AuthRepositories.UserAccountRepository;
import sn.jappo.auth.domain.UserAccount;
import sn.jappo.organization.domain.Invitation;
import sn.jappo.organization.domain.Member;
import sn.jappo.organization.domain.Organization;
import sn.jappo.organization.domain.OrganizationRepositories.InvitationRepository;
import sn.jappo.organization.domain.OrganizationRepositories.MemberRepository;
import sn.jappo.organization.domain.OrganizationRepositories.OrganizationRepository;
import sn.jappo.shared.config.AppProperties;
import sn.jappo.shared.error.ApiException;
import sn.jappo.shared.mail.Mailer;
import sn.jappo.shared.ratelimit.RateLimiter;
import sn.jappo.shared.security.AuthUser;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.security.MemberRole;
import sn.jappo.shared.security.SecureTokens;
import sn.jappo.shared.tenant.SystemScope;
import sn.jappo.shared.tenant.TenantContext;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import sn.jappo.shared.i18n.Messages;
import sn.jappo.shared.i18n.Languages;
import sn.jappo.shared.mail.MailText;

/**
 * Invitations : seul mécanisme d'entrée dans une structure (docs/produit.md, § 6.10).
 * Création, renvoi, annulation par les membres ; consultation et acceptation par le jeton,
 * hors structure (la structure est déduite de l'invitation).
 */
@Service
public class InvitationService {

    public record NewInvitation(String email, MemberRole role, String proposedProjectName, UUID cohortId) {
        public NewInvitation(String email, MemberRole role, String proposedProjectName) {
            this(email, role, proposedProjectName, null);
        }
    }

    /** Résultat ligne par ligne d'un envoi groupé. */
    public record CreationResult(String email, Invitation invitation, String errorCode, String errorMessage) {
    }

    /** `projectName` : invitation à rejoindre un projet existant (co-porteur). */
    public record PublicInfo(String organizationName, MemberRole role, String email, Invitation.Status status,
                             boolean accountExists, String projectName) {
    }

    public record NewAccount(String firstName, String lastName, String password) {
    }

    public record Accepted(UUID organizationId, UUID memberId, UserAccount user, boolean accountCreated) {
    }

    private final InvitationRepository invitations;
    private final MemberRepository members;
    private final OrganizationRepository organizations;
    private final UserAccountRepository users;
    private final OrganizationPolicy policy;
    private final PasswordPolicy passwordPolicy;
    private final PasswordEncoder encoder;
    private final Mailer mailer;
    private final RateLimiter rateLimiter;
    private final SystemScope systemScope;
    private final TransactionTemplate transaction;
    private final AppProperties properties;
    private final Clock clock;
    private final CohortEnrollmentPort cohorts;
    private final org.springframework.context.ApplicationEventPublisher events;

    public InvitationService(InvitationRepository invitations, MemberRepository members, OrganizationRepository organizations,
                             UserAccountRepository users, OrganizationPolicy policy, PasswordPolicy passwordPolicy,
                             PasswordEncoder encoder, Mailer mailer, RateLimiter rateLimiter, SystemScope systemScope,
                             PlatformTransactionManager transactionManager, AppProperties properties, Clock clock,
                             CohortEnrollmentPort cohorts, org.springframework.context.ApplicationEventPublisher events) {
        this.cohorts = cohorts;
        this.events = events;
        this.invitations = invitations;
        this.members = members;
        this.organizations = organizations;
        this.users = users;
        this.policy = policy;
        this.passwordPolicy = passwordPolicy;
        this.encoder = encoder;
        this.mailer = mailer;
        this.rateLimiter = rateLimiter;
        this.systemScope = systemScope;
        this.transaction = new TransactionTemplate(transactionManager);
        this.properties = properties;
        this.clock = clock;
    }

    // ------------------------------------------------------------------ dans la structure

    @Transactional(readOnly = true)
    public Page<Invitation> list(CurrentMember current, boolean openOnly, UUID cohortId, Pageable pageable) {
        UUID invitedBy = policy.seesAllInvitations(current) ? null : current.memberId();
        return invitations.search(openOnly, invitedBy, cohortId, pageable);
    }

    /** Envoi groupé : chaque ligne réussit ou échoue indépendamment (doublon, déjà membre…). */
    public List<CreationResult> create(CurrentMember current, List<NewInvitation> items) {
        rateLimiter.check("invite:member:" + current.memberId(), 200, Duration.ofHours(1));
        items.forEach(item -> {
            policy.checkCanInvite(current, item.role(), item.cohortId());
            if (item.role() == MemberRole.PARTICIPANT && item.cohortId() != null) cohorts.checkCanInviteInto(current, item.cohortId());
        });
        Organization organization = organizations.findById(current.organizationId()).orElseThrow(ApiException::notFound);
        List<CreationResult> results = new ArrayList<>();
        for (NewInvitation item : items) {
            String email = UserAccount.normalizeEmail(item.email());
            try {
                results.add(transaction.execute(status -> createOne(current, organization, email, item)));
            } catch (ApiException e) {
                results.add(new CreationResult(email, null, e.code(), e.message(Languages.current())));
            } catch (DataIntegrityViolationException e) {
                results.add(new CreationResult(email, null, "DUPLICATE", Messages.t("error.invitation.pending")));
            }
        }
        return results;
    }

    private CreationResult createOne(CurrentMember current, Organization organization, String email, NewInvitation item) {
        boolean alreadyMember = users.findByEmail(email)
                .flatMap(u -> members.findByUserId(u.getId()))
                .filter(Member::isActive)
                .isPresent();
        if (alreadyMember) throw ApiException.conflict("ALREADY_MEMBER", "error.invitation.alreadyMember");
        if (invitations.findOpenByEmail(email).isPresent()) {
            throw ApiException.conflict("DUPLICATE", Messages.t("error.invitation.pending"));
        }
        String token = SecureTokens.generate();
        Invitation invitation = invitations.saveAndFlush(new Invitation(email, item.role(), item.cohortId(),
                blankToNull(item.proposedProjectName()), current.memberId(), SecureTokens.hash(token), expiry()));
        sendInvitation(organization, invitation, token);
        return new CreationResult(email, invitation, null, null);
    }

    @Transactional
    public Invitation resend(CurrentMember current, UUID id) {
        Invitation invitation = invitations.findById(id).filter(Invitation::isOpen).orElseThrow(ApiException::notFound);
        policy.checkCanManage(current, invitation);
        rateLimiter.check("invite:resend:" + id, 5, Duration.ofHours(1));
        String token = SecureTokens.generate();
        invitation.renew(SecureTokens.hash(token), expiry());
        sendInvitation(organizations.findById(current.organizationId()).orElseThrow(ApiException::notFound), invitation, token);
        return invitation;
    }

    @Transactional
    public void revoke(CurrentMember current, UUID id) {
        Invitation invitation = invitations.findById(id).filter(Invitation::isOpen).orElseThrow(ApiException::notFound);
        policy.checkCanManage(current, invitation);
        invitation.revoke(clock.instant());
    }

    // ------------------------------------------------------------------ co-porteurs d'un projet

    /**
     * Invite un co-porteur sur un projet (les droits sur le projet sont vérifiés par l'appelant).
     * Une personne déjà entrepreneur de la structure reçoit aussi une invitation, qu'elle accepte
     * une fois connectée ; un admin ou un coach ne peut pas devenir porteur.
     */
    @Transactional
    public Invitation inviteCoHolder(CurrentMember current, UUID projectId, String projectName, String rawEmail) {
        rateLimiter.check("invite:coholder:" + current.memberId(), 50, Duration.ofHours(1));
        String email = UserAccount.normalizeEmail(rawEmail);
        if (email.isBlank() || !email.contains("@")) throw ApiException.invalid("email", "EMAIL", "error.invitation.email");
        Member existing = users.findByEmail(email).flatMap(u -> members.findByUserId(u.getId())).filter(Member::isActive).orElse(null);
        if (existing != null && existing.getRole() != MemberRole.PARTICIPANT) {
            throw ApiException.conflict("NOT_PARTICIPANT", "error.invitation.staffFounder");
        }
        if (invitations.findOpenByEmail(email).isPresent()) {
            throw ApiException.conflict("DUPLICATE", Messages.t("error.invitation.pending"));
        }
        Organization organization = organizations.findById(current.organizationId()).orElseThrow(ApiException::notFound);
        String token = SecureTokens.generate();
        Invitation invitation = invitations.saveAndFlush(Invitation.coHolder(email, projectId, current.memberId(), SecureTokens.hash(token), expiry()));
        String lang = Languages.orDefault(organization.getDefaultLocale());
        String inviter = users.findById(current.userId()).map(u -> (u.getFirstName() + " " + u.getLastName()).strip())
                .orElse(Messages.in(lang, "mail.coHolder.someone"));
        mailer.send(email, Messages.in(lang, "mail.coHolder.subject", "inviter", inviter, "project", projectName),
                MailText.body(lang, null, "mail.coHolder.body", "inviter", inviter, "project", projectName,
                        "organization", organization.getName(), "days", properties.invitation().ttl().toDays(),
                        "url", properties.frontendUrl(), "token", token));
        return invitation;
    }

    @Transactional(readOnly = true)
    public List<Invitation> openForProject(UUID projectId) {
        return invitations.findOpenByProject(projectId);
    }

    @Transactional
    public void revokeForProject(UUID projectId, UUID invitationId) {
        Invitation invitation = invitations.findById(invitationId)
                .filter(i -> projectId.equals(i.getProjectId()) && i.isOpen())
                .orElseThrow(ApiException::notFound);
        invitation.revoke(clock.instant());
    }

    // ------------------------------------------------------------------ par le jeton (public)

    public PublicInfo info(String token) {
        Invitation invitation = findByToken(token);
        Organization organization = organizations.findById(invitation.getOrganizationId()).orElseThrow(ApiException::notFound);
        String projectName = invitation.getProjectId() == null ? null
                : TenantContext.callAs(invitation.getOrganizationId(), () -> cohorts.projectName(invitation.getProjectId()).orElse(null));
        return new PublicInfo(organization.getName(), invitation.getRole(), invitation.getEmail(),
                invitation.status(clock.instant()), users.existsByEmail(invitation.getEmail()), projectName);
    }

    /**
     * Accepte l'invitation. Personne connectée : son email doit être celui de l'invitation.
     * Sinon : création du compte (l'invitation prouve l'accès à la boîte mail) ; si un compte
     * existe déjà pour cet email, il faut d'abord se connecter.
     */
    public Accepted accept(String token, Optional<AuthUser> authenticated, NewAccount newAccount) {
        Invitation found = findByToken(token);
        Instant now = clock.instant();
        switch (found.status(now)) {
            case ACCEPTED -> throw ApiException.conflict("INVITATION_USED", "error.invitation.accepted");
            case REVOKED, EXPIRED -> throw new ApiException(HttpStatus.GONE, "INVITATION_EXPIRED",
                    "error.invitation.expired");
            case PENDING -> { }
        }
        UUID organizationId = found.getOrganizationId();
        return TenantContext.callAs(organizationId, () -> transaction.execute(status -> {
            Invitation invitation = invitations.findById(found.getId()).orElseThrow(ApiException::notFound);
            boolean created = false;
            UserAccount user;
            if (authenticated.isPresent()) {
                user = users.findById(authenticated.get().id()).orElseThrow(ApiException::notFound);
                if (!user.getEmail().equals(invitation.getEmail())) {
                    throw ApiException.forbidden("error.invitation.otherEmail");
                }
            } else if (users.existsByEmail(invitation.getEmail())) {
                throw ApiException.conflict("ACCOUNT_EXISTS", "error.invitation.signIn");
            } else {
                if (newAccount == null || isBlank(newAccount.firstName()) || isBlank(newAccount.lastName())) {
                    throw ApiException.invalid("firstName", "NOT_BLANK", "error.invitation.names");
                }
                passwordPolicy.check(newAccount.password(), invitation.getEmail());
                user = new UserAccount(invitation.getEmail(), newAccount.firstName(), newAccount.lastName());
                user.setLocale(sn.jappo.shared.i18n.Languages.current());
                user.setPasswordHash(encoder.encode(newAccount.password()));
                users.save(user);
                created = true;
            }
            user.markEmailVerified(now);
            UUID userId = user.getId();
            Member member = members.findByUserId(userId).orElse(null);
            boolean coHolder = invitation.getProjectId() != null;
            if (member != null && member.isActive()) {
                // Un entrepreneur déjà membre peut rejoindre un projet comme co-porteur.
                if (!coHolder) throw ApiException.conflict("ALREADY_MEMBER", "error.invitation.youAreMember");
                if (member.getRole() != MemberRole.PARTICIPANT) {
                    throw ApiException.conflict("NOT_PARTICIPANT", "error.invitation.founderRole");
                }
            } else if (member == null) {
                member = members.save(new Member(userId, invitation.getRole(), now));
            } else {
                member.rejoin(invitation.getRole(), now);
            }
            if (coHolder) cohorts.addHolder(member.getId(), invitation.getProjectId());
            invitation.accept(member.getId(), now);
            if (invitation.getRole() == MemberRole.PARTICIPANT && invitation.getCohortId() != null) {
                cohorts.enrollNewParticipant(member.getId(), invitation.getCohortId(), invitation.getProposedProjectName(),
                        user.getFirstName());
            }
            if (invitation.getInvitedByMemberId() != null) {
                events.publishEvent(new InvitationAcceptedEvent(organizationId, invitation.getInvitedByMemberId(), member.getId(),
                        user.getFirstName(), user.getLastName(), invitation.getRole(), invitation.getCohortId(), invitation.getProjectId()));
            }
            return new Accepted(organizationId, member.getId(), user, created);
        }));
    }

    private Invitation findByToken(String token) {
        rateLimiter.check("invitation:token", 600, Duration.ofMinutes(1));
        return systemScope.call(() -> invitations.findByTokenHash(SecureTokens.hash(token)))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "INVITATION_NOT_FOUND",
                        "error.invitation.notFound"));
    }

    private void sendInvitation(Organization organization, Invitation invitation, String token) {
        // La personne invitée n'a pas encore de compte : la langue de la structure
        String lang = Languages.orDefault(organization.getDefaultLocale());
        mailer.send(invitation.getEmail(), Messages.in(lang, "mail.invitation.subject", "organization", organization.getName()),
                MailText.body(lang, null, "mail.invitation.body", "organization", organization.getName(),
                        "role", invitation.getRole().label(), "days", properties.invitation().ttl().toDays(),
                        "url", properties.frontendUrl(), "token", token));
    }

    private Instant expiry() {
        return clock.instant().plus(properties.invitation().ttl());
    }

    private static String blankToNull(String value) {
        return isBlank(value) ? null : value.strip();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
