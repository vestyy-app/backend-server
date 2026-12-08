package com.vestyy.backend.dto.listing;

import java.util.UUID;

/** One scalar collection value belonging to a listing card. */
public record ListingSummaryValueDto(UUID listingId, String value) { }
