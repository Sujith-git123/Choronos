package io.chronos.controlplane;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Ensures destructive fault-injection routes are completely absent unless explicitly enabled.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class FaultInjectionDisabledByDefaultTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void faultInjectionRoutesReturnNotFoundWhenDisabled() throws Exception {
        mockMvc.perform(post("/api/v1/lab/jobs/burst")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"count\":2}"))
                .andExpect(status().isNotFound());
    }
}
