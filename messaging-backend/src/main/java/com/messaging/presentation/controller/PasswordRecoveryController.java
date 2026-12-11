package com.messaging.presentation.controller;

import com.messaging.application.service.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.ResponseEntity;
import java.util.Map;

@RestController @RequestMapping("/v1/auth")
public class PasswordRecoveryController {
    private final PasswordRecoveryService recovery;
    private final RecoveryMailer mailer;
    private long windowStart = System.currentTimeMillis();
    private int requests;
    public PasswordRecoveryController(PasswordRecoveryService recovery, RecoveryMailer mailer) { this.recovery=recovery; this.mailer=mailer; }
    public record Start(@NotBlank @Email @Size(max=254) String email) {}
    public record Finish(@NotBlank @Email @Size(max=254) String email,
                         @NotNull @Pattern(regexp="[0-9]{8}") String code,
                         @NotBlank @Size(min=8,max=64) String password) {}
    // A bounded global budget prevents abuse from exhausting the sender's free allowance.
    private synchronized boolean allowRequest() {
        long now=System.currentTimeMillis();
        if (now-windowStart>=3600000) { windowStart=now; requests=0; }
        return ++requests<=30;
    }
    @PostMapping("/forgot-password")
    public ResponseEntity<Map<String,String>> request(@Valid @RequestBody Start input) {
        if (!mailer.enabled()) return ResponseEntity.status(503).body(Map.of("message", "Password recovery is not available yet. Please try again later."));
        if (!allowRequest()) return ResponseEntity.status(429).body(Map.of("message", "Too many requests. Please try again later."));
        recovery.request(input.email());
        return ResponseEntity.ok(Map.of("message", "If this email belongs to an account, a code will arrive shortly. Check spam too. Codes expire in 10 minutes."));
    }
    @PostMapping("/reset-password")
    public ResponseEntity<Map<String,String>> reset(@Valid @RequestBody Finish input) {
        if (input.password().getBytes(java.nio.charset.StandardCharsets.UTF_8).length>72)
            return ResponseEntity.badRequest().body(Map.of("message", "Please use a shorter password."));
        boolean changed=recovery.reset(input.email(),input.code(),input.password());
        return ResponseEntity.status(changed?200:400).body(Map.of("message",changed?"Password updated. Sign in with your new password.":"Invalid or expired code. Request a new code and try again."));
    }
}
