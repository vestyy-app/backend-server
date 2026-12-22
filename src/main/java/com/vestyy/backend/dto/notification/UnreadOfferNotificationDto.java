package com.vestyy.backend.dto.notification;

import java.util.UUID;

/** Minimal references needed for the offer badge and marking visible offers read. */
public record UnreadOfferNotificationDto(UUID id, String offerId) {}
