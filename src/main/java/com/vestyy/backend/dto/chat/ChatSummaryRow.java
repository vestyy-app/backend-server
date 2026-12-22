package com.vestyy.backend.dto.chat;

import com.vestyy.backend.entity.chat.SystemMessageType;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** Scalar inbox projection including only the latest message's public fields. */
public record ChatSummaryRow(
        UUID id,
        UUID offerId,
        UUID listingId,
        String listingTitle,
        UUID cover,
        UUID ownerId,
        String ownerFirstName,
        String ownerLastName,
        UUID buyerId,
        String buyerFirstName,
        String buyerLastName,
        String buyerProfileImageKey,
        Instant createdAt,
        UUID storeId,
        String shopName,
        UUID messageId,
        UUID senderId,
        String content,
        Boolean system,
        SystemMessageType systemType,
        Map<String, Object> params,
        Instant messageCreatedAt) {
    public ChatDto toDto() {
        MessageDto message = messageId == null
                ? null
                : new MessageDto(
                        messageId,
                        id,
                        senderId,
                        content,
                        Boolean.TRUE.equals(system),
                        systemType,
                        params,
                        messageCreatedAt);
        return new ChatDto(
                id,
                offerId,
                listingId,
                listingTitle,
                cover,
                ownerId,
                storeId == null ? name(ownerFirstName, ownerLastName) : shopName,
                buyerId,
                name(buyerFirstName, buyerLastName),
                buyerProfileImageKey,
                createdAt,
                message,
                storeId);
    }

    private String name(String first, String last) {
        return Stream.of(first, last)
                .filter(part -> part != null && !part.isBlank())
                .map(String::strip)
                .collect(Collectors.joining(" "));
    }
}
