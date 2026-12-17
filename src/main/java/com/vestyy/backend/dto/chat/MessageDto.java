package com.vestyy.backend.dto.chat;

import com.vestyy.backend.entity.chat.Message;
import com.vestyy.backend.entity.chat.SystemMessageType;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record MessageDto(
        UUID id,
        UUID chatId,
        UUID senderId,
        String content,
        boolean system,
        SystemMessageType systemType,
        Map<String, Object> params,
        Instant createdAt) {
    public static MessageDto from(Message message) {
        return new MessageDto(
                message.getId(),
                message.getChat().getId(),
                message.getSender() == null ? null : message.getSender().getId(),
                message.getContent(),
                message.isSystem(),
                message.getSystemType(),
                message.getParams(),
                message.getCreatedAt());
    }
}
