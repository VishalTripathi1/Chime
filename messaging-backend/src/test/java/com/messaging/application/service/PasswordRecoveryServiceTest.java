package com.messaging.application.service;

import com.messaging.domain.entity.*;
import com.messaging.infrastructure.repository.*;
import org.junit.jupiter.api.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.context.ApplicationEventPublisher;
import java.time.Instant;
import java.util.Optional;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

class PasswordRecoveryServiceTest {
    UserRepository users = mock(UserRepository.class);
    PasswordResetRepository resets = mock(PasswordResetRepository.class);
    SessionRepository sessions = mock(SessionRepository.class);
    RecoveryMailer mailer = mock(RecoveryMailer.class);
    ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    PasswordRecoveryService service = new PasswordRecoveryService(users, resets, sessions, encoder, mailer, events);
    User user = User.builder().id(1L).email("user@example.com").isActive(true).passwordHash("old").build();
    PasswordReset reset = new PasswordReset();
    @BeforeEach void setup() {
        when(users.lockByEmail(user.getEmail())).thenReturn(Optional.of(user));
        when(resets.findById(1L)).thenReturn(Optional.of(reset));
        reset.setUserId(1L); reset.setCodeHash(encoder.encode("12345678")); reset.setExpiresAt(Instant.now().plusSeconds(600));
    }
    @Test void validCodeChangesPasswordRevokesSessionsAndCannotBeReused() {
        assertTrue(service.reset(user.getEmail(), "12345678", "new-password"));
        assertTrue(encoder.matches("new-password", user.getPasswordHash()));
        verify(sessions).deleteByUserId(1L);
        verify(events).publishEvent(new PasswordRecoveryService.ResetEvent(1L));
        assertFalse(service.reset(user.getEmail(), "12345678", "another-password"));
    }
    @Test void expiredAndExhaustedCodesCannotChangePassword() {
        reset.setExpiresAt(Instant.now().minusSeconds(1));
        assertFalse(service.reset(user.getEmail(), "12345678", "new-password"));
        reset.setExpiresAt(Instant.now().plusSeconds(600));
        for(int i=0;i<5;i++) assertFalse(service.reset(user.getEmail(), "00000000", "new-password"));
        assertFalse(service.reset(user.getEmail(), "12345678", "new-password"));
        verifyNoInteractions(sessions, events);
        assertEquals("old",user.getPasswordHash());
    }
    @Test void requestSendsOnlyCodeAndEnforcesCooldown() throws Exception {
        service.request(user.getEmail());
        var code = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(mailer).sendCode(eq(user.getEmail()), code.capture());
        assertTrue(code.getValue().matches("[0-9]{8}"));
        assertNotEquals(code.getValue(),reset.getCodeHash());
        assertTrue(encoder.matches(code.getValue(),reset.getCodeHash()));
        service.request(user.getEmail());
        verifyNoMoreInteractions(mailer);
    }
    @Test void unknownEmailAndHourlyLimitDoNotSendMail() {
        service.request("unknown@example.com");
        reset.setWindowStart(Instant.now()); reset.setRequests(3);
        service.request(user.getEmail());
        verifyNoInteractions(mailer);
    }
    @Test void emailFailureInvalidatesUndeliveredCode() throws Exception {
        doThrow(new java.io.IOException()).when(mailer).sendCode(anyString(),anyString());
        assertDoesNotThrow(() -> service.request(user.getEmail()));
        assertNull(reset.getCodeHash());
    }
}
