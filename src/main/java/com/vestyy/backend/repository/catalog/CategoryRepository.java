package com.vestyy.backend.repository.catalog;

import com.vestyy.backend.entity.catalog.Category;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

@Repository
public interface CategoryRepository extends JpaRepository<Category, UUID> {
    Optional<Category> findByName(String name);

    @Query("select category.id from Category category where category.parent.id in :parentIds")
    List<UUID> findChildIds(Collection<UUID> parentIds);
}
