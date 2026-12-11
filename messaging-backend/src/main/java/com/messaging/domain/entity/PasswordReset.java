package com.messaging.domain.entity;

import jakarta.persistence.*;
import lombok.*;
import java.time.Instant;

@Entity @Table(name = "password_resets") @Getter @Setter @NoArgsConstructor
public class PasswordReset {
    @Id private Long userId;
    private String codeHash;
    private Instant expiresAt;
    private Instant lastSentAt;
    private Instant windowStart;
    private int requests;
    private int attempts;
}
