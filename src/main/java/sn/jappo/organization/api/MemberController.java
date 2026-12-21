package sn.jappo.organization.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.data.domain.Sort;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.ResponseEntity;
import sn.jappo.auth.api.PhotoResponses;
import sn.jappo.auth.app.AccountPhotoService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import sn.jappo.organization.api.dto.OrganizationDtos.ChangeRoleRequest;
import sn.jappo.organization.api.dto.OrganizationDtos.MemberResponse;
import sn.jappo.organization.app.MemberService;
import sn.jappo.shared.security.Action;
import sn.jappo.shared.security.Authorize;
import sn.jappo.shared.security.CurrentMember;
import sn.jappo.shared.security.MemberRole;
import sn.jappo.shared.web.PageResponse;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Membres de la structure. docs/api.md, § 8.2. */
@Tag(name = "Membres")
@RestController
@RequestMapping("/api/v1/orgs/{orgId}/members")
public class MemberController {

    private static final Map<String, String> SORTS = Map.of("joinedAt", "joinedAt", "role", "role");

    private final MemberService members;
    private final AccountPhotoService photos;

    public MemberController(MemberService members, AccountPhotoService photos) {
        this.members = members;
        this.photos = photos;
    }

    @Operation(summary = "Photo d'un membre", description = "Tout membre de la structure. 204 si la personne n'a pas de photo.")
    @Authorize(Action.ORGANIZATION_VIEW)
    @GetMapping("/{memberId}/photo")
    public ResponseEntity<InputStreamResource> photo(@PathVariable UUID orgId, @PathVariable UUID memberId) {
        return PhotoResponses.of(photos.open(members.userIdOf(memberId)));
    }

    @Operation(summary = "Liste des membres", description = "Admin : tous. Coach : l'équipe (admins et coachs). Tri : joinedAt, role.")
    @Authorize(Action.MEMBER_LIST)
    @GetMapping
    public PageResponse<MemberResponse> list(@PathVariable UUID orgId,
                                             @RequestParam(required = false) MemberRole role,
                                             @RequestParam(required = false) String q,
                                             @RequestParam(required = false) Integer page,
                                             @RequestParam(required = false) Integer size,
                                             @RequestParam(required = false) List<String> sort) {
        var pageable = PageResponse.pageable(page, size, sort, SORTS, Sort.by("joinedAt"));
        return PageResponse.of(members.list(CurrentMember.require(), role, q, pageable), MemberResponse::of);
    }

    @Operation(summary = "Un membre", description = "Admin ; coach (même périmètre que la liste).")
    @Authorize(Action.MEMBER_VIEW)
    @GetMapping("/{memberId}")
    public MemberResponse get(@PathVariable UUID orgId, @PathVariable UUID memberId) {
        return MemberResponse.of(members.get(CurrentMember.require(), memberId));
    }

    @Operation(summary = "Changer le rôle", description = "Admin. Refusé (409 LAST_ADMIN) s'il s'agit du dernier admin.")
    @Authorize(Action.MEMBER_UPDATE)
    @PatchMapping("/{memberId}")
    public MemberResponse changeRole(@PathVariable UUID orgId, @PathVariable UUID memberId,
                                     @Valid @RequestBody ChangeRoleRequest body) {
        return MemberResponse.of(members.changeRole(CurrentMember.require(), memberId, body.role()));
    }

    @Operation(summary = "Retirer un membre", description = "Admin. Ce qu'il a produit reste (« ancien membre »).")
    @Authorize(Action.MEMBER_REMOVE)
    @DeleteMapping("/{memberId}")
    public ResponseEntity<Void> remove(@PathVariable UUID orgId, @PathVariable UUID memberId) {
        members.remove(CurrentMember.require(), memberId);
        return ResponseEntity.noContent().build();
    }
}
