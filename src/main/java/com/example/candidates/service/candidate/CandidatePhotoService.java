package com.example.candidates.service.candidate;

import com.example.candidates.config.cache.RedisCacheConfig;
import com.example.candidates.config.security.PhotoSecurityValidator;
import com.example.candidates.domain.candidate.Candidate;
import com.example.candidates.domain.candidate.CandidatePhoto;
import com.example.candidates.domain.candidate.CandidatePhotoThumbnail;
import com.example.candidates.dto.candidate.CandidatePhotoMetadataResponse;
import com.example.candidates.dto.event.CandidateEventType;
import com.example.candidates.exception.domain.ResourceNotFoundException;
import com.example.candidates.repository.candidate.CandidatePhotoRepository;
import com.example.candidates.repository.candidate.CandidatePhotoThumbnailRepository;
import com.example.candidates.repository.candidate.CandidateRepository;
import com.example.candidates.service.messaging.OutboxService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.Optional;

/**
 * Manages optional candidate profile photos stored in MySQL.
 * Upload validation runs primarily in {@code PhotoUploadSecurityFilter} (via
 * {@link PhotoSecurityValidator}) and falls back to validating directly here if invoked outside HTTP.
 *
 * <p>Thumbnails are generated strictly asynchronously via Outbox -&gt; Kafka -&gt;
 * {@code CandidatePhotoThumbnailConsumer}. No thumbnail encoding runs on the upload HTTP thread.
 */
@Service
public class CandidatePhotoService {

    private static final Logger log = LoggerFactory.getLogger(CandidatePhotoService.class);

    public record PhotoPayload(String contentType, long fileSize, byte[] bytes, String variant) {
    }

    private final CandidateRepository candidateRepository;
    private final CandidatePhotoRepository photoRepository;
    private final CandidatePhotoThumbnailRepository thumbnailRepository;
    private final CandidatePhotoThumbnailGenerator thumbnailGenerator;
    private final PhotoSecurityValidator photoValidator;
    private final OutboxService outboxService;

    public CandidatePhotoService(
            CandidateRepository candidateRepository,
            CandidatePhotoRepository photoRepository,
            CandidatePhotoThumbnailRepository thumbnailRepository,
            CandidatePhotoThumbnailGenerator thumbnailGenerator,
            PhotoSecurityValidator photoValidator,
            OutboxService outboxService
    ) {
        this.candidateRepository = candidateRepository;
        this.photoRepository = photoRepository;
        this.thumbnailRepository = thumbnailRepository;
        this.thumbnailGenerator = thumbnailGenerator;
        this.photoValidator = photoValidator;
        this.outboxService = outboxService;
    }

    @Transactional(readOnly = true)
    public CandidatePhoto getPhoto(Long candidateId) {
        ensureCandidateExists(candidateId);
        return photoRepository.findById(candidateId)
                .orElseThrow(() -> new ResourceNotFoundException("Profile photo not found for candidate id: " + candidateId));
    }

    @Transactional(readOnly = true)
    public PhotoPayload getThumbnailOrOriginal(Long candidateId) {
        ensureCandidateExists(candidateId);
        Optional<CandidatePhotoThumbnail> thumb = thumbnailRepository.findById(candidateId);
        if (thumb.isPresent()) {
            CandidatePhotoThumbnail t = thumb.get();
            return new PhotoPayload(t.getContentType(), t.getFileSize(), t.getThumbnailData(), "thumbnail");
        }
        CandidatePhoto original = photoRepository.findById(candidateId)
                .orElseThrow(() -> new ResourceNotFoundException("Profile photo not found for candidate id: " + candidateId));
        return new PhotoPayload(original.getContentType(), original.getFileSize(), original.getPhotoData(), "original");
    }

    @Transactional
    @CacheEvict(cacheNames = RedisCacheConfig.CANDIDATES_CACHE, key = "#candidateId")
    public CandidatePhotoMetadataResponse uploadPhoto(Long candidateId, MultipartFile file) {
        PhotoSecurityValidator.ValidatedPhoto validated = photoValidator.validate(file);
        return uploadValidatedPhoto(candidateId, validated);
    }

