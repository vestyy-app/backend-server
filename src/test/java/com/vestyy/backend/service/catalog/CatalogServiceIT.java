package com.vestyy.backend.service.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.vestio.common.error.ResourceNotFoundException;
import com.vestyy.backend.dto.catalog.CategoryDto;
import com.vestyy.backend.entity.catalog.Category;
import com.vestyy.backend.service.common.AbstractServiceIT;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.cache.interceptor.SimpleKey;

class CatalogServiceIT extends AbstractServiceIT {
    @Autowired
    private CatalogService catalogService;

    @Autowired
    private CacheManager cacheManager;

    @Test
    void categoryTreesAreCachedAtTheServiceBoundaryAndReloadAfterEviction() {
        List<CategoryDto> first = catalogService.getAllCategories();
        Category extra = category("cached_extra", null);

        assertThat(catalogService.getAllCategories()).isSameAs(first);
        assertThat(cacheManager.getCache("categories").get(SimpleKey.EMPTY).get())
                .isSameAs(first);
        assertThat(first).extracting(CategoryDto::getId).doesNotContain(extra.getId());

        cacheManager.getCache("categories").clear();
        assertThat(catalogService.getAllCategories())
                .extracting(CategoryDto::getId)
                .contains(extra.getId());
    }

    @Test
    void descendantResultsIncludeAllLevelsAndStayCachedUntilEvicted() {
        Category child = category("cached_child", testCategory);
        Category grandchild = category("cached_grandchild", child);
        Set<UUID> first = catalogService.getCategoryIds(testCategory.getId(), true);
        assertThat(first).containsExactlyInAnyOrder(testCategory.getId(), child.getId(), grandchild.getId());
        assertThrows(UnsupportedOperationException.class, () -> first.add(UUID.randomUUID()));

        Category later = category("cached_later", child);
        assertThat(catalogService.getCategoryIds(testCategory.getId(), true)).isSameAs(first);
        assertThat(first).doesNotContain(later.getId());
        cacheManager.getCache("categoryDescendants").evict(testCategory.getId());
        assertThat(catalogService.getCategoryIds(testCategory.getId(), true))
                .containsExactlyInAnyOrder(testCategory.getId(), child.getId(), grandchild.getId(), later.getId());
    }

    @Test
    void descendantCachingKeepsRootsAndExactOrUnrestrictedFiltersSeparate() {
        Category child = category("cached_child", testCategory);
        Category otherRoot = category("cached_other", null);
        Category otherChild = category("cached_other_child", otherRoot);
        assertThat(catalogService.getCategoryIds(testCategory.getId(), true))
                .containsExactlyInAnyOrder(testCategory.getId(), child.getId());
        assertThat(catalogService.getCategoryIds(otherRoot.getId(), true))
                .containsExactlyInAnyOrder(otherRoot.getId(), otherChild.getId());
        assertThat(catalogService.getCategoryIds(testCategory.getId(), false)).containsExactly(testCategory.getId());
        assertThat(catalogService.getCategoryIds(null, true)).isEmpty();
        assertThat(catalogService.getCategoryIds(null, false)).isEmpty();
        UUID unknown = UUID.randomUUID();
        assertThat(catalogService.getCategoryIds(unknown, true)).containsExactly(unknown);
    }

    private Category category(String code, Category parent) {
        return categoryRepository.saveAndFlush(Category.builder()
                .code(code)
                .slug(code.replace('_', '-'))
                .parent(parent)
                .build());
    }

    @Test
    void bulkLookupsRejectPartiallyMissingRecords() {
        assertThrows(
                ResourceNotFoundException.class,
                () -> catalogService.getCities(List.of(testCity.getId(), UUID.randomUUID())));
        assertThrows(
                ResourceNotFoundException.class,
                () -> catalogService.getSizes(List.of(testSize.getId(), UUID.randomUUID())));
    }

    @Test
    void emptySelectionsRemainValidForClearingListingFields() {
        assertThat(catalogService.getCities(List.of())).isEmpty();
        assertThat(catalogService.getSizes(List.of())).isEmpty();
    }
}
