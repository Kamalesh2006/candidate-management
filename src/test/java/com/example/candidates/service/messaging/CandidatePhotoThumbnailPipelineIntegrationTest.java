package com.example.candidates.service.messaging;

import com.example.candidates.domain.candidate.CandidatePhotoThumbnail;
import com.example.candidates.domain.outbox.OutboxEvent;
import com.example.candidates.dto.event.CandidateEventType;
import com.example.candidates.repository.candidate.CandidatePhotoThumbnailRepository;
import com.example.candidates.repository.outbox.OutboxEventRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies strictly asynchronous profile photo thumbnailing end to end via real embedded Kafka:
 * PUT /photo -> candidate_photos + outbox_events (no sync thumbnailing, zero image bytes in Kafka)
 * -> OutboxPublisherJob -> Kafka -> CandidatePhotoThumbnailConsumer -> candidate_photo_thumbnails.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EmbeddedKafka(
        partitions = 3,
        topics = {"candidate.events", "candidate.events.dlt"}
)
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:photo_kafka_test_db;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "app.cache.key-prefix=candidate-mgmt-photo-kafka-test:",
        "app.kafka.enabled=true",
        "app.kafka.outbox.poll-delay-ms=3600000",
        "spring.kafka.bootstrap-servers=${spring.embedded.kafka.brokers}"
})
class CandidatePhotoThumbnailPipelineIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private OutboxPublisherJob outboxPublisherJob;

    @Autowired
    private CandidatePhotoThumbnailRepository thumbnailRepository;

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void uploadTriggersAsyncKafkaThumbnailingAndDeleteCascadesCleanly() throws Exception {
        long candidateId = createCandidate();
        byte[] largePng = createPng(400, 400, new Color(15, 82, 87));

        // 1. Upload original photo.
        MockMultipartFile file1 = new MockMultipartFile("file", "avatar.png", "image/png", largePng);
        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/v1/candidates/{id}/photo", candidateId)
                        .file(file1)
                        .with(req -> { req.setMethod("PUT"); return req; }))
                .andExpect(status().isOk());

        // 2. Strictly async: thumbnail MUST NOT exist synchronously after upload.
        assertThat(thumbnailRepository.findById(candidateId)).isEmpty();
        mockMvc.perform(get("/api/v1/candidates/{id}/photo/thumbnail", candidateId))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Photo-Variant", "original"));

        // 3. Outbox event queued with zero image bytes.
        List<OutboxEvent> events = outboxEventRepository.findByAggregateIdOrderByIdAsc(candidateId);
        assertThat(events).extracting(OutboxEvent::getEventType)
                .contains(CandidateEventType.CANDIDATE_PHOTO_UPDATED.name());
        OutboxEvent photoEvent = events.stream()
                .filter(e -> CandidateEventType.CANDIDATE_PHOTO_UPDATED.name().equals(e.getEventType()))
                .findFirst().orElseThrow();
        assertThat(photoEvent.getPayload()).hasSizeLessThan(500);

        // 4. Relay via embedded Kafka and wait for async consumer to generate thumbnail.
        outboxPublisherJob.publishPendingEvents();
        CandidatePhotoThumbnail thumb = awaitThumbnail(candidateId, 0L);

        assertThat(thumb.getContentType()).isEqualTo("image/jpeg");
        assertThat(thumb.getFileSize()).isGreaterThan(0);

        MvcResult thumbResp = mockMvc.perform(get("/api/v1/candidates/{id}/photo/thumbnail", candidateId))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Photo-Variant", "thumbnail"))
                .andReturn();
        BufferedImage decodedThumb = ImageIO.read(new ByteArrayInputStream(thumbResp.getResponse().getContentAsByteArray()));
        assertThat(decodedThumb).isNotNull();
        assertThat(decodedThumb.getWidth()).isLessThanOrEqualTo(128);
        assertThat(decodedThumb.getHeight()).isLessThanOrEqualTo(128);

        // 5. Replacing photo clears stale thumbnail immediately and regenerates for new version via Kafka.
        byte[] replacementPng = createPng(300, 200, new Color(146, 0, 40));
        MockMultipartFile file2 = new MockMultipartFile("file", "avatar2.png", "image/png", replacementPng);
        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/v1/candidates/{id}/photo", candidateId)
                        .file(file2)
                        .with(req -> { req.setMethod("PUT"); return req; }))
                .andExpect(status().isOk());

        assertThat(thumbnailRepository.findById(candidateId)).isEmpty();
        mockMvc.perform(get("/api/v1/candidates/{id}/photo/thumbnail", candidateId))
                .andExpect(status().isOk())
                .andExpect(header().string("X-Photo-Variant", "original"));

        outboxPublisherJob.publishPendingEvents();
        CandidatePhotoThumbnail updatedThumb = awaitThumbnail(candidateId, 1L);
        assertThat(updatedThumb.getSourceVersion()).isGreaterThanOrEqualTo(1L);

        // 6. Delete removes both original and thumbnail cleanly.
        mockMvc.perform(delete("/api/v1/candidates/{id}/photo", candidateId))
                .andExpect(status().isNoContent());
        assertThat(thumbnailRepository.findById(candidateId)).isEmpty();
        mockMvc.perform(get("/api/v1/candidates/{id}/photo/thumbnail", candidateId))
                .andExpect(status().isNotFound());
    }

    private CandidatePhotoThumbnail awaitThumbnail(long candidateId, long minSourceVersion) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 15_000L;
        while (System.currentTimeMillis() < deadline) {
            Optional<CandidatePhotoThumbnail> found = thumbnailRepository.findById(candidateId);
            if (found.isPresent() && found.get().getSourceVersion() >= minSourceVersion) {
                return found.get();
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Timed out waiting for async Kafka thumbnail for candidate " + candidateId
                + " with sourceVersion >= " + minSourceVersion);
    }

    private byte[] createPng(int width, int height, Color color) throws Exception {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setColor(color);
            g.fillRect(0, 0, width, height);
            g.setColor(Color.WHITE);
            g.fillOval(width / 4, height / 4, width / 2, height / 2);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        ImageIO.write(img, "png", baos);
        return baos.toByteArray();
    }

    private long createCandidate() throws Exception {
        MvcResult created = mockMvc.perform(post("/api/v1/candidates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "firstName": "Async",
                                  "lastName": "Thumb",
                                  "email": "thumb-%s@example.com",
                                  "yearsExperience": 4.0,
                                  "skills": ["Java", "Kafka"]
                                }
                                """.formatted(UUID.randomUUID())))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asLong();
    }
}
