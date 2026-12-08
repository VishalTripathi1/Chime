package com.messaging.infrastructure.storage;

import com.sun.net.httpserver.HttpServer;
import com.messaging.presentation.controller.AttachmentController;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.util.concurrent.ConcurrentHashMap;
import static org.junit.jupiter.api.Assertions.*;

class SupabaseAttachmentStorageTest {
    private final com.messaging.application.service.AttachmentAccessService access = org.mockito.Mockito.mock(com.messaging.application.service.AttachmentAccessService.class);
    private final com.messaging.infrastructure.security.CustomUserPrincipal principal = new com.messaging.infrastructure.security.CustomUserPrincipal(com.messaging.domain.entity.User.builder().id(1L).build());
    @org.junit.jupiter.api.BeforeEach void allowTestOwner() {
        org.mockito.Mockito.when(access.canRead(org.mockito.ArgumentMatchers.anyString(), org.mockito.ArgumentMatchers.eq(1L))).thenReturn(true);
    }
    @TempDir Path dir;
    @Test void cloudAttachmentSurvivesNewControllerWithEmptyLocalDisk() throws Exception {
        var objects = new ConcurrentHashMap<String, byte[]>();
        var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/storage/v1/object/", exchange -> {
            if (!"Bearer test-key".equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
                exchange.sendResponseHeaders(401, -1); exchange.close(); return;
            }
            String path = exchange.getRequestURI().getPath();
            String name = path.substring(path.lastIndexOf('/') + 1);
            if (exchange.getRequestMethod().equals("POST")) {
                objects.put(name, exchange.getRequestBody().readAllBytes());
                exchange.sendResponseHeaders(200, -1);
            } else if (objects.containsKey(name)) {
                byte[] data = objects.get(name);
                exchange.getResponseHeaders().set("Content-Type", "text/plain");
                exchange.sendResponseHeaders(200, data.length);
                exchange.getResponseBody().write(data);
            } else exchange.sendResponseHeaders(404, -1);
            exchange.close();
        });
        server.start();
        try {
            var storage = new SupabaseAttachmentStorage("http://127.0.0.1:" + server.getAddress().getPort(), "test-key", "chime-attachments");
            var first = new AttachmentController(dir.resolve("first").toString(), storage, access);
            var upload = first.uploadFile(new MockMultipartFile("file", "note.txt", "text/plain", "durable bytes".getBytes()), principal);
            assertEquals(200, upload.getStatusCode().value());
            String url = upload.getBody().get("filePath").toString();
            var second = new AttachmentController(dir.resolve("empty-after-restart").toString(), storage, access);
            var download = second.downloadFile(url.substring(url.lastIndexOf('/') + 1), principal);
            assertEquals(200, download.getStatusCode().value());
            try (var input = download.getBody().getInputStream()) { assertEquals("durable bytes", new String(input.readAllBytes())); }
            assertEquals(404, second.downloadFile("missing.txt", principal).getStatusCode().value());
            assertEquals(400, second.downloadFile("../../secret", principal).getStatusCode().value());
        } finally { server.stop(0); }
    }
}
