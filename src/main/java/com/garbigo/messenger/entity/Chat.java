package com.garbigo.messenger.entity;

import com.garbigo.messenger.enums.ChatType;
import lombok.Data;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.Id;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.mongodb.core.mapping.Document;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Data
@Document(collection = "chats")
public class Chat {

    @Id
    private String id;

    private ChatType chatType;

    // For private chat: two participants - always the real user ID (never email)
    private List<String> participantIds = new ArrayList<>();

    // Maps userId -> email, kept alongside participantIds for quick lookup/display
    // without needing a round trip to auth-service for every render.
    private Map<String, String> participantEmails = new HashMap<>();

    // For group chat
    private String groupId;

    private String lastMessageId;
    private LocalDateTime lastMessageAt;

    @CreatedDate
    private LocalDateTime createdAt;

    @LastModifiedDate
    private LocalDateTime updatedAt;

    private boolean isActive = true;

    // Users who flagged this chat as unread ("mark as unread"). Cleared when they open or read it.
    private List<String> markedUnreadBy = new ArrayList<>();

    // Explicit accessors so Spring Data can always read and write this property.
    public List<String> getMarkedUnreadBy() {
        return markedUnreadBy;
    }

    public void setMarkedUnreadBy(List<String> markedUnreadBy) {
        this.markedUnreadBy = markedUnreadBy == null ? new ArrayList<>() : markedUnreadBy;
    }

    // Users who deleted this chat from their own list. The other person keeps it, and it comes back for them when
    // a new message arrives or they open the chat again.
    private List<String> hiddenBy = new ArrayList<>();

    public List<String> getHiddenBy() {
        return hiddenBy;
    }

    public void setHiddenBy(List<String> hiddenBy) {
        this.hiddenBy = hiddenBy == null ? new ArrayList<>() : hiddenBy;
    }

    // Group-specific metadata cached in chat
    private String groupName;
    private String groupPhotoUrl;
}