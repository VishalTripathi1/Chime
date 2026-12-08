package com.messaging.presentation.controller;

import org.springframework.core.io.Resource;
import org.springframework.core.io.UrlResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.beans.factory.annotation.Value;

import java.io.IOException;
import java.net.MalformedURLException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * AttachmentController - Uploads and serves media attachments (images, video, voice notes, documents)
 */
@RestController
@RequestMapping("/v1/attachments")
public class AttachmentController {

    private final Path fileStorageLocation;
    private final com.messaging.application.service.AttachmentAccessService access;
    private final com.messaging.infrastructure.storage.SupabaseAttachmentStorage cloud;

    @org.springframework.beans.factory.annotation.Autowired
    public AttachmentController(@Value("${app.file.upload-dir:./volume/uploads}") String uploadDirectory,
            com.messaging.infrastructure.storage.SupabaseAttachmentStorage cloud,
            com.messaging.application.service.AttachmentAccessService access) {
        this.access = access;
        this.cloud = cloud;
        this.fileStorageLocation = Paths.get(uploadDirectory).toAbsolutePath().normalize();
        try {
            Files.createDirectories(this.fileStorageLocation);
        } catch (IOException e) {
            throw new RuntimeException("Could not create uploads directory", e);
        }
    }

    @PostMapping("/upload")
    public ResponseEntity<Map<String, Object>> uploadFile(@RequestParam("file") MultipartFile file,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.messaging.infrastructure.security.CustomUserPrincipal principal) {
        if (file.isEmpty() || file.getSize() > 10L * 1024 * 1024) {
            return ResponseEntity.badRequest().body(Map.of("message", "Choose a non-empty file up to 10 MB."));
        }

        String contentType = file.getContentType();
        String extension = StringUtils.getFilenameExtension(file.getOriginalFilename());
        if (extension != null) {
            contentType = switch (extension.toLowerCase(java.util.Locale.ROOT)) {
                case "xls" -> "application/vnd.ms-excel";
                case "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
                case "csv" -> "text/csv";
                default -> contentType;
            };
        }
        if (contentType == null || !(contentType.startsWith("image/")
                || contentType.startsWith("audio/")
                || contentType.startsWith("video/")
                || contentType.equals("application/pdf")
                || contentType.equals("text/plain")
                || contentType.equals("text/csv")
                || contentType.equals("application/vnd.ms-excel")
                || contentType.equals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))) {
            return ResponseEntity.badRequest().body(Map.of("message", "Unsupported file type. Send a photo, video, audio, PDF, text, or Excel file."));
        }

        String originalFileName = file.getOriginalFilename();
        String rawFileName = StringUtils.hasText(originalFileName)
                ? StringUtils.cleanPath(originalFileName) : "file";
        String safeFileName = rawFileName.replaceAll("[^a-zA-Z0-9\\.\\-_]", "_");
        safeFileName = safeFileName.replace("..", "_");
        String uniqueFileName = UUID.randomUUID().toString() + "_" + safeFileName;
        
        try {
            if (cloud.enabled()) {
                // A failed cloud upload must not silently fall back to disposable server storage.
                cloud.upload(uniqueFileName, contentType, file.getBytes());
            } else {
                Path targetLocation = this.fileStorageLocation.resolve(uniqueFileName);
                try (var input = file.getInputStream()) {
                    Files.copy(input, targetLocation, StandardCopyOption.REPLACE_EXISTING);
                }
            }

            String downloadUri = "/v1/attachments/download/" + uniqueFileName;

            access.register(downloadUri, principal.getId());
            Map<String, Object> response = new HashMap<>();
            response.put("filePath", downloadUri);
            response.put("fileName", rawFileName);
            response.put("fileType", contentType);
            response.put("fileSize", file.getSize());

            return ResponseEntity.ok(response);
        } catch (IOException e) {
            org.slf4j.LoggerFactory.getLogger(AttachmentController.class).warn("Attachment upload failed: {}", e.getMessage());
            return ResponseEntity.status(502).body(Map.of("message", "Couldn't store this file. Please retry or contact support if the problem continues."));
        }
    }

    @GetMapping("/download/{fileName:.+}")
    public ResponseEntity<Resource> downloadFile(@PathVariable String fileName,
            @org.springframework.security.core.annotation.AuthenticationPrincipal com.messaging.infrastructure.security.CustomUserPrincipal principal) {
        if (principal == null) return ResponseEntity.status(401).build();
        if (!access.canRead(com.messaging.application.service.AttachmentAccessService.path(fileName), principal.getId()))
            return ResponseEntity.notFound().build();
        try {
            String decodedName = java.net.URLDecoder.decode(fileName, java.nio.charset.StandardCharsets.UTF_8);
            Path filePath = this.fileStorageLocation.resolve(fileName).normalize();
            if (!Files.exists(filePath)) {
                filePath = this.fileStorageLocation.resolve(decodedName).normalize();
            }

            // Path-traversal guard: resolve()+normalize() alone does NOT stop a crafted name
            // like "../../../../etc/passwd" (or its URL-encoded form) from escaping the uploads
            // directory - normalize() only collapses the "../" segments, it doesn't forbid the
            // result from landing outside fileStorageLocation. Without this check, this endpoint
            // could be used to read arbitrary files readable by the server process.
            if (!filePath.startsWith(this.fileStorageLocation)) {
                return ResponseEntity.badRequest().build();
            }

            Resource resource = new UrlResource(filePath.toUri());
            
            if (resource.exists() && resource.isReadable()) {
                String contentType = Files.probeContentType(filePath);
                if (contentType == null) {
                    contentType = "application/octet-stream";
                }

                return ResponseEntity.ok()
                        .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                        .contentType(MediaType.parseMediaType(contentType))
                        .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + resource.getFilename() + "\"")
                        .body(resource);
            } else {
                if (cloud.enabled()) return cloud.download(fileName);
                return ResponseEntity.notFound().build();
            }
        } catch (MalformedURLException | IllegalArgumentException e) {
            return ResponseEntity.badRequest().build();
        } catch (IOException e) {
            return ResponseEntity.status(500).build();
        }
    }
}
