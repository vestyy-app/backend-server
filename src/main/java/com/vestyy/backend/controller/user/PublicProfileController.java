package com.vestyy.backend.controller.user;

import com.vestyy.backend.dto.common.PaginatedResult;
import com.vestyy.backend.dto.listing.ListingSummaryDto;
import com.vestyy.backend.dto.user.PublicUserProfileDto;
import com.vestyy.backend.service.user.PublicProfileService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
public class PublicProfileController {
    private final PublicProfileService profiles;

    @GetMapping("/{slug}")
    public PublicUserProfileDto getProfile(@PathVariable String slug) {
        return profiles.getProfile(slug);
    }

    @GetMapping("/{slug}/listings")
    public PaginatedResult<ListingSummaryDto> getListings(
            @PathVariable String slug,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return profiles.getListings(slug, page, size);
    }
}
