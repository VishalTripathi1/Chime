package com.messaging.infrastructure.repository;
import com.messaging.domain.entity.AttachmentUpload;
import org.springframework.data.jpa.repository.JpaRepository;
public interface AttachmentUploadRepository extends JpaRepository<AttachmentUpload, String> {}
