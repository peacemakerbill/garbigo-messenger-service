package com.garbigo.messenger.repository;

import com.garbigo.messenger.entity.Attachment;
import com.garbigo.messenger.enums.AttachmentStatus;
import org.springframework.data.mongodb.repository.MongoRepository;

import java.time.LocalDateTime;
import java.util.List;

public interface AttachmentRepository extends MongoRepository<Attachment, String> {

    List<Attachment> findTop200ByStatusAndCreatedAtBefore(AttachmentStatus status, LocalDateTime before);
}
