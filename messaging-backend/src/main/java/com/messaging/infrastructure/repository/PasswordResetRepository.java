package com.messaging.infrastructure.repository;
import com.messaging.domain.entity.PasswordReset;
import org.springframework.data.jpa.repository.JpaRepository;
public interface PasswordResetRepository extends JpaRepository<PasswordReset, Long> {}
