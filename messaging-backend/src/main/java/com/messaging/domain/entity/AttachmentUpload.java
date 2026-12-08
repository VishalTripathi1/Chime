package com.messaging.domain.entity;

import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "attachment_uploads")
@Getter @Setter @NoArgsConstructor @AllArgsConstructor
public class AttachmentUpload {
    @Id @Column(length = 500) private String path;
    @Column(nullable = false) private Long ownerId;
}
