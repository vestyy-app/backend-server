package com.vestyy.backend.dto.chat;

import com.vestyy.backend.entity.chat.Chat;
import com.vestyy.backend.entity.chat.Message;
import com.vestyy.backend.entity.user.User;
import java.time.Instant;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public record ChatDto(
        UUID id,
        UUID offerId,
        UUID listingId,
        String listingTitle,
        UUID listingCoverAssetKey,
        UUID ownerId,
        String ownerName,
        UUID buyerId,
        String buyerName,
        String buyerProfileImageKey,
        Instant createdAt,
        MessageDto lastMessage,
        UUID storeId) {
    public static ChatDto from(Chat chat, Message lastMessage, UUID listingCoverAssetKey) {
        return new ChatDto(
                chat.getId(),
                chat.getOffer().getId(),
                chat.getListing().getId(),
                chat.getListing().getTitle(),
                listingCoverAssetKey,
                chat.getOwner().getId(),
                chat.getListing().getStore() == null
                        ? name(chat.getOwner())
                        : chat.getListing().getStore().getShopName(),
                chat.getBuyer().getId(),
                name(chat.getBuyer()),
                chat.getBuyer().getProfileImageKey(),
                chat.getCreatedAt(),
                lastMessage == null ? null : MessageDto.from(lastMessage),
                chat.getListing().getStore() == null
                        ? null
                        : chat.getListing().getStore().getId());
    }

    private static String name(User user) {
        return Stream.of(user.getFirstName(), user.getLastName())
                .filter(part -> part != null && !part.isBlank())
                .map(String::strip)
                .collect(Collectors.joining(" "));
    }
}
