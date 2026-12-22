package com.vestyy.backend.controller.catalog;

import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.vestyy.backend.controller.common.AbstractControllerTest;
import com.vestyy.backend.service.catalog.CatalogService;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.cache.interceptor.SimpleKey;

public class SizeControllerTest extends AbstractControllerTest {

    @Autowired
    private CacheManager cacheManager;

    @Autowired
    private CatalogService catalogService;

    @Test
    public void getAllSizesShouldReturnSizeGroups() throws Exception {
        catalogService.getAllSizes();
        mockMvc.perform(get("/api/sizes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray());

        // Verify cache
        Cache sizesCache = cacheManager.getCache("sizes");
        assertNotNull(sizesCache);
        assertNotNull(sizesCache.get(SimpleKey.EMPTY));
        assertInstanceOf(List.class, sizesCache.get(SimpleKey.EMPTY).get());
    }
}
