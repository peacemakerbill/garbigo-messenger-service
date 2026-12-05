package com.garbigo.messenger.dto.response;

/**
 * What the messenger sees of the LiveKit media server, for the administrator's screen.
 *
 * @param state    HEALTHY, STARTING, DOWN, KEY_MISMATCH, DOCKER_UNAVAILABLE, NOT_CONFIGURED or UNMANAGED
 * @param ok       true when calls can be made right now
 * @param message  one plain sentence saying what is going on and, when something is wrong, what to do
 * @param managed  true when this service starts and repairs the server itself
 * @param url      the address the apps connect to
 * @param checkedAt when this was last checked (ISO time)
 * @param lastAction what this service last did to the server, empty if nothing yet
 */
public record CallServerStatus(String state, boolean ok, String message, boolean managed, String url,
                               String checkedAt, String lastAction) {
}
