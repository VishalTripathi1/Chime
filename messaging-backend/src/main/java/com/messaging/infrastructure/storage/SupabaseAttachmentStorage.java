package com.messaging.infrastructure.storage;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.http.MediaType;
import java.io.IOException;
import java.net.URI;
import java.net.http.*;
import java.time.Duration;

/** Server-only storage adapter. Never include the service key in attachment URLs or the APK. */
@Component
public class SupabaseAttachmentStorage {
    private final String baseUrl;
    private final String key;
    private final String bucket;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build();

    public SupabaseAttachmentStorage(@Value("${app.storage.supabase.url:}") String url,
            @Value("${app.storage.supabase.key:}") String key,
            @Value("${app.storage.supabase.bucket:chime-attachments}") String bucket) {
        this.baseUrl = url.replaceAll("/+$", ""); this.key = key; this.bucket = bucket;
        if (!url.isBlank() && (key.isBlank() || !bucket.matches("[a-zA-Z0-9_-]+")))
            throw new IllegalArgumentException("Supabase storage requires a service key and valid bucket name");
    }
    public boolean enabled() { return !baseUrl.isBlank(); }
    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create(baseUrl + "/storage/v1/object/" + path))
                .timeout(Duration.ofSeconds(90)).header("apikey", key).header("Authorization", "Bearer " + key);
    }
    public void upload(String filename, String type, byte[] bytes) throws IOException {
        try {
            var response = client.send(request(bucket + "/" + filename).header("Content-Type", type)
                    .header("x-upsert", "false").POST(HttpRequest.BodyPublishers.ofByteArray(bytes)).build(), HttpResponse.BodyHandlers.discarding());
            if (response.statusCode() / 100 != 2) throw new IOException("Cloud upload failed (HTTP " + response.statusCode() + ")");
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Upload interrupted", e); }
    }
    public ResponseEntity<Resource> download(String filename) throws IOException {
        if (!filename.matches("[a-zA-Z0-9._-]+") || filename.contains("..")) return ResponseEntity.badRequest().build();
        try {
            var response = client.send(request("authenticated/" + bucket + "/" + filename).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() / 100 != 2) {
                response.body().close();
                return ResponseEntity.status(response.statusCode() == 404 || response.statusCode() == 400 ? 404 : 502).build();
            }
            return ResponseEntity.ok().header("Cache-Control", "private, no-store").contentType(MediaType.parseMediaType(response.headers().firstValue("content-type").orElse("application/octet-stream")))
                    .header("Content-Disposition", "inline; filename=\"" + filename + "\"")
                    .body(new InputStreamResource(response.body()));
        } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new IOException("Download interrupted", e); }
    }
}
