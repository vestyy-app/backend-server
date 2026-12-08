package com.vestyy.backend.repository.chat;

import com.vestyy.backend.entity.chat.Message;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MessageRepository extends JpaRepository<Message, UUID> {
    Page<Message> findByChat_Id(UUID chatId, Pageable pageable);
}
