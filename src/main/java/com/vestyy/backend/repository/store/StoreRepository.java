package com.vestyy.backend.repository.store;

import com.vestyy.backend.entity.store.Store;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StoreRepository extends JpaRepository<Store, UUID> {
    List<Store> findAllByOwnerId(UUID ownerId);

    @Query("SELECT store.id FROM Store store WHERE store.owner.id = :ownerId")
    List<UUID> findIdsByOwnerId(@Param("ownerId") UUID ownerId);

    @EntityGraph(attributePaths = {"owner", "openingHours"})
    Optional<Store> findByIdAndOwnerId(UUID id, UUID ownerId);

    Optional<Store> findBySlug(String slug);

    @EntityGraph(attributePaths = {"owner", "openingHours"})
    @Query("SELECT s FROM Store s WHERE s.id = :id AND (s.owner.id = :userId OR EXISTS (SELECT"
            + " p.id FROM Permission p WHERE p.resourceType = STORE AND p.resourceId = s.id AND"
            + " p.type = MANAGER AND p.user.id = :userId))")
    Optional<Store> findAccessible(@Param("id") UUID id, @Param("userId") UUID userId);

    @Query("SELECT s FROM Store s WHERE s.owner.id = :userId OR EXISTS (SELECT p.id FROM"
            + " Permission p WHERE p.resourceType = STORE AND p.resourceId = s.id AND p.type ="
            + " MANAGER AND p.user.id = :userId)")
    List<Store> findAllAccessible(@Param("userId") UUID userId);

    boolean existsBySlug(String slug);
}
