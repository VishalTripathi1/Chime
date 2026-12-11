package com.messaging.config;

import com.messaging.application.service.GroupService;
import com.messaging.domain.entity.User;
import com.messaging.infrastructure.security.*;
import com.messaging.presentation.controller.GroupController;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration;
import org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.http.*;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@SpringBootTest(classes = GroupEndpointSecurityTest.App.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"server.servlet.context-path=/api", "spring.main.allow-bean-definition-overriding=true"})
class GroupEndpointSecurityTest {
    @SpringBootConfiguration
    @EnableAutoConfiguration(exclude = {DataSourceAutoConfiguration.class, HibernateJpaAutoConfiguration.class})
    @Import({SecurityConfig.class, JwtAuthenticationFilter.class, GroupController.class, com.messaging.presentation.controller.AttachmentController.class})
    static class App {}

    @org.springframework.boot.test.web.server.LocalServerPort int port;
    @MockBean JwtProvider jwt;
    @MockBean com.messaging.infrastructure.repository.SessionRepository sessions;
    @MockBean CustomUserDetailsService users;
    @MockBean GroupService groups;
    @MockBean com.messaging.application.service.AttachmentAccessService attachmentAccess;
    @MockBean com.messaging.infrastructure.storage.SupabaseAttachmentStorage storage;

    @BeforeEach void authenticate() {
        when(sessions.existsByToken("test-access")).thenReturn(true);
        when(jwt.validateAccessToken("test-access")).thenReturn(true);
        when(jwt.getUserIdFromToken("test-access")).thenReturn(7L);
        when(users.loadUserById(7L)).thenReturn(new CustomUserPrincipal(
                User.builder().id(7L).username("test").isActive(true).build()));
    }

    private HttpStatusCode put(String path, boolean authenticated) throws Exception {
        var builder = java.net.http.HttpRequest.newBuilder(java.net.URI.create("http://localhost:" + port + path))
                .PUT(java.net.http.HttpRequest.BodyPublishers.noBody());
        if (authenticated) builder.header("Authorization", "Bearer test-access");
        var response = java.net.http.HttpClient.newHttpClient().send(builder.build(), java.net.http.HttpResponse.BodyHandlers.ofString());
        return HttpStatusCode.valueOf(response.statusCode());
    }

    @Test void revokedAccessTokenIsRejected() throws Exception {
        when(sessions.existsByToken("test-access")).thenReturn(false);
        assertThat(put("/api/v1/groups/10/members/8/admin?admin=true", true)).isEqualTo(HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(groups);
    }

    @Test void missingRouteKeeps404InsteadOfClaimingTokenIsMissing() throws Exception {
        assertThat(put("/api/v1/unavailable-route", true)).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test void adminChangesReachServiceWithAuthenticatedUser() throws Exception {
        assertThat(put("/api/v1/groups/10/members/8/admin?admin=true", true)).isEqualTo(HttpStatus.OK);
        verify(groups).setMemberAdmin(7L, 10L, 8L, true);
        assertThat(put("/api/v1/groups/10/members/8/admin?admin=false", true)).isEqualTo(HttpStatus.OK);
        verify(groups).setMemberAdmin(7L, 10L, 8L, false);
    }

    @Test void groupDeletionRequiresAuthenticationAndUsesRequesterIdentity() throws Exception {
        var endpoint = java.net.URI.create("http://localhost:" + port + "/api/v1/groups/10");
        var client = java.net.http.HttpClient.newHttpClient();
        var anonymous = java.net.http.HttpRequest.newBuilder(endpoint).DELETE().build();
        assertThat(client.send(anonymous, java.net.http.HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
        verifyNoInteractions(groups);
        var authenticated = java.net.http.HttpRequest.newBuilder(endpoint).header("Authorization", "Bearer test-access").DELETE().build();
        assertThat(client.send(authenticated, java.net.http.HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(204);
        verify(groups).deleteGroup(7L, 10L);
    }

    @Test void attachmentEndpointRejectsAnonymousAndUnrelatedUsersBeforeReadingStorage() throws Exception {
        String path = "/v1/attachments/download/security-test-private.jpg";
        var endpoint = java.net.URI.create("http://localhost:" + port + "/api" + path);
        var client = java.net.http.HttpClient.newHttpClient();
        var anonymous = java.net.http.HttpRequest.newBuilder(endpoint).GET().build();
        assertThat(client.send(anonymous, java.net.http.HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(401);
        var authenticated = java.net.http.HttpRequest.newBuilder(endpoint).header("Authorization", "Bearer test-access").GET().build();
        assertThat(client.send(authenticated, java.net.http.HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(404);
        verifyNoInteractions(storage);
        when(attachmentAccess.canRead(path, 7L)).thenReturn(true);
        when(storage.enabled()).thenReturn(true);
        when(storage.download("security-test-private.jpg")).thenReturn(ResponseEntity.ok().header("Cache-Control", "private, no-store")
                .body(new org.springframework.core.io.ByteArrayResource("private bytes".getBytes())));
        var response = client.send(authenticated, java.net.http.HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("private bytes");
        assertThat(response.headers().firstValue("Cache-Control")).contains("private, no-store");
    }

    @Test void protectedRoutesStillRejectMissingTokens() throws Exception {
        assertThat(put("/api/v1/groups/10/members/8/admin?admin=true", false)).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(put("/api/error", false)).isEqualTo(HttpStatus.UNAUTHORIZED);
        verifyNoInteractions(groups);
    }
}
