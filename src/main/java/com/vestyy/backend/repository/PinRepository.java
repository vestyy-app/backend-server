package com.vestyy.backend.repository;

import com.vestyy.backend.entity.Pin;
import com.vestyy.backend.entity.PinPurpose;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.Optional;
import java.util.UUID;

public interface PinRepository extends JpaRepository<Pin, UUID> {
    Optional<Pin> findFirstByUserIdAndPurposeOrderByCreatedAtDesc(UUID userId, PinPurpose purpose);
    void deleteByUserIdAndPurpose(UUID userId, PinPurpose purpose);
}
