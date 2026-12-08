package com.messaging.presentation.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class AttachmentControllerTest {
    private final com.messaging.application.service.AttachmentAccessService access = org.mockito.Mockito.mock(com.messaging.application.service.AttachmentAccessService.class);
    private final com.messaging.infrastructure.security.CustomUserPrincipal principal = new com.messaging.infrastructure.security.CustomUserPrincipal(com.messaging.domain.entity.User.builder().id(1L).build());
    @org.junit.jupiter.api.BeforeEach void allowTestOwner() {
        org.mockito.Mockito.when(access.canRead(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq(1L))).thenReturn(true);
    }
    @TempDir Path directory;

    @Test
    void missingFilenameStillUploadsAndDownloads() {
        var controller = new AttachmentController(directory.toString(), new com.messaging.infrastructure.storage.SupabaseAttachmentStorage("", "", "chime-attachments"), access);
        var response = controller.uploadFile(new MockMultipartFile("file", null, "text/plain", "hello".getBytes()), principal);
        assertEquals(200, response.getStatusCode().value());
        String path = response.getBody().get("filePath").toString();
        assertEquals(200, controller.downloadFile(path.substring(path.lastIndexOf('/') + 1), principal).getStatusCode().value());
    }

    @Test
    void malformedEncodingAndTraversalAreRejected() {
        var controller = new AttachmentController(directory.toString(), new com.messaging.infrastructure.storage.SupabaseAttachmentStorage("", "", "chime-attachments"), access);
        assertEquals(400, controller.downloadFile("%invalid", principal).getStatusCode().value());
        assertEquals(400, controller.downloadFile("../../outside", principal).getStatusCode().value());
    }
}
