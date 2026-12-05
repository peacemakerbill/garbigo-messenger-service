package com.garbigo.messenger.controller;

import com.garbigo.messenger.dto.response.CallServerStatus;
import com.garbigo.messenger.dto.response.UserSummaryResponse;
import com.garbigo.messenger.exception.HttpStatusException;
import com.garbigo.messenger.security.CurrentUserResolver;
import com.garbigo.messenger.service.LiveKitSupervisor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The LiveKit media server, for administrators only. GET says whether calls can be made right now. POST /start starts it if
 * it is down. POST /repair recreates its containers so they pick up the key this service uses.
 */
@RestController
@RequestMapping("/api/call-server")
public class CallServerController {

    private final LiveKitSupervisor supervisor;
    private final CurrentUserResolver currentUserResolver;

    public CallServerController(LiveKitSupervisor supervisor, CurrentUserResolver currentUserResolver) {
        this.supervisor = supervisor;
        this.currentUserResolver = currentUserResolver;
    }

    @GetMapping
    public ResponseEntity<CallServerStatus> status(@RequestHeader("Authorization") String authHeader) {
        requireAdmin(authHeader);
        return ResponseEntity.ok(supervisor.check());
    }

    @PostMapping("/start")
    public ResponseEntity<CallServerStatus> start(@RequestHeader("Authorization") String authHeader) {
        requireAdmin(authHeader);
        return ResponseEntity.ok(supervisor.ensureRunning(false));
    }

    @PostMapping("/repair")
    public ResponseEntity<CallServerStatus> repair(@RequestHeader("Authorization") String authHeader) {
        requireAdmin(authHeader);
        return ResponseEntity.ok(supervisor.ensureRunning(true));
    }

    private UserSummaryResponse requireAdmin(String authHeader) {
        UserSummaryResponse me = currentUserResolver.resolve(authHeader);
        if (!"ADMIN".equalsIgnoreCase(me.getRole())) {
            throw HttpStatusException.forbidden("Only an administrator can see or change the call server");
        }
        return me;
    }
}
