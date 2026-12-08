package com.messaging.application.service;

import com.messaging.domain.entity.AttachmentUpload;
import com.messaging.infrastructure.repository.*;
import com.messaging.presentation.exception.BadRequestException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service @RequiredArgsConstructor
public class AttachmentAccessService {
    private final AttachmentRepository attachments;
    private final AttachmentUploadRepository uploads;
    private final UserProfileRepository profiles;
    public static String path(String filename) { return "/v1/attachments/download/" + filename; }
    public static boolean validPath(String path) {
        return path != null && path.matches("/v1/attachments/download/[a-zA-Z0-9._-]+") && !path.contains("..");
    }
    @Transactional public void register(String path, Long owner) {
        uploads.save(new AttachmentUpload(path, owner));
    }
    @Transactional(readOnly = true) public boolean canRead(String path, Long user) {
        if (user == null || !validPath(path)) return false;
        // Message membership wins over upload ownership, including deleted/closed groups.
        if (attachments.existsByFilePath(path)) return attachments.canRead(path, user);
        if (profiles.existsByProfilePictureUrl(path)) return true;
        return uploads.findById(path).map(upload -> upload.getOwnerId().equals(user)).orElse(false);
    }
    @Transactional(readOnly = true) public void requireOwnedUpload(String path, Long user) {
        if (!validPath(path) || !uploads.findById(path).map(upload -> upload.getOwnerId().equals(user)).orElse(false))
            throw new BadRequestException("Upload this file from your account before using it");
    }
}
