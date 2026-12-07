package com.vestyy.backend.dto;

import java.util.UUID;

/** One scalar collection value belonging to a listing card. */
public record ListingSummaryValueDto(UUID listingId, String value) { }
