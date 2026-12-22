package com.vestyy.backend.service.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.vestio.common.error.ResourceNotFoundException;
import com.vestyy.backend.dto.catalog.CategoryDto;
import com.vestyy.backend.dto.catalog.CityDto;
import com.vestyy.backend.dto.catalog.SizeGroupDto;
import com.vestyy.backend.entity.catalog.Category;
import com.vestyy.backend.entity.catalog.City;
import com.vestyy.backend.entity.catalog.SizeGroup;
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
    void leafCategoriesHaveEmptySubCategories() {
        Category child = category("leaf_child", testCategory);
        List<CategoryDto> roots = catalogService.getAllCategories();
        CategoryDto root = roots.stream()
                .filter(dto -> dto.getId().equals(testCategory.getId()))
                .findFirst()
                .orElseThrow();

        assertThat(root.getSubCategories()).anySatisfy(dto -> {
            assertThat(dto.getId()).isEqualTo(child.getId());
            assertThat(dto.getSubCategories()).isEmpty();
        });
    }

    @Test
    void citiesStayCachedUntilEvicted() {
        List<CityDto> first = catalogService.getAllCities();
        City extra = cityRepository.saveAndFlush(
                City.builder().name("Cached extra city").build());

        assertThat(catalogService.getAllCities()).isSameAs(first);
        assertThat(first).extracting(CityDto::getId).doesNotContain(extra.getId());
        cacheManager.getCache("cities").clear();
        assertThat(catalogService.getAllCities()).extracting(CityDto::getId).contains(extra.getId());
    }

    @Test
    void sizeGroupsStayCachedUntilEvicted() {
        List<SizeGroupDto> first = catalogService.getAllSizes();
        SizeGroup extra = sizeGroupRepository.saveAndFlush(
                SizeGroup.builder().name("Cached extra sizes").sizes(List.of()).build());

        assertThat(catalogService.getAllSizes()).isSameAs(first);
        assertThat(first).extracting(SizeGroupDto::getId).doesNotContain(extra.getId());
        cacheManager.getCache("sizes").clear();
        assertThat(catalogService.getAllSizes()).extracting(SizeGroupDto::getId).contains(extra.getId());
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
