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

public class CityControllerTest extends AbstractControllerTest {

    @Autowired
    private CacheManager cacheManager;

    @Autowired
    private CatalogService catalogService;

    @Test
    public void getCitiesShouldReturnAllCities() throws Exception {
        catalogService.getAllCities();
        mockMvc.perform(get("/api/cities"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$").isArray())
                .andExpect(jsonPath("$[?(@.name == 'Casablanca')]").exists());

        // Verify cache
        Cache citiesCache = cacheManager.getCache("cities");
        assertNotNull(citiesCache);
        assertNotNull(citiesCache.get(SimpleKey.EMPTY));
        assertInstanceOf(List.class, citiesCache.get(SimpleKey.EMPTY).get());
    }
}
