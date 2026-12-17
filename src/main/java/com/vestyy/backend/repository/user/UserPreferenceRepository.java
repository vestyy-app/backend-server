package com.vestyy.backend.repository.user;

import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.entity.user.UserPreference;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface UserPreferenceRepository extends JpaRepository<UserPreference, UUID> {
    List<UserPreference> findByUser(User user);

    List<UserPreference> findByUserEmail(String email);

    void deleteByUser(User user);
}
