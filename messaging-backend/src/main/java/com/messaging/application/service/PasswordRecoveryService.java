package com.messaging.application.service;

import com.messaging.domain.entity.PasswordReset;
import com.messaging.infrastructure.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.security.SecureRandom;
import java.time.Instant;

@Service @RequiredArgsConstructor
public class PasswordRecoveryService {
    private final UserRepository users;
    private final PasswordResetRepository resets;
    private final SessionRepository sessions;
    private final PasswordEncoder passwords;
    private final RecoveryMailer mailer;
    private final org.springframework.context.ApplicationEventPublisher events;
    public record ResetEvent(Long userId) {}
    private final SecureRandom random = new SecureRandom();

    @Transactional
    public void request(String email) {
        var user = users.lockByEmail(email.trim()).orElse(null);
        if (user == null || !Boolean.TRUE.equals(user.getIsActive())) return;
        var now = Instant.now();
        var reset = resets.findById(user.getId()).orElseGet(PasswordReset::new);
        if (reset.getLastSentAt()!=null && reset.getLastSentAt().plusSeconds(60).isAfter(now)) return;
        if (reset.getWindowStart()==null || reset.getWindowStart().plusSeconds(3600).isBefore(now)) {
            reset.setWindowStart(now); reset.setRequests(0);
        }
        if (reset.getRequests()>=3) return;
        String code = String.format(java.util.Locale.ROOT, "%08d", random.nextInt(100_000_000));
        reset.setUserId(user.getId()); reset.setCodeHash(passwords.encode(code)); reset.setExpiresAt(now.plusSeconds(600));
        reset.setAttempts(0); reset.setLastSentAt(now); reset.setRequests(reset.getRequests()+1);
        resets.save(reset);
        try { mailer.sendCode(user.getEmail(), code); }
        catch (Exception e) {
            reset.setCodeHash(null);
            // Keep the response identical for existing and unknown accounts.
            org.slf4j.LoggerFactory.getLogger(getClass()).warn("Password recovery email failed: {}", e.getClass().getSimpleName());
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
        }
    }

    @Transactional
    public boolean reset(String email, String code, String password) {
        var user = users.lockByEmail(email.trim()).orElse(null);
        if (user==null || !Boolean.TRUE.equals(user.getIsActive())) return false;
        var reset = resets.findById(user.getId()).orElse(null);
        if (reset==null || reset.getCodeHash()==null || reset.getAttempts()>=5 || !reset.getExpiresAt().isAfter(Instant.now())) return false;
        reset.setAttempts(reset.getAttempts()+1);
        if (!passwords.matches(code, reset.getCodeHash())) return false;
        user.setPasswordHash(passwords.encode(password));
        users.save(user);
        sessions.deleteByUserId(user.getId());
        events.publishEvent(new ResetEvent(user.getId()));
        reset.setCodeHash(null);
        return true;
    }
}
