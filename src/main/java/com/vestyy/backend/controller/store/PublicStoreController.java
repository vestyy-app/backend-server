package com.vestyy.backend.controller.store;

import com.vestio.common.entity.enums.ListingStatus;
import com.vestyy.backend.dto.common.PaginatedResult;
import com.vestyy.backend.dto.listing.ListingSummaryDto;
import com.vestyy.backend.dto.store.StoreDto;
import com.vestyy.backend.mapper.common.PaginationMapper;
import com.vestyy.backend.repository.listing.ListingSummaryRepository;
import com.vestyy.backend.service.store.StoreService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/stores")
@RequiredArgsConstructor
public class PublicStoreController {

    private final StoreService stores;
    private final ListingSummaryRepository listings;

    @GetMapping("/{slug}/listings")
    public PaginatedResult<ListingSummaryDto> listings(
            @PathVariable String slug,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PaginationMapper.from(listings.forStore(
                stores.bySlug(slug).id(), List.of(ListingStatus.AVAILABLE), PageRequest.of(page, size)));
    }

    @GetMapping("/{slug}")
    public StoreDto get(@PathVariable String slug) {
        return stores.bySlug(slug);
    }
}
