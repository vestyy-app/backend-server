package com.vestyy.backend.service.chat;

import com.vestio.common.error.BadRequestException;
import com.vestio.common.error.ResourceNotFoundException;
import com.vestyy.backend.dto.chat.ChatDto;
import com.vestyy.backend.dto.chat.MessageDto;
import com.vestyy.backend.dto.chat.SendMessageRequest;
import com.vestyy.backend.dto.common.PaginatedResult;
import com.vestyy.backend.entity.chat.Chat;
import com.vestyy.backend.entity.chat.Message;
import com.vestyy.backend.entity.store.Store;
import com.vestyy.backend.entity.store.StoreCapability;
import com.vestyy.backend.entity.user.User;
import com.vestyy.backend.http.common.ApiErrorCode;
import com.vestyy.backend.mapper.common.PaginationMapper;
import com.vestyy.backend.repository.chat.ChatRepository;
import com.vestyy.backend.repository.chat.MessageRepository;
import com.vestyy.backend.security.auth.UserContext;
import com.vestyy.backend.service.permission.PermissionService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ChatService {
    private final ChatRepository chatRepository;
    private final MessageRepository messageRepository;
    private final UserContext userContext;
    private final ChatMessageEvents chatMessageEvents;
    private final PermissionService permissions;

    private UUID activeStoreId() {
        Store store = userContext.getActiveStore();
        return store == null
                ? null
                : permissions
                        .requireStore(store.getId(), StoreCapability.MANAGE_CONVERSATIONS)
                        .getId();
    }

    /**
     * Returns chats in which the current user is a participant, with the latest message and listing
     * cover.
     *
     * @param page zero-based page index; must be non-negative
     * @param size maximum items per page; must be positive
     * @return chat summaries and pagination metadata
     */
    @Transactional(readOnly = true)
    public PaginatedResult<ChatDto> list(int page, int size) {
        UUID userId = userContext.getCurrentUser().getId();
        return PaginationMapper.from(chatRepository
                .findForParticipantInContext(userId, activeStoreId(), PageRequest.of(page, size))
                .map(summary ->
                        ChatDto.from(summary.getChat(), summary.getLastMessage(), summary.getListingCoverAssetKey())));
    }

    /**
     * Retrieves a chat visible to the current user, with its latest message and listing cover.
     *
     * @param id chat ID
     * @return chat summary
     * @throws ResourceNotFoundException if the chat does not exist or the current user is not a
     *     participant
     */
    @Transactional(readOnly = true)
    public ChatDto get(UUID id) {
        ChatRepository.ChatSummary summary = chatRepository
                .findSummaryForParticipantInContext(
                        id, userContext.getCurrentUser().getId(), activeStoreId())
                .orElseThrow(
                        () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "Chat not found"));
        return ChatDto.from(summary.getChat(), summary.getLastMessage(), summary.getListingCoverAssetKey());
    }

    /**
     * Returns chat messages newest first, restricted to the current user's chats.
     *
     * @param id chat ID
     * @param page zero-based page index; must be non-negative
     * @param size maximum items per page; must be positive
     * @return message DTOs and pagination metadata
     * @throws ResourceNotFoundException if the chat does not exist or the current user is not a
     *     participant
     */
    @Transactional(readOnly = true)
    public PaginatedResult<MessageDto> messages(UUID id, int page, int size) {
        Chat chat = chatRepository
                .findByIdForParticipantInContext(
                        id, userContext.getCurrentUser().getId(), activeStoreId())
                .orElseThrow(
                        () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "Chat not found"));
        return PaginationMapper.from(messageRepository
                .findByChat_Id(
                        chat.getId(), PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "createdAt", "id")))
                .map(MessageDto::from));
    }

    /**
     * Saves a participant's message and schedules realtime delivery to both participants after
     * commit.
     *
     * @param id chat ID
     * @param request message content; must be non-blank and at most 4000 characters
     * @return persisted message
     * @throws ResourceNotFoundException if the chat does not exist or the sender is not a
     *     participant
     * @throws BadRequestException if the message content is missing, blank or too long
     */
    @Transactional
    public MessageDto send(UUID id, SendMessageRequest request) {
        User sender = userContext.getCurrentUser();
        Chat chat = chatRepository
                .findForMessageInContext(id, sender.getId(), activeStoreId())
                .orElseThrow(
                        () -> new ResourceNotFoundException(ApiErrorCode.ERR_RESOURCE_NOT_FOUND, "Chat not found"));
        if (request == null
                || request.getContent() == null
                || request.getContent().isBlank()
                || request.getContent().length() > Message.MAX_CONTENT_LENGTH) {
            throw new BadRequestException(
                    ApiErrorCode.ERR_INVALID_MESSAGE, "Message content must contain 1 to 4000 characters");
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
