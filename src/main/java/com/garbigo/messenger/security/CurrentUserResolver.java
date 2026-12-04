package com.garbigo.messenger.security;

import com.garbigo.messenger.client.AuthServiceClient;
import com.garbigo.messenger.dto.response.UserSummaryResponse;
import com.garbigo.messenger.exception.DownstreamServiceException;
import com.garbigo.messenger.exception.HttpStatusException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Turns an Authorization header into the caller's real user (Mongo id and
 * email) through auth-service /directory/me.
 *
 * The JWT subject is the username, so Authentication.getName() on a REST
 * request is a username, never a user id. Anything that compares against
 * chat participants must go through here.
 */
@Component
@RequiredArgsConstructor
public class CurrentUserResolver {

    private final AuthServiceClient authServiceClient;

    public UserSummaryResponse resolve(String authHeader) {
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            throw HttpStatusException.unauthorized("Missing or invalid Authorization header");
        }
        UserSummaryResponse user;
        try {
            user = authServiceClient.getCurrentUser(authHeader);
        } catch (feign.FeignException e) {
            if (e.status() == 401 || e.status() == 403) {
                throw HttpStatusException.unauthorized("Token was rejected by auth-service");
            }
            throw new DownstreamServiceException("auth-service", "Failed to resolve current user", e);
        }
        if (user == null || user.getId() == null) {
            throw HttpStatusException.unauthorized("Unable to resolve current user from token");
        }
        return user;
    }
}