    @Transactional
    @CacheEvict(cacheNames = RedisCacheConfig.CANDIDATES_CACHE, key = "#candidateId")
    public CandidatePhotoMetadataResponse uploadValidatedPhoto(
            Long candidateId,
            PhotoSecurityValidator.ValidatedPhoto validated
    ) {
        Candidate candidate = candidateRepository.findById(candidateId)
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found with id: " + candidateId));

        CandidatePhoto photo = photoRepository.findById(candidateId)
                .map(existing -> {
                    existing.update(validated.contentType(), validated.bytes());
                    return existing;
                })
                .orElseGet(() -> new CandidatePhoto(candidate, validated.contentType(), validated.bytes()));

        CandidatePhoto saved = photoRepository.saveAndFlush(photo);
        // Clear any outdated thumbnail so /photo/thumbnail never flashes the previous image
        // while Kafka generates the new low-byte thumbnail asynchronously.
        thumbnailRepository.deleteById(candidateId);

        candidate.setHasPhoto(true);
        candidateRepository.save(candidate);

        // Publish PII-free metadata event inside the same ACID transaction (zero image bytes in Kafka).
        outboxService.enqueueCandidateEvent(CandidateEventType.CANDIDATE_PHOTO_UPDATED, candidateId);
        return CandidatePhotoMetadataResponse.from(saved);
    }

    @Transactional
    @CacheEvict(cacheNames = RedisCacheConfig.CANDIDATES_CACHE, key = "#candidateId")
    public void deletePhoto(Long candidateId) {
        Candidate candidate = candidateRepository.findById(candidateId)
                .orElseThrow(() -> new ResourceNotFoundException("Candidate not found with id: " + candidateId));

        thumbnailRepository.deleteById(candidateId);
        photoRepository.deleteById(candidateId);
        if (candidate.hasPhoto()) {
            candidate.setHasPhoto(false);
            candidateRepository.save(candidate);
        }
        outboxService.enqueueCandidateEvent(CandidateEventType.CANDIDATE_PHOTO_DELETED, candidateId);
    }

    /**
     * Generates and persists a low-byte thumbnail for the current version of a candidate's photo.
     * Safe for duplicate/out-of-order Kafka delivery and deleted-photo races.
     */
    @Transactional
    public boolean generateThumbnailForCandidate(Long candidateId) {
        Optional<CandidatePhoto> maybePhoto = photoRepository.findById(candidateId);
        if (maybePhoto.isEmpty()) {
            log.info("PHOTO_THUMBNAIL_SKIPPED reason=photo_deleted candidateId={}", candidateId);
            return false;
        }
        CandidatePhoto photo = maybePhoto.get();
        long sourceVersion = photo.getVersion() != null ? photo.getVersion() : 0L;

        Optional<CandidatePhotoThumbnail> existing = thumbnailRepository.findById(candidateId);
        if (existing.isPresent() && existing.get().getSourceVersion() >= sourceVersion) {
            log.debug("PHOTO_THUMBNAIL_SKIPPED reason=already_up_to_date candidateId={} version={}", candidateId, sourceVersion);
            return false;
        }

        Optional<byte[]> thumbBytes = thumbnailGenerator.generate(photo.getPhotoData(), photo.getContentType());
        if (thumbBytes.isEmpty()) {
            return false;
        }

        byte[] bytes = thumbBytes.get();
        CandidatePhotoThumbnail thumb = existing
                .map(t -> {
                    t.update(CandidatePhotoThumbnailGenerator.THUMBNAIL_CONTENT_TYPE, bytes, sourceVersion);
                    return t;
                })
                .orElseGet(() -> new CandidatePhotoThumbnail(
                        photo, CandidatePhotoThumbnailGenerator.THUMBNAIL_CONTENT_TYPE, bytes, sourceVersion
                ));
        thumbnailRepository.saveAndFlush(thumb);
        log.info("PHOTO_THUMBNAIL_GENERATED candidateId={} sourceVersion={} originalBytes={} thumbBytes={}",
                candidateId, sourceVersion, photo.getFileSize(), bytes.length);
        return true;
    }

    private void ensureCandidateExists(Long candidateId) {
        if (!candidateRepository.existsById(candidateId)) {
            throw new ResourceNotFoundException("Candidate not found with id: " + candidateId);
        }
    }
}
