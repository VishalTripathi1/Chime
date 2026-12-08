package com.messaging.presentation.exception;

import jakarta.servlet.http.HttpServletResponse;
import org.apache.catalina.connector.ClientAbortException;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class GlobalExceptionHandlerTest {
    @RestController static class Files {
        @GetMapping("/broken-image") void broken(HttpServletResponse response) {
            response.setContentType("image/jpeg");
            throw new IllegalStateException("Failure before streaming");
        }
        @GetMapping("/disconnected-image") void disconnected(HttpServletResponse response) throws Exception {
            response.setContentType("image/jpeg");
            response.getOutputStream().write(new byte[]{1, 2, 3});
            response.flushBuffer();
            throw new ClientAbortException("Broken pipe");
        }
    }
    @Test void preStreamFailureReturnsJsonRatherThanTryingToEncodeErrorAsJpeg() throws Exception {
        MockMvcBuilders.standaloneSetup(new Files()).setControllerAdvice(new GlobalExceptionHandler()).build()
                .perform(get("/broken-image")).andExpect(status().isInternalServerError())
                .andExpect(content().contentType(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("message").value("An unexpected error occurred"));
    }
    @Test void disconnectedDownloadDoesNotAppendAnErrorBody() throws Exception {
        MockMvcBuilders.standaloneSetup(new Files()).setControllerAdvice(new GlobalExceptionHandler()).build()
                .perform(get("/disconnected-image"))
                .andExpect(content().bytes(new byte[]{1, 2, 3}));
    }
}
