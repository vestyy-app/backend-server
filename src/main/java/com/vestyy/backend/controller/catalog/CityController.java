package com.vestyy.backend.controller.catalog;

import com.vestyy.backend.dto.catalog.CityDto;
import com.vestyy.backend.service.catalog.CatalogService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/cities")
@RequiredArgsConstructor
public class CityController {

    private final CatalogService catalogService;

    @GetMapping
    @Cacheable("cities")
    public ResponseEntity<List<CityDto>> getAllCities() {
        return ResponseEntity.ok(catalogService.getAllCities());
    }
}
