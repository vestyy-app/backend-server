package com.vestyy.backend.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.RequiredArgsConstructor;
import com.vestyy.backend.dto.ChatDto;
import com.vestyy.backend.dto.MessageDto;
import com.vestyy.backend.dto.PaginatedResult;
import com.vestyy.backend.dto.SendMessageRequest;
import com.vestyy.backend.security.AuthRequired;
import com.vestyy.backend.service.ChatService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@AuthRequired
@RestController
@RequestMapping("/api/chats")
@RequiredArgsConstructor
public class ChatController {
    private final ChatService chatService;

    @GetMapping
    public PaginatedResult<ChatDto> list(@RequestParam(defaultValue = "0") @Min(0) int page,
                                         @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return chatService.list(page, size);
    }

    @GetMapping("/{id}")
    public ChatDto get(@PathVariable UUID id) {
        return chatService.get(id);
    }

    @GetMapping("/{id}/messages")
    public PaginatedResult<MessageDto> messages(@PathVariable UUID id,
                                                @RequestParam(defaultValue = "0") @Min(0) int page,
                                                @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return chatService.messages(id, page, size);
    }

    @PostMapping("/{id}/messages")
    @ResponseStatus(HttpStatus.CREATED)
    public MessageDto send(@PathVariable UUID id, @Valid @RequestBody SendMessageRequest request) {
        return chatService.send(id, request);
    }
}
