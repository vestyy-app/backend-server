package com.vestyy.backend.repository.permission;

import com.vestyy.backend.entity.permission.Permission;
import com.vestyy.backend.entity.permission.ResourceType;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PermissionRepository extends JpaRepository<Permission, UUID> {
    boolean existsByResourceTypeAndResourceIdAndUserId(ResourceType resourceType, UUID resourceId, UUID userId);

    List<Permission> findAllByResourceTypeAndResourceId(ResourceType resourceType, UUID resourceId);

    Optional<Permission> findByResourceTypeAndResourceIdAndUserId(
            ResourceType resourceType, UUID resourceId, UUID userId);

    @Modifying(flushAutomatically = true)
    @Query("DELETE FROM Permission p WHERE p.resourceType = :resourceType AND p.resourceId =" + " :resourceId")
    int deleteResourcePermissions(
            @Param("resourceType") ResourceType resourceType, @Param("resourceId") UUID resourceId);
}
