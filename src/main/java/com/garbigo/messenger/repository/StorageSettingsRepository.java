package com.garbigo.messenger.repository;

import com.garbigo.messenger.entity.StorageSettings;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface StorageSettingsRepository extends MongoRepository<StorageSettings, String> {
}
