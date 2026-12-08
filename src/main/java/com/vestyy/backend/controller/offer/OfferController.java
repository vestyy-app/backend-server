package com.vestyy.backend.controller.offer;

import com.vestyy.backend.dto.offer.CreateOfferRequest;
import com.vestyy.backend.dto.offer.OfferDto;
import com.vestyy.backend.security.auth.AuthRequired;
import com.vestyy.backend.service.offer.OfferService;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/listings/{id}/offers")
@AuthRequired
@RequiredArgsConstructor
public class OfferController {

    private final OfferService offerService;

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public OfferDto createOffer(@PathVariable UUID id, @Valid @RequestBody CreateOfferRequest request) {
        return offerService.createOffer(id, request);
    }

    @PutMapping("/{offerId}")
    public OfferDto updateOffer(@PathVariable UUID id, @PathVariable UUID offerId,
                                @Valid @RequestBody CreateOfferRequest request) {
        return offerService.updateOffer(id, offerId, request);
    }

    @DeleteMapping("/{offerId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteOffer(@PathVariable UUID id, @PathVariable UUID offerId) {
        offerService.deleteOffer(id, offerId);
    }

    @PutMapping("/{offerId}/accept")
    public OfferDto acceptOffer(@PathVariable UUID id, @PathVariable UUID offerId) {
        return offerService.acceptOffer(id, offerId);
    }

    @PutMapping("/{offerId}/refuse")
    public OfferDto refuseOffer(@PathVariable UUID id, @PathVariable UUID offerId) {
        return offerService.refuseOffer(id, offerId);
    }
}
