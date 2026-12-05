package com.garbigo.messenger.service;

import com.garbigo.messenger.config.CallProperties;
import com.garbigo.messenger.dto.response.CallServerStatus;
import com.garbigo.messenger.exception.HttpStatusException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Keeps the LiveKit media server running, so nobody has to start it by hand.
 *
 * Every half minute, and before a call is started or joined, it asks LiveKit a harmless question. If nothing answers it runs
 * "docker compose up -d" in deploy/livekit. If something answers but does not know our key (LiveKit was started with an
 * older .env), it recreates the containers once so they pick up the key this service really uses. The key and secret are
 * handed to Compose directly, so a value an administrator saved on the dashboard wins over the .env file.
 *
 * It never loops: after a failed start it waits a minute before trying again on its own, and a key mismatch it could not fix
 * is reported instead of retried until an administrator presses the repair button. It only ever runs Docker with fixed
 * arguments. Set LIVEKIT_MANAGE=false to switch it off when LiveKit is run some other way.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LiveKitSupervisor {

    public static final String HEALTHY = "HEALTHY";
    public static final String STARTING = "STARTING";
    public static final String DOWN = "DOWN";
    public static final String KEY_MISMATCH = "KEY_MISMATCH";
    public static final String DOCKER_UNAVAILABLE = "DOCKER_UNAVAILABLE";
    public static final String NOT_CONFIGURED = "NOT_CONFIGURED";
    public static final String UNMANAGED = "UNMANAGED";

    private static final long FRESH_MILLIS = 15_000;
    private static final long RETRY_AFTER_FAILURE_MILLIS = 60_000;
    private static final int COMPOSE_TIMEOUT_SECONDS = 240;
    private static final int WAIT_FOR_HEALTHY_SECONDS = 25;

    /** The container names docker-compose.yml gives LiveKit and its recorder. */
    private static final List<String> OWN_CONTAINERS = List.of("garbigo-livekit", "garbigo-egress");

    private final CallProperties props;
    private final LiveKitService liveKit;

    private final ReentrantLock lock = new ReentrantLock();

    private volatile CallServerStatus status;
    private volatile long checkedAtMillis = 0;
    private volatile long lastFailedStartMillis = 0;
    private volatile String lastAction = "";
    private volatile boolean mismatchRepairTried = false;

    // ------------------------------------------------------------------ use

    /** Called before a call is started or joined. Starts LiveKit if needed and refuses with a clear reason if it cannot. */
    public void requireAvailable() {
        if (!props.isManageServer()) return;
        CallServerStatus current = status;
        if (current != null && current.ok() && System.currentTimeMillis() - checkedAtMillis < FRESH_MILLIS) return;
        CallServerStatus now = ensureRunning(false);
        if (!now.ok()) {
            throw new HttpStatusException(HttpStatus.SERVICE_UNAVAILABLE, "CALL_SERVER_DOWN", now.message());
        }
    }

    /** The current state, checked right now, without starting anything. */
    public CallServerStatus check() {
        int code = liveKit.probeAdminAccess();
        return remember(fromProbe(code));
    }

    /** Scheduled check. Starts or repairs LiveKit when it is not healthy. */
    @Scheduled(initialDelay = 8000, fixedDelayString = "${calls.manage-interval-ms:30000}")
    public void tick() {
        if (!props.isManageServer() || !props.isConfigured()) return;
        try {
            ensureRunning(false);
        } catch (RuntimeException e) {
            log.warn("LiveKit check failed unexpectedly: {}", e.getMessage());
        }
    }

    /**
     * Checks LiveKit and, when it is not healthy, starts or repairs it and waits briefly for it to answer.
     *
     * @param force true when an administrator asked: recreate the containers even if one repair was already tried
     */
    public CallServerStatus ensureRunning(boolean force) {
        if (!props.isConfigured()) return remember(new CallServerStatus(NOT_CONFIGURED, false,
                "Calls are not set up: LIVEKIT_API_KEY and LIVEKIT_API_SECRET (at least 32 characters) are missing.",
                props.isManageServer(), props.getLivekitUrl(), now(), lastAction));

        CallServerStatus first = check();
        if (first.ok()) {
            mismatchRepairTried = false;
            return first;
        }
        if (!props.isManageServer()) return first;

        // One repair at a time. Anyone else waits for it and then reads the result.
        if (!lock.tryLock()) {
            try {
                if (lock.tryLock(WAIT_FOR_HEALTHY_SECONDS + 5L, TimeUnit.SECONDS)) lock.unlock();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return check();
        }
        try {
            CallServerStatus current = check();
            if (current.ok()) return current;

            boolean recreate;
            if (KEY_MISMATCH.equals(current.state())) {
                if (mismatchRepairTried && !force) return current;
                mismatchRepairTried = true;
                recreate = true;
            } else {
                long sinceFailure = System.currentTimeMillis() - lastFailedStartMillis;
                if (!force && lastFailedStartMillis > 0 && sinceFailure < RETRY_AFTER_FAILURE_MILLIS) return current;
                recreate = force;
            }

            ComposeResult result = runCompose(recreate);
            if (!result.started()) {
                lastFailedStartMillis = System.currentTimeMillis();
                lastAction = result.summary();
                return remember(new CallServerStatus(result.dockerProblem() ? DOCKER_UNAVAILABLE : DOWN, false,
                        result.summary(), true, props.getLivekitUrl(), now(), lastAction));
            }

            CallServerStatus after = waitUntilHealthy();
            if (after.ok()) {
                lastFailedStartMillis = 0;
                mismatchRepairTried = false;
                lastAction = recreate ? "Recreated the LiveKit containers." : "Started the LiveKit containers.";
                log.info("LiveKit is running ({})", lastAction);
                return remember(new CallServerStatus(HEALTHY, true, "LiveKit is running and calls can be made.", true,
                        props.getLivekitUrl(), now(), lastAction));
            }
            lastFailedStartMillis = System.currentTimeMillis();
            lastAction = recreate ? "Recreated the LiveKit containers, but it is still not healthy."
                    : "Started the LiveKit containers, but it is still not healthy.";
            return remember(new CallServerStatus(after.state(), false, after.message(), true, props.getLivekitUrl(), now(),
                    lastAction));
        } finally {
            lock.unlock();
        }
    }

    // ------------------------------------------------------------- internals

    private CallServerStatus waitUntilHealthy() {
        long end = System.currentTimeMillis() + WAIT_FOR_HEALTHY_SECONDS * 1000L;
        CallServerStatus last = check();
        while (!last.ok() && System.currentTimeMillis() < end) {
            try {
                Thread.sleep(1500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            last = check();
        }
        return last;
    }

    private CallServerStatus fromProbe(int code) {
        String url = props.getLivekitUrl();
        boolean managed = props.isManageServer();
        if (code == 200) {
            return new CallServerStatus(HEALTHY, true, "LiveKit is running and calls can be made.", managed, url, now(), lastAction);
        }
        if (code == -2) {
            return new CallServerStatus(NOT_CONFIGURED, false,
                    "Calls are not set up: LIVEKIT_API_KEY and LIVEKIT_API_SECRET (at least 32 characters) are missing.",
                    managed, url, now(), lastAction);
        }
        if (code == 401 || code == 403) {
            return new CallServerStatus(KEY_MISMATCH, false,
                    "Something is running on the LiveKit port but does not accept this server's LiveKit key. Either LiveKit was "
                            + "started with an older key, or another program (for example another project's LiveKit) is using the "
                            + "same port. Press Repair to recreate it with the current key; if that does not help, stop the other "
                            + "program or give this one another port with LIVEKIT_PORT.",
                    managed, url, now(), lastAction);
        }
        if (code == -1) {
            return new CallServerStatus(DOWN, false, "LiveKit is not running" + (managed ? ", and is being started." : "."),
                    managed, url, now(), lastAction);
        }
        return new CallServerStatus(DOWN, false, "LiveKit answered with an unexpected HTTP status " + code + ".", managed, url,
                now(), lastAction);
    }

    private CallServerStatus remember(CallServerStatus s) {
        status = s;
        checkedAtMillis = System.currentTimeMillis();
        return s;
    }

    private static String now() {
        return Instant.now().toString();
    }

    private record ComposeResult(boolean started, boolean dockerProblem, boolean nameConflict, String summary) {
    }

    /** Runs "docker compose up -d" (with --force-recreate when asked) in the LiveKit folder. */
    private ComposeResult runCompose(boolean recreate) {
        Path dir = Path.of(props.getComposeDir()).toAbsolutePath().normalize();
        if (!Files.isRegularFile(dir.resolve("docker-compose.yml")) && !Files.isRegularFile(dir.resolve("compose.yaml"))) {
            return new ComposeResult(false, false, false, "LiveKit is not running, and there is no docker-compose.yml in " + dir
                    + ". Set LIVEKIT_COMPOSE_DIR to the folder that has it, or start LiveKit yourself.");
        }

        List<String> command = new ArrayList<>();
        command.add(props.getDockerCommand());
        command.add("compose");
        Path env = Path.of(props.getComposeEnvFile()).toAbsolutePath().normalize();
        if (Files.isRegularFile(env)) {
            command.add("--env-file");
            command.add(env.toString());
        }
        command.add("up");
        command.add("-d");
        if (recreate) command.add("--force-recreate");

        ComposeResult result = composeOnce(command, dir);
        if (!result.started() && result.nameConflict()) {
            // Containers with the same names exist from when this file ran under another Compose project name. They are this
            // project's own, so they are removed and the start is tried once more.
            LiveKitSupervisor.log.info("Removing the old LiveKit containers {} and trying again", OWN_CONTAINERS);
            List<String> remove = new ArrayList<>(List.of(props.getDockerCommand(), "rm", "-f"));
            remove.addAll(OWN_CONTAINERS);
            composeOnce(remove, dir);
            result = composeOnce(command, dir);
        }
        return result;
    }

    /** Runs one Docker command in the LiveKit folder and says how it went. */
    private ComposeResult composeOnce(List<String> command, Path dir) {
        Path logFile = null;
        try {
            logFile = Files.createTempFile("livekit-compose", ".log");
            ProcessBuilder pb = new ProcessBuilder(command);
            pb.directory(dir.toFile());
            pb.redirectErrorStream(true);
            pb.redirectOutput(logFile.toFile());
            // What this service really uses wins over whatever the .env file says.
            pb.environment().put("LIVEKIT_API_KEY", props.getApiKey());
            pb.environment().put("LIVEKIT_API_SECRET", props.getApiSecret());

            LiveKitSupervisor.log.info("Starting LiveKit: {} (in {})", String.join(" ", command), dir);
            Process process = pb.start();
            if (!process.waitFor(COMPOSE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly();
                return new ComposeResult(false, false, false, "Starting LiveKit took more than " + COMPOSE_TIMEOUT_SECONDS
                        + " seconds and was stopped. Docker may still be pulling the images; it will be tried again.");
            }
            String output = tail(logFile.toFile());
            if (process.exitValue() != 0) {
                boolean permission = output.toLowerCase().contains("permission denied")
                        || output.toLowerCase().contains("cannot connect to the docker daemon");
                boolean nameConflict = output.contains("is already in use by container")
                        || output.toLowerCase().contains("conflict. the container name");
                String hint = permission
                        ? " The user running the messenger needs access to Docker (add it to the docker group) and Docker must be running."
                        : "";
                LiveKitSupervisor.log.warn("docker compose failed (exit {}): {}", process.exitValue(), output);
                return new ComposeResult(false, permission, nameConflict, "Docker could not start LiveKit: " + firstLine(output) + hint);
            }
            return new ComposeResult(true, false, false, "Started.");
        } catch (IOException e) {
            LiveKitSupervisor.log.warn("Could not run Docker: {}", e.getMessage());
            return new ComposeResult(false, true, false, "Docker could not be run (" + e.getMessage() + "). Install Docker on this "
                    + "computer, or set LIVEKIT_MANAGE=false and start LiveKit yourself.");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new ComposeResult(false, false, false, "Starting LiveKit was interrupted.");
        } finally {
            if (logFile != null) {
                try {
                    Files.deleteIfExists(logFile);
                } catch (IOException ignored) {
                    // a leftover temp file is harmless
                }
            }
        }
    }

    private static String tail(File file) {
        try {
            String text = Files.readString(file.toPath(), StandardCharsets.UTF_8).trim();
            return text.length() > 2000 ? text.substring(text.length() - 2000) : text;
        } catch (IOException e) {
            return "";
        }
    }

    private static String firstLine(String text) {
        if (text == null || text.isBlank()) return "no details were given.";
        String[] lines = text.split("\\R");
        for (int i = lines.length - 1; i >= 0; i--) {
            if (!lines[i].isBlank()) return lines[i].trim();
        }
        return text.trim();
    }
}
