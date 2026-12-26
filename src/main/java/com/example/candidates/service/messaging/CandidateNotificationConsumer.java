package com.example.candidates.service.messaging;

import com.example.candidates.config.kafka.KafkaTopicConfig;
import com.example.candidates.dto.event.CandidateEventType;
import com.example.candidates.dto.event.CandidateLifecycleEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Independent Kafka consumer group for asynchronous notifications (welcome emails,
 * status-change alerts, recruiter Slack pings).
 */
@Component
@ConditionalOnProperty(name = "app.kafka.enabled", havingValue = "true")
public class CandidateNotificationConsumer {

    private static final Logger log = LoggerFactory.getLogger(CandidateNotificationConsumer.class);

    @KafkaListener(
            topics = "${app.kafka.topics.candidate-events:" + KafkaTopicConfig.DEFAULT_CANDIDATE_EVENTS_TOPIC + "}",
            groupId = "candidate-notifications",
            containerFactory = "candidateEventListenerFactory"
    )
    public void onCandidateEvent(CandidateLifecycleEvent event) {
        if (event.eventType() == CandidateEventType.CANDIDATE_CREATED
                || event.eventType() == CandidateEventType.CANDIDATE_STATUS_CHANGED) {
            // Extension point: fetch recipient address securely and dispatch via SMTP/SES/SendGrid.
            log.info("KAFKA_NOTIFICATION_DISPATCHED eventId={} type={} candidateId={} requestId={}",
                    event.eventId(), event.eventType(), event.candidateId(), event.requestId());
        }
    }
}
