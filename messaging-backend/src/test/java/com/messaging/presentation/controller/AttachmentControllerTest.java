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
    @Test
    void spreadsheetsReachStorageWithCanonicalTypesAndOwnership() throws Exception {
        var storage = org.mockito.Mockito.mock(com.messaging.infrastructure.storage.SupabaseAttachmentStorage.class);
        org.mockito.Mockito.when(storage.enabled()).thenReturn(true);
        var controller = new AttachmentController(directory.toString(), storage, access);
        String[][] files = {
            {"book.XLSX", "application/zip", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"},
            {"book.xls", "application/octet-stream", "application/vnd.ms-excel"},
            {"book.csv", "text/plain", "text/csv"}
        };
        byte[] bytes = new byte[]{1, 2, 3};
        for (String[] file : files) {
            var response = controller.uploadFile(new MockMultipartFile("file", file[0], file[1], bytes), principal);
            assertEquals(200, response.getStatusCode().value());
            assertEquals(file[2], response.getBody().get("fileType"));
            org.mockito.Mockito.verify(storage).upload(org.mockito.ArgumentMatchers.endsWith(file[0]), org.mockito.ArgumentMatchers.eq(file[2]), org.mockito.ArgumentMatchers.eq(bytes));
            org.mockito.Mockito.verify(access).register(response.getBody().get("filePath").toString(), 1L);
        }
    }

    @Test
    void rejectedFileAndCloudFailureHaveUsefulErrors() throws Exception {
        var storage = org.mockito.Mockito.mock(com.messaging.infrastructure.storage.SupabaseAttachmentStorage.class);
        org.mockito.Mockito.when(storage.enabled()).thenReturn(true);
        var controller = new AttachmentController(directory.toString(), storage, access);
        var rejected = controller.uploadFile(new MockMultipartFile("file", "script.exe", "application/octet-stream", new byte[]{1}), principal);
        assertEquals(400, rejected.getStatusCode().value());
        assertTrue(rejected.getBody().get("message").toString().contains("Unsupported file type"));
        org.mockito.Mockito.doThrow(new java.io.IOException("Cloud upload failed (HTTP 400)"))
            .when(storage).upload(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.any());
        var failed = controller.uploadFile(new MockMultipartFile("file", "book.xlsx", "application/octet-stream", new byte[]{1}), principal);
        assertEquals(502, failed.getStatusCode().value());
        assertTrue(failed.getBody().get("message").toString().contains("Couldn't store this file"));
        org.mockito.Mockito.verify(access, org.mockito.Mockito.never()).register(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.anyLong());
    }

}
