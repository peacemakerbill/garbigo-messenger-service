package com.garbigo.messenger.client;

import com.garbigo.messenger.dto.request.UserEmailRequest;
import com.garbigo.messenger.dto.response.SocialStatusResponse;
import com.garbigo.messenger.dto.response.UserSummaryResponse;
import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;

/**
 * Garbigo auth-service, seen from the messenger.
 *
 * The messenger owns chats, messages, groups, statuses and calls. Everything about who a person is stays in
 * auth-service and is read through its /directory endpoints, always with the caller's own bearer token, so a person
 * only sees what any signed-in person can see. The one exception is the notification email, which is a service to
 * service call protected by the shared INTERNAL_API_KEY.
 */
@FeignClient(name = "auth-service", url = "${auth.service.url:http://localhost:8080}")
public interface AuthServiceClient {

    // ---- Who is calling, and who is that person ---------------------------------

    @GetMapping("/directory/me")
    UserSummaryResponse getCurrentUser(@RequestHeader("Authorization") String token);

    @GetMapping("/directory/users/{userId}")
    UserSummaryResponse getUserSummary(@PathVariable("userId") String userId,
                                       @RequestHeader("Authorization") String token);

    @GetMapping("/directory/search")
    List<UserSummaryResponse> searchUsers(@RequestParam("query") String query,
                                          @RequestHeader("Authorization") String token);

    @GetMapping("/directory/users")
    List<UserSummaryResponse> getAllUsers(@RequestHeader("Authorization") String token);

    // ---- The follow graph that statuses are shared along ------------------------

    @GetMapping("/directory/me/following")
    List<UserSummaryResponse> getMyFollowing(@RequestHeader("Authorization") String token);

    @GetMapping("/directory/me/followers")
    List<UserSummaryResponse> getMyFollowers(@RequestHeader("Authorization") String token);

    /** Answers {"following": true|false}: does the caller follow the target person. */
    @GetMapping("/directory/follows/{targetId}")
    SocialStatusResponse getFollowStatus(@PathVariable("targetId") String targetId,
                                         @RequestHeader("Authorization") String token);

    // ---- Email (internal, protected by the shared service key) ------------------

    /** Asks auth-service to email one user. The address never leaves auth-service. */
    @PostMapping("/internal/notifications/email")
    void sendUserEmail(@RequestBody UserEmailRequest request,
                       @RequestHeader("X-Internal-Api-Key") String apiKey);
}
