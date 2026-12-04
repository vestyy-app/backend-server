package com.vestyy.backend.service;

import lombok.RequiredArgsConstructor;
import com.vestyy.backend.dto.ChatDto;
import com.vestyy.backend.dto.MessageDto;
import com.vestyy.backend.dto.PaginatedResult;
import com.vestyy.backend.mapper.PaginationMapper;
import com.vestyy.backend.dto.SendMessageRequest;
import com.vestyy.backend.entity.Chat;
import com.vestyy.backend.entity.Message;
import com.vestyy.backend.entity.User;
import com.vestyy.backend.http.errors.ErrorCode;
import com.vestyy.backend.http.errors.exception.BadRequestException;
import com.vestyy.backend.http.errors.exception.ResourceNotFoundException;
import com.vestyy.backend.repository.ChatRepository;
import com.vestyy.backend.repository.MessageRepository;
import com.vestyy.backend.security.UserContext;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
@RequiredArgsConstructor
public class ChatService {
    private final ChatRepository chatRepository;
    private final MessageRepository messageRepository;
    private final UserContext userContext;
    private final ChatMessageEvents chatMessageEvents;

    @Transactional(readOnly = true)
    public PaginatedResult<ChatDto> list(int page, int size) {
        UUID userId = userContext.getCurrentUser().getId();
        return PaginationMapper.from(chatRepository.findForParticipant(userId, PageRequest.of(page, size))
                .map(summary -> ChatDto.from(summary.getChat(), summary.getLastMessage(), summary.getListingCoverAssetKey())));
    }

    @Transactional(readOnly = true)
    public ChatDto get(UUID id) {
        ChatRepository.ChatSummary summary = chatRepository.findSummaryForParticipant(id, userContext.getCurrentUser().getId())
                .orElseThrow(() -> new ResourceNotFoundException(ErrorCode.ERR_RESOURCE_NOT_FOUND, "Chat not found"));
        return ChatDto.from(summary.getChat(), summary.getLastMessage(), summary.getListingCoverAssetKey());
    }

    @Transactional(readOnly = true)
    public PaginatedResult<MessageDto> messages(UUID id, int page, int size) {
        Chat chat = chatRepository.findByIdForParticipant(id, userContext.getCurrentUser().getId()).orElseThrow(() -> new ResourceNotFoundException(ErrorCode.ERR_RESOURCE_NOT_FOUND, "Chat not found"));
        return PaginationMapper.from(messageRepository.findByChat_Id(chat.getId(), PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id"))).map(MessageDto::from));
    }

    @Transactional
    public MessageDto send(UUID id, SendMessageRequest request) {
        User sender = userContext.getCurrentUser();
        Chat chat = chatRepository.findForMessage(id, sender.getId()).orElseThrow(() -> new ResourceNotFoundException(ErrorCode.ERR_RESOURCE_NOT_FOUND, "Chat not found"));
        if (request == null || request.getContent() == null || request.getContent().isBlank()
                || request.getContent().length() > Message.MAX_CONTENT_LENGTH) {
            throw new BadRequestException(ErrorCode.ERR_INVALID_MESSAGE, "Message content must contain 1 to 4000 characters");
        }
        Message message = new Message();
        message.setChat(chat);
        message.setSender(sender);
        message.setContent(request.getContent());
        message.setSystem(false);
        Message saved = messageRepository.saveAndFlush(message);
        chatMessageEvents.publish(saved);
        return MessageDto.from(saved);
    }
}
