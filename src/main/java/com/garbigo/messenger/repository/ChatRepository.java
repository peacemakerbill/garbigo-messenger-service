package com.garbigo.messenger.repository;

import com.garbigo.messenger.entity.Chat;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.Query;

import java.util.List;
import java.util.Optional;

public interface ChatRepository extends MongoRepository<Chat, String> {

    List<Chat> findByParticipantIdsContaining(String userId);

    List<Chat> findByParticipantIdsContainingAndIsActiveTrue(String userId);

    @Query("{'participantIds': {$all: [?0, ?1]}, 'chatType': 'PRIVATE', 'isActive': true}")
    List<Chat> findAllPrivateChatsBetween(String userId1, String userId2);

    /**
     * The chat these two people actually use: the one with the latest message. Old duplicates never turn this into an
     * error, which a single-result query would.
     */
    default Optional<Chat> findPrivateChatBetween(String userId1, String userId2) {
        return findAllPrivateChatsBetween(userId1, userId2).stream()
                .max(java.util.Comparator.comparing((Chat c) -> c.getLastMessageAt() != null
                        ? c.getLastMessageAt()
                        : (c.getCreatedAt() != null ? c.getCreatedAt() : java.time.LocalDateTime.MIN)));
    }

    List<Chat> findByGroupId(String groupId);

    Optional<Chat> findByIdAndIsActiveTrue(String id);

    // Find group chat by groupId
    Optional<Chat> findByGroupIdAndChatType(String groupId, String chatType);
}