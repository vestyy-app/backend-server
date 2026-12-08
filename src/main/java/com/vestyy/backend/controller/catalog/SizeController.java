package com.vestyy.backend.controller.catalog;

import com.vestyy.backend.dto.catalog.SizeGroupDto;
import com.vestyy.backend.mapper.catalog.SizeGroupMapper;
import com.vestyy.backend.repository.catalog.SizeGroupRepository;
import java.util.List;
import java.util.stream.Collectors;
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

    private final SizeGroupRepository sizeGroupRepository;
    private final SizeGroupMapper sizeGroupMapper;

    @GetMapping
    @Cacheable("sizes")
    public ResponseEntity<List<SizeGroupDto>> getAllSizes() {
        List<SizeGroupDto> sizes = sizeGroupRepository.findAll().stream()
                .map(sizeGroupMapper::toDto)
                .collect(Collectors.toList());
        return ResponseEntity.ok(sizes);
    }
}
