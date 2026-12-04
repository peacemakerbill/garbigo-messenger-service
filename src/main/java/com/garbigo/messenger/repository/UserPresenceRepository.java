package com.garbigo.messenger.repository;

import com.garbigo.messenger.entity.UserPresence;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface UserPresenceRepository extends MongoRepository<UserPresence, String> {
}