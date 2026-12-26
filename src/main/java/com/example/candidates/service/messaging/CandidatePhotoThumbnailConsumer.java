package com.example.candidates.service.messaging;

import com.example.candidates.config.kafka.KafkaTopicConfig;
import com.example.candidates.dto.event.CandidateEventType;
import com.example.candidates.dto.event.CandidateLifecycleEvent;
import com.example.candidates.service.candidate.CandidatePhotoService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Dedicated Kafka consumer group that asynchronously generates low-byte profile
 * photo thumbnails in {@code candidate_photo_thumbnails}. Active only when
 * {@code app.kafka.enabled=true}.
 */
@Component
@ConditionalOnProperty(prefix = "app.kafka", name = "enabled", havingValue = "true")
public class CandidatePhotoThumbnailConsumer {

    private static final Logger log = LoggerFactory.getLogger(CandidatePhotoThumbnailConsumer.class);

    private final CandidatePhotoService photoService;

    public CandidatePhotoThumbnailConsumer(CandidatePhotoService photoService) {
        this.photoService = photoService;
    }

    @KafkaListener(
            topics = "${app.kafka.topics.candidate-events:" + KafkaTopicConfig.DEFAULT_CANDIDATE_EVENTS_TOPIC + "}",
            groupId = "candidate-photo-thumbnailer",
            containerFactory = "candidateEventListenerFactory"
    )
    public void onCandidateEvent(CandidateLifecycleEvent event) {
        if (event.eventType() != CandidateEventType.CANDIDATE_PHOTO_UPDATED) {
            return;
        }
        boolean generated = photoService.generateThumbnailForCandidate(event.candidateId());
        log.info("KAFKA_PHOTO_THUMBNAIL_EVENT eventId={} candidateId={} generated={} requestId={}",
                event.eventId(), event.candidateId(), generated, event.requestId());
    }
}
