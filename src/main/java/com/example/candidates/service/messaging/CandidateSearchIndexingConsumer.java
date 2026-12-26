package com.example.candidates.service.messaging;

import com.example.candidates.config.kafka.KafkaTopicConfig;
import com.example.candidates.dto.event.CandidateLifecycleEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Independent Kafka consumer group for asynchronous search indexing (e.g., Elasticsearch /
 * OpenSearch upsert on create/update/restore, delete on archive).
 */
@Component
@ConditionalOnProperty(name = "app.kafka.enabled", havingValue = "true")
public class CandidateSearchIndexingConsumer {

    private static final Logger log = LoggerFactory.getLogger(CandidateSearchIndexingConsumer.class);

    @KafkaListener(
            topics = "${app.kafka.topics.candidate-events:" + KafkaTopicConfig.DEFAULT_CANDIDATE_EVENTS_TOPIC + "}",
            groupId = "candidate-search-indexer",
            containerFactory = "candidateEventListenerFactory"
    )
    public void onCandidateEvent(CandidateLifecycleEvent event) {
        // Extension point: build RBAC-safe search projection and upsert/remove document in Elasticsearch.
        log.info("KAFKA_SEARCH_INDEX_SYNC eventId={} type={} candidateId={} requestId={}",
                event.eventId(), event.eventType(), event.candidateId(), event.requestId());
    }
}
