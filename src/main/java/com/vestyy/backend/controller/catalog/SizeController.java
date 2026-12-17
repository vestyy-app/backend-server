package com.vestyy.backend.controller.catalog;

import com.vestyy.backend.dto.catalog.SizeGroupDto;
import com.vestyy.backend.service.catalog.CatalogService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/sizes")
@RequiredArgsConstructor
public class SizeController {

    private final CatalogService catalogService;

    @GetMapping
    @Cacheable("sizes")
    public ResponseEntity<List<SizeGroupDto>> getAllSizes() {
        return ResponseEntity.ok(catalogService.getAllSizes());
    }
}
