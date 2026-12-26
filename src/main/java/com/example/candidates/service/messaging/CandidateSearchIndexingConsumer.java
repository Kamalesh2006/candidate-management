package com.example.candidates.service.messaging;

import com.example.candidates.config.kafka.KafkaTopicConfig;
import com.example.candidates.dto.event.CandidateEventType;
import com.example.candidates.dto.event.CandidateLifecycleEvent;
import com.example.candidates.service.search.CandidateSearchIndexService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Real Kafka consumer group that keeps the Elasticsearch candidate index synced
 * asynchronously via {@link CandidateSearchIndexService}. Active only when both
 * {@code app.kafka.enabled=true} and {@code app.elasticsearch.enabled=true}.
 */
@Component
@ConditionalOnProperty(prefix = "app", name = {"kafka.enabled", "elasticsearch.enabled"}, havingValue = "true")
public class CandidateSearchIndexingConsumer {

    private static final Logger log = LoggerFactory.getLogger(CandidateSearchIndexingConsumer.class);

    private final CandidateSearchIndexService searchIndexService;

    public CandidateSearchIndexingConsumer(CandidateSearchIndexService searchIndexService) {
        this.searchIndexService = searchIndexService;
    }

    @KafkaListener(
            topics = "${app.kafka.topics.candidate-events:" + KafkaTopicConfig.DEFAULT_CANDIDATE_EVENTS_TOPIC + "}",
            groupId = "candidate-search-indexer",
            containerFactory = "candidateEventListenerFactory"
    )
    public void onCandidateEvent(CandidateLifecycleEvent event) {
        if (event.eventType() == CandidateEventType.CANDIDATE_PHOTO_UPDATED
                || event.eventType() == CandidateEventType.CANDIDATE_PHOTO_DELETED) {
            return;
        }
        if (event.eventType() == CandidateEventType.CANDIDATE_ARCHIVED) {
            searchIndexService.removeCandidate(event.candidateId());
        } else {
            searchIndexService.indexCandidate(event.candidateId());
        }
        log.info("KAFKA_SEARCH_INDEX_SYNCED eventId={} type={} candidateId={} requestId={}",
                event.eventId(), event.eventType(), event.candidateId(), event.requestId());
    }
}
