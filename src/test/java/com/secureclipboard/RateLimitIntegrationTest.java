package com.secureclipboard;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestRedisConfig.class)
@ActiveProfiles({"test", "ratelimit"})
class RateLimitIntegrationTest {

    private static final String TEST_IP = "192.0.2.10";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TestRedisConfig.RateLimitCounterStore counterStore;

    @BeforeEach
    void resetRateLimitCounters() {
        counterStore.clear();
    }

    @Test
    void shouldAllowThreeClipboardCreationsAndRejectFourth() throws Exception {
        createClipboard().andExpect(status().isCreated());
        createClipboard().andExpect(status().isCreated());
        createClipboard().andExpect(status().isCreated());

        createClipboard()
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.error").value("Too Many Requests"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    @Test
    void shouldAllowThreeHandshakesAndRejectFourth() throws Exception {
        MvcResult creationResult = createClipboard()
                .andExpect(status().isCreated())
                .andReturn();

        String response = creationResult.getResponse().getContentAsString();

        String clipboardCode = com.jayway.jsonpath.JsonPath
                .read(response, "$.clipboardCode");

        handshake(clipboardCode).andExpect(status().isOk());
        handshake(clipboardCode).andExpect(status().isOk());
        handshake(clipboardCode).andExpect(status().isOk());

        handshake(clipboardCode)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.error").value("Too Many Requests"))
                .andExpect(jsonPath("$.message").isNotEmpty());
    }

    private ResultActions createClipboard() throws Exception {
        return mockMvc.perform(post("/api/clipboards")
                .with(request -> {
                    request.setRemoteAddr(TEST_IP);
                    return request;
                })
                .contentType(MediaType.APPLICATION_JSON));
    }

    private ResultActions handshake(String clipboardCode) throws Exception {
        return mockMvc.perform(get(
                        "/api/clipboards/{code}/handshake",
                        clipboardCode
                )
                .with(request -> {
                    request.setRemoteAddr(TEST_IP);
                    return request;
                }));
    }
}
