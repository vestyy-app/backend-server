package com.vestyy.backend.repository.catalog;

import com.vestyy.backend.entity.catalog.SizeGroup;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface SizeGroupRepository extends JpaRepository<SizeGroup, UUID> {
}
