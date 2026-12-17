package com.vestyy.backend.repository.store;

import com.vestyy.backend.entity.store.StoreInvitation;
import com.vestyy.backend.entity.store.StoreInvitationStatus;
import jakarta.persistence.LockModeType;
import java.util.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface StoreInvitationRepository extends JpaRepository<StoreInvitation, UUID> {
    Optional<StoreInvitation> findByStoreIdAndEmail(UUID storeId, String email);

    List<StoreInvitation> findByStoreIdAndStatusOrderByCreatedAtDesc(UUID storeId, StoreInvitationStatus status);

    List<StoreInvitation> findByEmailAndStatusOrderByCreatedAtDesc(String email, StoreInvitationStatus status);

    @Query("select i.store.owner.id from StoreInvitation i where i.id = :id")
    Optional<UUID> findOwnerId(@Param("id") UUID id);

    @Query(
            "select i.id from StoreInvitation i where i.email = :email and i.status = com.vestyy.backend.entity.store.StoreInvitationStatus.PENDING")
    List<UUID> findPendingIdsByEmail(@Param("email") String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select i from StoreInvitation i where i.id = :id")
    Optional<StoreInvitation> findForUpdateById(@Param("id") UUID id);
}
