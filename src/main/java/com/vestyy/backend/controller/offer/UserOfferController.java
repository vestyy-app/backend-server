package com.vestyy.backend.controller.offer;

import com.vestyy.backend.dto.common.PaginatedResult;
import com.vestyy.backend.dto.offer.OfferSummaryDto;
import com.vestyy.backend.security.auth.annotations.AuthRequired;
import com.vestyy.backend.service.offer.OfferService;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@AuthRequired
@RestController
@RequestMapping("/api/offers")
@RequiredArgsConstructor
public class UserOfferController {
    private final OfferService offerService;

    @GetMapping("/sent")
    public PaginatedResult<OfferSummaryDto> getSentOffers(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return offerService.getSentOffers(page, size);
    }

    @GetMapping("/received")
    public PaginatedResult<OfferSummaryDto> getReceivedOffers(
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return offerService.getReceivedOffers(page, size);
    }
}
