package com.vestyy.backend.repository.user;

import com.vestyy.backend.entity.user.User;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface UserRepository extends JpaRepository<User, UUID> {
    Optional<User> findByEmail(String email);

    Optional<User> findByEmailIgnoreCase(String email);

    Optional<User> findBySlug(String slug);

    boolean existsBySlug(String slug);

    @Query(value = "SELECT id FROM user_slug_lock WHERE id = 1 for UPDATE", nativeQuery = true)
    Integer lockSlugAllocation();

    boolean existsByEmailIgnoreCase(String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<User> findForUpdateById(UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM User u WHERE LOWER(u.email) = LOWER(:email)")
    Optional<User> findUserForUpdateByEmail(@Param("email") String email);

    /** Updates only this completion field, preserving concurrent profile and Pro-tour changes. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE User u SET u.regularTourCompletedAt = :completedAt, u.updatedAt = :completedAt"
            + " WHERE u.id = :id AND u.regularTourCompletedAt IS NULL")
    int completeRegularTour(@Param("id") UUID id, @Param("completedAt") Instant completedAt);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE User u SET u.proTourCompletedAt = :completedAt, u.updatedAt = :completedAt"
            + " WHERE u.id = :id AND u.accountType = PRO AND u.proTourCompletedAt IS NULL")
    int completeProTour(@Param("id") UUID id, @Param("completedAt") Instant completedAt);

    List<User> findAllByEmailIn(Collection<String> emails);
}
