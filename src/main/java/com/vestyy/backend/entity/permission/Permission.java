package com.vestyy.backend.entity.permission;

import com.vestyy.backend.entity.user.User;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

/** One user's permission on a resource. Resource IDs are interpreted using resourceType. */
@Entity
@Table(
        name = "permissions",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uq_permission_resource_user",
                        columnNames = {"resource_type", "resource_id", "user_id"}))
@Getter
@Setter
@NoArgsConstructor
public class Permission {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false)
    private User user;

    @Enumerated(EnumType.STRING)
    @Column(name = "resource_type", nullable = false, length = 32)
    private ResourceType resourceType;

    @Column(name = "resource_id", nullable = false)
    private UUID resourceId;

    @Enumerated(EnumType.STRING)
    @Column(name = "permission_type", nullable = false, length = 32)
    private PermissionType type;

    @CreationTimestamp
    @Column(nullable = false, updatable = false)
    private Instant createdAt;
}
