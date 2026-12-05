package com.garbigo.messenger.service;

import com.garbigo.messenger.dto.response.ChatResponse;
import com.garbigo.messenger.dto.response.LocationInfo;
import com.garbigo.messenger.dto.response.MessageResponse;
import com.garbigo.messenger.dto.response.UserSummaryResponse;
import com.garbigo.messenger.entity.Chat;
import com.garbigo.messenger.enums.ChatType;
import com.garbigo.messenger.exception.ChatNotFoundException;
import com.garbigo.messenger.exception.HttpStatusException;
import com.garbigo.messenger.util.UserNames;
import com.garbigo.messenger.repository.ChatRepository;
import com.garbigo.messenger.repository.GroupRepository;
import com.garbigo.messenger.repository.MessageRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class ChatService {

    private final ChatRepository chatRepository;
    private final MessageRepository messageRepository;
    private final GroupRepository groupRepository;
    private final GroupService groupService;
    private final PresenceService presenceService;
    private final UserService userService;

    /**
     * Get or create private chat between two users.
     * Always stores the real userId in participantIds, and keeps a
     * userId -> email lookup in participantEmails.
     *
     * If an existing chat is found but is missing email data (e.g. was
     * created before this fix, or previously stored an email instead of
     * an ID), this heals it in place rather than leaving stale data.
     */
    /**
     * Result of getOrCreatePrivateChat: the chat's ID, plus whether it
     * was just created by this call (false = it already existed).
     */
    public record PrivateChatResult(String chatId, boolean created) {}

    /**
     * Get or create private chat between two users.
     * Always stores the real userId in participantIds, and keeps a
     * userId -> email lookup in participantEmails.
     *
     * If an existing chat is found but is missing email data (e.g. was
     * created before this fix, or previously stored an email instead of
     * an ID), this heals it in place rather than leaving stale data.
     */
    public PrivateChatResult getOrCreatePrivateChat(String userId1, String email1, String userId2, String email2) {
        if (userId1 == null || userId2 == null || userId1.equals(userId2)) {
            throw new IllegalArgumentException("You cannot create a chat with yourself");
        }
        Optional<Chat> existing = chatRepository.findPrivateChatBetween(userId1, userId2);

        if (existing.isPresent()) {
            Chat chat = existing.get();
            boolean needsHealing = healParticipants(chat, userId1, email1, userId2, email2);
            // Opening the chat again brings it back for someone who had deleted it from their list.
            needsHealing = chat.getHiddenBy().remove(userId1) || needsHealing;
            if (needsHealing) {
                chatRepository.save(chat);
                log.info("Healed participant data for existing chat {}", chat.getId());
            }
            log.info("Private chat already exists between {} and {} - returning existing chat {}",
                    userId1, userId2, chat.getId());
            return new PrivateChatResult(chat.getId(), false);
        }

        Chat newChat = new Chat();
        newChat.setChatType(ChatType.PRIVATE);
        newChat.getParticipantIds().add(userId1);
        newChat.getParticipantIds().add(userId2);
        newChat.getParticipantEmails().put(userId1, email1);
        newChat.getParticipantEmails().put(userId2, email2);
        newChat.setCreatedAt(LocalDateTime.now());
        newChat.setActive(true);

        Chat saved = chatRepository.save(newChat);
        log.info("New private chat created between {} ({}) and {} ({})", userId1, email1, userId2, email2);
        return new PrivateChatResult(saved.getId(), true);
    }

    /**
     * Ensures participantIds contains real IDs (not emails) and that
     * participantEmails is fully populated. Returns true if the chat
     * document was modified and needs saving.
     */
    private boolean healParticipants(Chat chat, String userId1, String email1, String userId2, String email2) {
        boolean modified = false;

        // Replace any participant entry that looks like an email (contains "@")
        // with the correct real userId.
        List<String> ids = chat.getParticipantIds();
        for (int i = 0; i < ids.size(); i++) {
            String current = ids.get(i);
            if (current.contains("@")) {
                if (current.equalsIgnoreCase(email1)) {
                    ids.set(i, userId1);
                    modified = true;
                } else if (current.equalsIgnoreCase(email2)) {
                    ids.set(i, userId2);
                    modified = true;
                }
            }
        }

        if (!chat.getParticipantEmails().containsKey(userId1) || chat.getParticipantEmails().get(userId1) == null) {
            chat.getParticipantEmails().put(userId1, email1);
            modified = true;
        }
        if (!chat.getParticipantEmails().containsKey(userId2) || chat.getParticipantEmails().get(userId2) == null) {
            chat.getParticipantEmails().put(userId2, email2);
            modified = true;
        }

        return modified;
    }

    /**
     * Get all chats for current user (Private + Groups)
     *
     * @param userId      the current user's real ID (for filtering/ownership)
     * @param authToken   the caller's raw "Bearer &lt;jwt&gt;" header, forwarded
     *                    to auth-service for enrichment (sender names, other
     *                    participant's full profile). Must be the real token -
     *                    NOT the userId - since it's used for actual Feign auth.
     * @param currentUser the already-resolved profile of the logged-in user
     *                    (fetched once by the controller via /directory/me),
     *                    passed through here to avoid re-fetching it per chat.
     */
    public List<ChatResponse> getUserChats(String userId, String authToken, UserSummaryResponse currentUser) {
        List<Chat> chats = chatRepository.findByParticipantIdsContainingAndIsActiveTrue(userId).stream()
                .filter(chat -> !chat.getHiddenBy().contains(userId))
                .toList();

        // Enrich currentUser with their own presence once, reused across all chats.
        var selfPresence = presenceService.getPresence(userId);
        currentUser.setOnline(selfPresence.isOnline());
        currentUser.setLastSeen(selfPresence.getLastSeen());

        return collapseDuplicates(chats.stream()
                .map(chat -> convertToChatResponse(chat, userId, authToken, currentUser))
                .toList());
    }

    /**
     * One row per person. When two private chats exist with the same person, which happens when one of them was made
     * from an email and the other from an id, the one with the latest message is shown and the unread counts are added
     * together so nothing unread is hidden.
     */
    private List<ChatResponse> collapseDuplicates(List<ChatResponse> chats) {
        Map<String, ChatResponse> byPerson = new LinkedHashMap<>();
        List<ChatResponse> out = new ArrayList<>();
        for (ChatResponse c : chats) {
            String other = (c.getChatType() == ChatType.PRIVATE && c.getOtherUser() != null) ? c.getOtherUser().getId() : null;
            if (other == null) {
                out.add(c);
                continue;
            }
            ChatResponse kept = byPerson.get(other);
            if (kept == null) {
                byPerson.put(other, c);
                out.add(c);
                continue;
            }
            boolean candidateNewer = kept.getLastMessageAt() == null
                    || (c.getLastMessageAt() != null && c.getLastMessageAt().isAfter(kept.getLastMessageAt()));
            ChatResponse winner = candidateNewer ? c : kept;
            ChatResponse loser = candidateNewer ? kept : c;
            winner.setUnreadCount(winner.getUnreadCount() + loser.getUnreadCount());
            winner.setMarkedUnread(winner.isMarkedUnread() || loser.isMarkedUnread());
            if (winner != kept) {
                out.set(out.indexOf(kept), winner);
                byPerson.put(other, winner);
            }
        }
        return out;
    }

    /**
     * Convert Chat entity to ChatResponse with proper group details
     */
    private ChatResponse convertToChatResponse(Chat chat, String currentUserId, String authToken, UserSummaryResponse currentUser) {
        ChatResponse response = new ChatResponse();
        response.setId(chat.getId());
        response.setChatType(chat.getChatType());
        response.setParticipantIds(chat.getParticipantIds());
        response.setGroupId(chat.getGroupId());
        response.setLastMessageAt(chat.getLastMessageAt());
        response.setCurrentUser(currentUser);

        // Last Message Preview
        if (chat.getLastMessageId() != null) {
            messageRepository.findById(chat.getLastMessageId())
                    .ifPresent(msg -> {
                        MessageResponse lastMsg = new MessageResponse();
                        lastMsg.setId(msg.getId());
                        lastMsg.setChatId(msg.getChatId());
                        lastMsg.setStatus(msg.getStatus());
                        // The client needs these to tell whether the last message is already read.
                        lastMsg.setReadBy(msg.getReadBy());
                        lastMsg.setMentionedUserIds(msg.getMentionedUserIds());
                        lastMsg.setMentionAll(msg.isMentionAll());
                        lastMsg.setDeleted(msg.isDeletedForEveryone());
                        lastMsg.setEditedAt(msg.getEditedAt());
                        lastMsg.setFileName(msg.getFileName());
                        lastMsg.setMimeType(msg.getMimeType());
                        lastMsg.setAttachmentId(msg.getAttachmentId());
                        lastMsg.setCallId(msg.getCallId());
                        lastMsg.setLocation(msg.isDeletedForEveryone() ? null
                                : LocationInfo.of(msg.getLocation(), LocalDateTime.now()));
                        lastMsg.setContent(msg.isDeletedForEveryone() ? "This message was deleted" : msg.getContent());
                        lastMsg.setCreatedAt(msg.getCreatedAt());
                        lastMsg.setSenderId(msg.getSenderId());
                        lastMsg.setMessageType(msg.getMessageType());
                        lastMsg.setMediaUrl(msg.getMediaUrl());

                        try {
                            UserSummaryResponse sender = userService.getUserSummary(msg.getSenderId(), authToken);
                            lastMsg.setSenderName(UserNames.full(sender));
                            lastMsg.setSenderProfilePic(sender.getProfilePictureUrl());
                        } catch (Exception e) {
                            lastMsg.setSenderName("Unknown User");
                        }

                        response.setLastMessage(lastMsg);
                    });
        }

        // Unread count
        long unread = messageRepository.countUnreadFor(chat.getId(), currentUserId);
        response.setUnreadCount((int) unread);
        response.setMarkedUnread(chat.getMarkedUnreadBy().contains(currentUserId));

        // Private Chat
        if (chat.getChatType() == ChatType.PRIVATE) {
            String otherUserId = chat.getParticipantIds().stream()
                    .filter(id -> !id.equals(currentUserId))
                    .findFirst()
                    .orElse(null);

            if (otherUserId != null) {
                var presence = presenceService.getPresence(otherUserId);
                response.setOnline(presence.isOnline());
                if (presence.getLastSeen() != null) {
                    response.setLastSeen(presence.getLastSeen());
                }

                try {
                    UserSummaryResponse otherUser = userService.getUserSummary(otherUserId, authToken);
                    otherUser.setOnline(presence.isOnline());
                    otherUser.setLastSeen(presence.getLastSeen());
                    response.setOtherUser(otherUser);
                } catch (Exception e) {
                    log.warn("Could not enrich other participant {} for chat {}: {}",
                            otherUserId, chat.getId(), e.getMessage());
                }
            }
        } 
        // Group Chat - Improved handling
        else if (chat.getChatType() == ChatType.GROUP && chat.getGroupId() != null) {
            groupRepository.findById(chat.getGroupId()).ifPresent(group -> {
                response.setGroupName(group.getName());
                response.setGroupPhotoUrl(group.getGroupPhotoUrl());
                response.setAdminId(group.getAdminId());
                response.setMemberCount(group.getMemberIds().size());
            });
        }

        return response;
    }

    /**
     * Check if user can access this chat (used for security validation)
     */
    public boolean canAccessChat(String chatId, String userId) {
        if (chatId == null || userId == null) return false;

        Optional<Chat> chatOpt = chatRepository.findById(chatId);
        if (chatOpt.isEmpty()) return false;

        Chat chat = chatOpt.get();
        if (!chat.isActive()) return false;

        if (chat.getChatType() == ChatType.PRIVATE) {
            return chat.getParticipantIds().contains(userId);
        } else if (chat.getChatType() == ChatType.GROUP && chat.getGroupId() != null) {
            return groupService.isUserMemberOfGroup(chat.getGroupId(), userId);
        }

        return false;
    }

    /**
     * Update last message in chat
     */
    public void updateLastMessage(String chatId, String messageId) {
        Chat chat = chatRepository.findById(chatId)
                .orElseThrow(() -> new ChatNotFoundException("Chat not found: " + chatId));
        
        chat.setLastMessageId(messageId);
        chat.setLastMessageAt(LocalDateTime.now());
        // A new message brings the chat back for anyone who had deleted it from their list.
        chat.getHiddenBy().clear();
        chatRepository.save(chat);
    }

    /**
     * Soft delete / archive chat
     */
    public void deleteChat(String chatId, String userId) {
        Chat chat = chatRepository.findByIdAndIsActiveTrue(chatId)
                .orElseThrow(() -> new ChatNotFoundException("Chat not found with id: " + chatId));

        if (!chat.getParticipantIds().contains(userId)) {
            throw HttpStatusException.forbidden("You are not a participant of this chat");
        }
        if (chat.getChatType() == ChatType.GROUP) {
            throw HttpStatusException.badRequest("Leave the group instead of deleting its chat");
        }

        // Deleting removes the chat from this person's list only. The other person keeps their copy, and it returns here
        // if either of you writes again. Every chat with the same person goes, so no duplicate is left behind.
        String other = chat.getParticipantIds().stream().filter(id -> !id.equals(userId)).findFirst().orElse(null);
        List<Chat> toHide = new ArrayList<>(List.of(chat));
        if (other != null) {
            for (Chat twin : chatRepository.findAllPrivateChatsBetween(userId, other)) {
                if (!twin.getId().equals(chat.getId())) toHide.add(twin);
            }
        }
        for (Chat c : toHide) {
            if (!c.getHiddenBy().contains(userId)) c.getHiddenBy().add(userId);
            c.getMarkedUnreadBy().remove(userId);
            if (c.getHiddenBy().containsAll(c.getParticipantIds())) c.setActive(false);
            c.setUpdatedAt(LocalDateTime.now());
            chatRepository.save(c);
        }

        log.info("Chat {} removed from the list of user {}", chatId, userId);
    }

    /**
     * Check if user is participant in chat
     */
    public boolean isUserInChat(String chatId, String userId) {
        Optional<Chat> chatOpt = chatRepository.findById(chatId);
        return chatOpt.map(chat -> chat.getParticipantIds().contains(userId)).orElse(false);
    }

    /**
     * The other person in a private chat, or empty when the chat is not a
     * private chat the user belongs to.
     */
    public Optional<String> otherParticipant(String chatId, String userId) {
        return chatRepository.findByIdAndIsActiveTrue(chatId)
                .filter(chat -> chat.getChatType() == ChatType.PRIVATE && chat.getParticipantIds().contains(userId))
                .flatMap(chat -> chat.getParticipantIds().stream().filter(id -> !id.equals(userId)).findFirst());
    }

    /** Flags the chat as unread for this user ("mark as unread"). */
    public void markChatUnread(String chatId, String userId) {
        Chat chat = requireParticipant(chatId, userId);
        if (!chat.getMarkedUnreadBy().contains(userId)) {
            chat.getMarkedUnreadBy().add(userId);
            chatRepository.save(chat);
        }
    }

    /** Removes the manual unread flag for this user. */
    public void clearMarkedUnread(String chatId, String userId) {
        Chat chat = requireParticipant(chatId, userId);
        if (chat.getMarkedUnreadBy().remove(userId)) {
            chatRepository.save(chat);
        }
    }

    private Chat requireParticipant(String chatId, String userId) {
        if (!canAccessChat(chatId, userId)) {
            throw HttpStatusException.forbidden("You are not a member of this chat");
        }
        return chatRepository.findById(chatId)
                .orElseThrow(() -> new ChatNotFoundException("Chat not found: " + chatId));
    }
}