package com.messaging.infrastructure.storage;

import com.messaging.application.service.RecoveryMailer;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;

/** Send-only OAuth credentials stay on the backend. Never log email bodies or tokens. */
@Component
public class GmailRecoveryMailer implements RecoveryMailer {
    private final String clientId, clientSecret, refreshToken, sender;
    private final ObjectMapper json;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    public GmailRecoveryMailer(@Value("${GMAIL_CLIENT_ID:}") String clientId,
            @Value("${GMAIL_CLIENT_SECRET:}") String clientSecret,
            @Value("${GMAIL_REFRESH_TOKEN:}") String refreshToken,
            @Value("${GMAIL_SENDER:chime.app.in@gmail.com}") String sender, ObjectMapper json) {
        this.clientId=clientId; this.clientSecret=clientSecret; this.refreshToken=refreshToken; this.sender=sender; this.json=json;
    }
    public boolean enabled() { return !clientId.isBlank() && !clientSecret.isBlank() && !refreshToken.isBlank(); }
    private String encode(String value) { return URLEncoder.encode(value, StandardCharsets.UTF_8); }
    public void sendCode(String email, String code) throws Exception {
        if (email.contains("\r") || email.contains("\n") || sender.contains("\r") || sender.contains("\n")) throw new IllegalArgumentException("Invalid email");
        var tokenRequest = HttpRequest.newBuilder(URI.create("https://oauth2.googleapis.com/token"))
            .timeout(Duration.ofSeconds(15)).header("Content-Type", "application/x-www-form-urlencoded")
            .POST(HttpRequest.BodyPublishers.ofString("grant_type=refresh_token&client_id="+encode(clientId)+"&client_secret="+encode(clientSecret)+"&refresh_token="+encode(refreshToken))).build();
        var tokenResponse = http.send(tokenRequest, HttpResponse.BodyHandlers.ofString());
        if (tokenResponse.statusCode()!=200) throw new java.io.IOException("Email authorization failed (HTTP " + tokenResponse.statusCode() + ")");
        String access = json.readTree(tokenResponse.body()).path("access_token").asText();
        if (access.isBlank()) throw new java.io.IOException("Email authorization missing");
        String mail = "From: Chime <"+sender+">\r\nTo: "+email+"\r\nSubject: Reset your Chime password\r\nMIME-Version: 1.0\r\nContent-Type: text/plain; charset=UTF-8\r\n\r\nYour Chime password reset code is: "+code+"\r\n\r\nIt expires in 10 minutes and can be used once. If you did not request this, ignore this email. Never share this code.\r\n";
        var request = HttpRequest.newBuilder(URI.create("https://gmail.googleapis.com/gmail/v1/users/me/messages/send"))
            .timeout(Duration.ofSeconds(15)).header("Authorization", "Bearer "+access).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(Map.of("raw", Base64.getUrlEncoder().withoutPadding().encodeToString(mail.getBytes(StandardCharsets.UTF_8)))))).build();
        var response = http.send(request, HttpResponse.BodyHandlers.discarding());
        if (response.statusCode()/100!=2) throw new java.io.IOException("Email delivery failed (HTTP " + response.statusCode() + ")");
    }
}
