package com.vestyy.backend.repository.user;

import com.vestyy.backend.entity.user.User;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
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

    List<User> findAllByEmailIn(Collection<String> emails);
}
