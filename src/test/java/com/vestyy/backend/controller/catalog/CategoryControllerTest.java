package com.vestyy.backend.controller.catalog;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vestyy.backend.controller.common.AbstractControllerTest;
import com.vestyy.backend.entity.catalog.Category;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.interceptor.SimpleKey;

public class CategoryControllerTest extends AbstractControllerTest {

    @Autowired
    private CacheManager cacheManager;

    @Test
    public void getCategoriesShouldReturnHierarchicalCategories() throws Exception {
        // Setup hierarchical data
        Category parent = Category.builder()
                .id(UUID.randomUUID())
                .code("women")
                .slug("women")
                .build();
        parent = categoryRepository.save(parent);

        Category child = Category.builder()
                .id(UUID.randomUUID())
                .code("women_dresses")
                .slug("dresses")
                .parent(parent)
                .sizeGroup(testSizeGroup)
                .build();
        categoryRepository.save(child);
        categoryRepository.flush();

        mockMvc.perform(get("/api/categories"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$[?(@.code == 'women')].slug").value("women"))
                .andExpect(jsonPath("$[?(@.code == 'women')].subCategories").isNotEmpty())
                .andExpect(jsonPath("$[?(@.code == 'women')].subCategories[0].code")
                        .value("women_dresses"))
                .andExpect(jsonPath("$[?(@.code == 'women')].subCategories[0].slug")
                        .value("dresses"))
                .andExpect(jsonPath("$[?(@.code == 'women')].subCategories[0].sizeGroup.name")
                        .value("Clothing"))
                .andExpect(jsonPath("$[?(@.code == 'women')].name").isEmpty())
                .andExpect(jsonPath("$[?(@.code == 'women')].subCategories[0].name")
                        .isEmpty())
                .andExpect(jsonPath("$..description").isEmpty());

        // Verify cache
        Cache categoriesCache = cacheManager.getCache("categories");
        assertNotNull(categoriesCache);
        assertNotNull(categoriesCache.get(SimpleKey.EMPTY));
    }
}
