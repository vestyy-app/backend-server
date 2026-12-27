package com.vestyy.backend.controller.listing;

import com.vestio.common.entity.enums.ListingStatus;
import com.vestyy.backend.dto.common.PaginatedResult;
import com.vestyy.backend.dto.listing.ListingDto;
import com.vestyy.backend.dto.listing.ListingSearchFilters;
import com.vestyy.backend.dto.listing.ListingSummaryDto;
import com.vestyy.backend.security.auth.annotations.AuthRequired;
import com.vestyy.backend.service.listing.ListingService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * REST controller for managing product listings. Provides endpoints for creating, retrieving,
 * updating, and deleting listings.
 */
@RestController
@RequestMapping("/api/listings")
@RequiredArgsConstructor
public class ListingController {

    private final ListingService listingService;

    /**
     * Endpoint to create a new listing.
     *
     * @param dto The listing data transfer object.
     * @return A response entity containing the created listing DTO.
     */
    @AuthRequired
    @PostMapping
    public ResponseEntity<ListingDto> createListing(@Valid @RequestBody ListingDto dto) {
        return ResponseEntity.ok(listingService.createListing(dto));
    }

    @AuthRequired
    @PostMapping(path = "/{id}/assets", consumes = "multipart/form-data")
    public ResponseEntity<ListingDto> uploadListingAssets(
            @PathVariable UUID id,
            @RequestParam("images") @Size(min = 1, message = "At least one non-empty image is required")
                    List<MultipartFile> images) {
        return ResponseEntity.ok(listingService.uploadAssets(id, images));
    }

    @AuthRequired
    @PutMapping(path = "/{id}/assets", consumes = "multipart/form-data")
    public ResponseEntity<ListingDto> replaceListingAssets(
            @PathVariable UUID id,
            @RequestParam("images") @Size(min = 1, message = "At least one non-empty image is required")
                    List<MultipartFile> images) {
        return ResponseEntity.ok(listingService.replaceAssets(id, images));
    }

    /**
     * Endpoint to retrieve a specific listing by ID.
     *
     * @param id The UUID of the listing.
     * @return A response entity containing the listing DTO.
     */
    @GetMapping("/{id}")
    public ResponseEntity<ListingDto> getListing(@PathVariable UUID id) {
        return ResponseEntity.ok(listingService.getListing(id));
    }

    @GetMapping("/{id}/suggestions")
    public ResponseEntity<PaginatedResult<ListingSummaryDto>> getSuggestions(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "4") @Min(1) @Max(24) int size,
            @RequestParam(defaultValue = "0") @Min(0) int page) {
        return ResponseEntity.ok(listingService.getSuggestions(id, size, page));
    }

    @GetMapping("/{id}/publisher-listings")
    public ResponseEntity<PaginatedResult<ListingSummaryDto>> getPublisherListings(
            @PathVariable UUID id,
            @RequestParam(defaultValue = "4") @Min(1) @Max(24) int size,
            @RequestParam(defaultValue = "0") @Min(0) int page) {
        return ResponseEntity.ok(listingService.getPublisherListings(id, size, page));
    }

    /**
     * Endpoint to retrieve a page of available listings.
     *
     * @return A response entity containing listing summaries and pagination metadata.
     */
    @GetMapping
    public ResponseEntity<PaginatedResult<ListingSummaryDto>> getAllListings(
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "0") @Min(0) int page) {
        return ResponseEntity.ok(listingService.getAllListings(size, page));
    }

    /** Retrieves available listings across all categories, newest first. */
    @GetMapping("/latest")
    public ResponseEntity<PaginatedResult<ListingSummaryDto>> getLatestListings(
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "0") @Min(0) int page) {
        return ResponseEntity.ok(listingService.getAllListings(size, page));
    }

    @GetMapping("/search")
    public ResponseEntity<PaginatedResult<ListingSummaryDto>> searchListings(
            @Valid @ModelAttribute ListingSearchFilters filters,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "0") @Min(0) int page) {
        return ResponseEntity.ok(listingService.searchListings(filters, size, page));
    }

    /**
     * Endpoint to update an existing listing.
     *
     * @param id The UUID of the listing to update.
     * @param dto The updated listing data.
     * @return A response entity containing the updated listing DTO.
     */
    @AuthRequired
    @PutMapping("/{id}")
    public ResponseEntity<ListingDto> updateListing(@PathVariable UUID id, @Valid @RequestBody ListingDto dto) {
        return ResponseEntity.ok(listingService.updateListing(id, dto));
    }

    @AuthRequired
    @PostMapping("/{id}/sold")
    public ResponseEntity<ListingDto> markListingSold(@PathVariable UUID id) {
        return ResponseEntity.ok(listingService.markListingSold(id));
    }

    @AuthRequired
    @DeleteMapping("/{id}/sold")
    public ResponseEntity<ListingDto> relistListing(@PathVariable UUID id) {
        return ResponseEntity.ok(listingService.relistListing(id));
    }

    /**
     * Endpoint to delete a listing.
     *
     * @param id The UUID of the listing to delete.
     * @return A response entity with no content.
     */
    @AuthRequired
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteListing(@PathVariable UUID id) {
        listingService.deleteListing(id);
        return ResponseEntity.noContent().build();
    }

    /**
     * Saves a listing to the authenticated user's favorites.
     *
     * @param id The UUID of the listing.
     * @return A 200 OK response, including when the listing is already saved.
     */
    @AuthRequired
    @PostMapping("/{id}/favorite")
    public ResponseEntity<Void> addFavorite(@PathVariable UUID id) {
        listingService.addFavorite(id);
        return ResponseEntity.ok().build();
    }

    /**
     * Removes a listing from the authenticated user's favorites.
     *
     * @param id The UUID of the listing.
     * @return A 200 OK response, including when an existing listing was never saved.
     */
    @AuthRequired
    @DeleteMapping("/{id}/favorite")
    public ResponseEntity<Void> removeFavorite(@PathVariable UUID id) {
        listingService.removeFavorite(id);
        return ResponseEntity.ok().build();
    }

    /**
     * Retrieves the authenticated user's favorited listings, newest favorite first.
     *
     * @return A response containing the saved listings.
     */
    @AuthRequired
    @GetMapping("/favorites")
    public ResponseEntity<PaginatedResult<ListingSummaryDto>> getFavorites(
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(required = false) @Size(max = 100) List<UUID> listingIds) {
        return ResponseEntity.ok(listingService.getFavorites(size, page, listingIds));
    }

    @AuthRequired
    @GetMapping("/pending")
    public ResponseEntity<PaginatedResult<ListingSummaryDto>> getPendingListingsForUser(
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "0") @Min(0) int page) {
        return ResponseEntity.ok(listingService.getPendingListingsForUser(size, page));
    }

    @AuthRequired
    @GetMapping("/mine")
    public ResponseEntity<PaginatedResult<ListingSummaryDto>> getListingsForCurrentUser(
            @RequestParam(required = false) ListingStatus status,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "0") @Min(0) int page) {
        return ResponseEntity.ok(listingService.getListingsForCurrentUser(size, page, status));
    }
}
