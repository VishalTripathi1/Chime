package com.messaging.presentation.controller;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;

class AttachmentControllerTest {
    @TempDir Path directory;

    @Test
    void missingFilenameStillUploadsAndDownloads() {
        var controller = new AttachmentController(directory.toString());
        var response = controller.uploadFile(new MockMultipartFile("file", null, "text/plain", "hello".getBytes()));
        assertEquals(200, response.getStatusCode().value());
        String path = response.getBody().get("filePath").toString();
        assertEquals(200, controller.downloadFile(path.substring(path.lastIndexOf('/') + 1)).getStatusCode().value());
    }

    @Test
    void malformedEncodingAndTraversalAreRejected() {
        var controller = new AttachmentController(directory.toString());
        assertEquals(400, controller.downloadFile("%invalid").getStatusCode().value());
        assertEquals(400, controller.downloadFile("../../outside").getStatusCode().value());
    }
}
