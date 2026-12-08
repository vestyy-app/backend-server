package com.vestyy.backend.repository.catalog;

import com.vestyy.backend.entity.catalog.Size;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

@Repository
public interface SizeRepository extends JpaRepository<Size, UUID> {
}
