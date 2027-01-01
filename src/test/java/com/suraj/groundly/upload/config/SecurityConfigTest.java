package com.suraj.groundly.upload.config;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
        properties = {
            "aws.s3.enabled=false",
            "opensearch.enabled=false",
            "spring.data.elasticsearch.repositories.enabled=false",
            "app.document-processing.publisher=logging",
            "security.jwt.enabled=true",
            "security.jwt.issuer-uri=http://auth.test"
        })
@AutoConfigureMockMvc
class SecurityConfigTest {

    @Autowired private MockMvc mvc;

    @Test
    void apiNeedsAToken() throws Exception {
        mvc.perform(get("/api/uploads/files/unknown")).andExpect(status().isUnauthorized());
    }

    @Test
    void apiAcceptsAToken() throws Exception {
        mvc.perform(get("/api/uploads/files/unknown").with(jwt())).andExpect(status().isNotFound());
    }

    @Test
    void healthStaysOpen() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }
}
