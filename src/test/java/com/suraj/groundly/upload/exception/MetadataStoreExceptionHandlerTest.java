package com.suraj.groundly.upload.exception;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;

class MetadataStoreExceptionHandlerTest {

    @Test
    void anUnreachableIndexIsAServiceUnavailableProblem() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/uploads/files/1");

        ProblemDetail problem =
                new MetadataStoreExceptionHandler()
                        .handleUnavailable(
                                new DataAccessResourceFailureException("connection refused"),
                                request);

        assertThat(problem.getStatus()).isEqualTo(503);
        assertThat(problem.getProperties()).containsEntry("code", "METADATA_STORE_UNAVAILABLE");
        assertThat(problem.getDetail()).doesNotContain("connection refused");
    }
}
