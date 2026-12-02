package com.capstone.platform.exception;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

class GlobalExceptionHandlerTest {

    @RestController
    static class Endpoints {
        @GetMapping("/client-gone")
        String clientGone() throws AsyncRequestNotUsableException {
            throw new AsyncRequestNotUsableException("ServletOutputStream failed to flush: Broken pipe");
        }

        @GetMapping("/boom")
        String boom() {
            throw new IllegalStateException("boom");
        }
    }

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new Endpoints())
            .setControllerAdvice(new GlobalExceptionHandler()).build();

    @Test
    void aBrowserThatWentAwayIsNotReportedAsAServerError() throws Exception {
        MvcResult result = mvc.perform(get("/client-gone")).andReturn();

        assertEquals(200, result.getResponse().getStatus(), "no error status is written");
        assertEquals("", result.getResponse().getContentAsString(), "nothing is written to a closed connection");
    }

    @Test
    void otherExceptionsAreStillServerErrors() throws Exception {
        MvcResult result = mvc.perform(get("/boom")).andReturn();

        assertEquals(500, result.getResponse().getStatus());
    }
}
