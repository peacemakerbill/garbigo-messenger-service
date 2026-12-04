package com.garbigo.messenger.repository;

import com.garbigo.messenger.entity.CallSettings;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface CallSettingsRepository extends MongoRepository<CallSettings, String> {
}
