package com.vestyy.backend.repository.auth;

import com.vestyy.backend.entity.auth.Pin;
import com.vestyy.backend.entity.auth.PinPurpose;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PinRepository extends JpaRepository<Pin, UUID> {
    Optional<Pin> findFirstByUserIdAndPurposeOrderByCreatedAtDesc(UUID userId, PinPurpose purpose);

    void deleteByUserIdAndPurpose(UUID userId, PinPurpose purpose);
}
