package com.messaging.infrastructure.security;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import static org.junit.jupiter.api.Assertions.*;

class JwtProviderTest {
    private JwtProvider provider() {
        JwtProvider provider = new JwtProvider();
        ReflectionTestUtils.setField(provider, "jwtSecret", "test-secret-with-at-least-thirty-two-bytes-long");
        ReflectionTestUtils.setField(provider, "jwtExpiration", 60000L);
        ReflectionTestUtils.setField(provider, "refreshTokenExpiration", 120000L);
        return provider;
    }

    @Test
    void refreshTokensCannotAuthenticateApiOrSocketRequests() {
        JwtProvider provider = provider();
        assertTrue(provider.validateAccessToken(provider.generateAccessToken(1L, "user")));
        String refresh = provider.generateRefreshToken(1L, "user");
        assertTrue(provider.validateToken(refresh));
        assertFalse(provider.validateAccessToken(refresh));
        assertFalse(provider.validateAccessToken("invalid"));
    }

    @Test
    void tokensIssuedTogetherAreDistinctForSessionRotation() {
        JwtProvider provider = provider();
        assertNotEquals(provider.generateRefreshToken(1L, "user"), provider.generateRefreshToken(1L, "user"));
    }
}
