package com.vestyy.backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;
import com.vestyy.backend.entity.Message;

@Getter
@Setter
public class SendMessageRequest {
    @NotBlank
    @Size(max = Message.MAX_CONTENT_LENGTH)
    private String content;
}
