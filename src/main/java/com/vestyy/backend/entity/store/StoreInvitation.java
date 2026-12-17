package com.vestyy.backend.entity.store;

import com.vestyy.backend.entity.permission.PermissionType;
import com.vestyy.backend.entity.user.User;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.*;

/** One invitation lifecycle per store and normalized email; no permission exists until acceptance. */
@Entity
@Table(
        name = "store_invitations",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uq_store_invitation_email",
                        columnNames = {"store_id", "email"}))
@Getter
@Setter
@NoArgsConstructor
public class StoreInvitation {
    @Id
    private UUID id = UUID.randomUUID();

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "store_id", nullable = false)
    private Store store;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "inviter_id", nullable = false)
    private User inviter;

    @Column(nullable = false, length = 254)
    private String email;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private PermissionType role;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private StoreInvitationStatus status = StoreInvitationStatus.PENDING;

    @Column(nullable = false)
    private Instant createdAt = Instant.now();

    private Instant respondedAt;
    private UUID notifiedUserId;
}
