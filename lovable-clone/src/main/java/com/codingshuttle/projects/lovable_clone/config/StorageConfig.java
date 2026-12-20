package com.codingshuttle.projects.lovable_clone.config;

import io.minio.MinioClient;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
@Configuration
@ConfigurationProperties(prefix = "minio")
public class StorageConfig
{
    private String url;
    private String accessKey;
    private String secretKey;
    private String projectBucket;

    @Bean
    public MinioClient minioClient()
    {
        return MinioClient.builder()
                .endpoint(url)
                .credentials(accessKey, secretKey)
                .build();
    }
}
