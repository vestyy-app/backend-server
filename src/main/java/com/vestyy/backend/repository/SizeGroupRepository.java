package com.vestyy.backend.repository;

import com.vestyy.backend.entity.SizeGroup;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.UUID;

@Repository
public interface SizeGroupRepository extends JpaRepository<SizeGroup, UUID> {
}
