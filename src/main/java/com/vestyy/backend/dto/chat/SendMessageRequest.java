package com.vestyy.backend.dto.chat;

import com.vestyy.backend.entity.chat.Message;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class SendMessageRequest {
    @NotBlank
    @Size(max = Message.MAX_CONTENT_LENGTH)
    private String content;
}
