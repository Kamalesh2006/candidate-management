package com.example.candidates.config.elasticsearch;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.elasticsearch.repository.config.EnableElasticsearchRepositories;

/**
 * Enables Spring Data Elasticsearch repositories only when {@code app.elasticsearch.enabled=true}
 * so the app and automated tests run cleanly without requiring an ES cluster locally.
 */
@Configuration
@ConditionalOnProperty(name = "app.elasticsearch.enabled", havingValue = "true")
@EnableElasticsearchRepositories(basePackages = "com.example.candidates.repository.search")
public class ElasticsearchConfig {

    @Bean
    public String candidateSearchIndexName(
            @Value("${app.elasticsearch.index-name:candidates}") String indexName
    ) {
        return indexName;
    }
}
