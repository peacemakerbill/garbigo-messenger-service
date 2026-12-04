package com.garbigo.messenger.controller;

import com.garbigo.messenger.service.ChatService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;

/**
 * Service to service endpoints for the rest of the Garbigo platform. They are not reachable by end users: every call
 * must carry the shared INTERNAL_API_KEY in the X-Internal-Api-Key header, the same key auth-service checks.
 *
 * POST /internal/chats/direct
 * Body: { "userIdA", "emailA", "userIdB", "emailB" }
 * Makes sure a private chat exists between two people, creating it when it does not, and answers
 * { "chatId", "created" }. The collection-service calls it when a collector is assigned to a pickup, so the client and
 * the collector find each other in their chat lists straight away.
 */
@Slf4j
@RestController
@RequestMapping("/internal")
public class InternalChatController {

    private final ChatService chatService;
    private final String apiKey;

    public InternalChatController(ChatService chatService, @Value("${auth.service.api-key:}") String apiKey) {
        this.chatService = chatService;
        this.apiKey = apiKey;
    }

    public record DirectChatRequest(String userIdA, String emailA, String userIdB, String emailB) {
    }

    @PostMapping("/chats/direct")
    public ResponseEntity<Map<String, Object>> direct(
            @RequestHeader(value = "X-Internal-Api-Key", required = false) String provided,
            @RequestBody DirectChatRequest request) {

        if (apiKey == null || apiKey.isBlank()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("message", "INTERNAL_API_KEY is not set on the messenger"));
        }
        if (provided == null || !MessageDigest.isEqual(
                provided.getBytes(StandardCharsets.UTF_8), apiKey.getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("message", "Invalid internal API key"));
        }
        if (request == null || isBlank(request.userIdA()) || isBlank(request.userIdB())) {
            return ResponseEntity.badRequest().body(Map.of("message", "userIdA and userIdB are required"));
        }
        if (request.userIdA().equals(request.userIdB())) {
            return ResponseEntity.badRequest().body(Map.of("message", "A chat needs two different people"));
        }

        ChatService.PrivateChatResult result = chatService.getOrCreatePrivateChat(
                request.userIdA(), request.emailA(), request.userIdB(), request.emailB());
        log.info("Direct chat {} between {} and {} (created: {})",
                result.chatId(), request.userIdA(), request.userIdB(), result.created());
        return ResponseEntity.ok(Map.of("chatId", result.chatId(), "created", result.created()));
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
