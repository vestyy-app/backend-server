package com.vestyy.backend.repository.store;

import com.vestyy.backend.entity.store.StoreActivity;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StoreActivityRepository extends JpaRepository<StoreActivity, UUID> {}
