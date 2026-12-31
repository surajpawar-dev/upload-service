package com.suraj.rag.upload;

import static org.assertj.core.api.Assertions.assertThat;

import com.suraj.rag.upload.service.FileUploadService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

@SpringBootTest(
        properties = {
            "aws.s3.enabled=false",
            "opensearch.enabled=false",
            "spring.data.elasticsearch.repositories.enabled=false",
            "app.document-processing.publisher=logging"
        })
class RagUploadServiceApplicationTests {

    @Autowired private ApplicationContext context;

    @Test
    void contextLoads() {
        assertThat(context.getBean(FileUploadService.class)).isNotNull();
    }
}
