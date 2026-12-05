package com.garbigo.messenger.settings;

import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

/**
 * What is particular to this service: its name, the settings that only change after a restart because a bean builds
 * something from them once, and its feature switches. The restart list is worked out from the source: a value read in a
 * configuration class, in a constructor or in a start-up method belongs there.
 */
@Component
public class SettingsProfile {

    public String id() {
        return "messenger";
    }

    public String name() {
        return "Messenger service";
    }

    /** Settings read once at start-up. */
    public Set<String> restartKeys() {
        return Set.of("auth.service.api-key", "jwt.secret");
    }

    /** Settings shown but not changeable here. */
    public Set<String> lockedKeys() {
        return Set.of();
    }

    /** Feature switches. */
    public List<SettingDef> extras() {
        return List.of(SettingDef.feature("feature.messaging", "Sending messages", "People can send messages."),
                SettingDef.feature("feature.calls", "Calls", "People can start calls."),
                SettingDef.feature("feature.group-creation", "New groups", "People can create groups."),
                SettingDef.feature("feature.status-posting", "Posting a status", "People can post a status."),
                SettingDef.feature("feature.file-uploads", "File uploads", "People can send files and pictures."));
    }

    /** The requests each feature switch stops. */
    public List<SettingsCatalog.FeatureRoute> routes() {
        return List.of(new SettingsCatalog.FeatureRoute("POST", "=/api/messages", "feature.messaging", "Sending messages is switched off for now. Please try again later."),
                new SettingsCatalog.FeatureRoute("POST", "/api/calls", "feature.calls", "Calls are switched off for now. Please try again later."),
                new SettingsCatalog.FeatureRoute("POST", "/api/groups", "feature.group-creation", "Creating groups is switched off for now. Please try again later."),
                new SettingsCatalog.FeatureRoute("POST", "/api/status", "feature.status-posting", "Posting a status is switched off for now. Please try again later."),
                new SettingsCatalog.FeatureRoute("POST", "/api/attachments", "feature.file-uploads", "File uploads are switched off for now. Please try again later."),
                new SettingsCatalog.FeatureRoute("POST", "/api/media", "feature.file-uploads", "File uploads are switched off for now. Please try again later."));
    }
}
