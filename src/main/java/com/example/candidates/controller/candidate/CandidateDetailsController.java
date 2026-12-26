package com.example.candidates.controller.candidate;

import com.example.candidates.config.security.PhotoSecurityValidator;
import com.example.candidates.config.security.PhotoUploadSecurityFilter;
import com.example.candidates.domain.candidate.CandidatePhoto;
import com.example.candidates.dto.candidate.CandidateCompensationRequest;
import com.example.candidates.dto.candidate.CandidateCompensationResponse;
import com.example.candidates.dto.candidate.CandidatePhotoMetadataResponse;
import com.example.candidates.dto.candidate.CandidateWhereaboutsRequest;
import com.example.candidates.dto.candidate.CandidateWhereaboutsResponse;
import com.example.candidates.dto.department.DepartmentHistoryResponse;
import com.example.candidates.dto.department.DepartmentTransferRequest;
import com.example.candidates.service.candidate.CandidateDetailsService;
import com.example.candidates.service.candidate.CandidatePhotoService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

@RestController
@RequestMapping("/api/v1/candidates/{candidateId}")
@Tag(name = "Candidate Details & History", description = "Role-restricted whereabouts, compensation, and department history")
public class CandidateDetailsController {

    private final CandidateDetailsService detailsService;
    private final CandidatePhotoService photoService;

    public CandidateDetailsController(CandidateDetailsService detailsService, CandidatePhotoService photoService) {
        this.detailsService = detailsService;
        this.photoService = photoService;
    }

    @GetMapping("/whereabouts")
    @PreAuthorize("hasAnyRole('HR', 'ADMIN', 'RECRUITER')")
    @Operation(summary = "View candidate whereabouts (full street/postal address restricted to HR / ADMIN)")
    public CandidateWhereaboutsResponse getWhereabouts(@PathVariable Long candidateId) {
        return detailsService.getWhereabouts(candidateId);
    }

    @PutMapping("/whereabouts")
    @PreAuthorize("hasAnyRole('HR', 'ADMIN', 'RECRUITER')")
    @Operation(summary = "Create or update candidate whereabouts (full street/postal edits restricted to HR / ADMIN)")
    public CandidateWhereaboutsResponse upsertWhereabouts(
            @PathVariable Long candidateId,
            @Valid @RequestBody CandidateWhereaboutsRequest request
    ) {
        return detailsService.upsertWhereabouts(candidateId, request);
    }

    @GetMapping("/compensation")
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    @Operation(summary = "View candidate salary and notice period (HR / ADMIN only)")
    public CandidateCompensationResponse getCompensation(@PathVariable Long candidateId) {
        return detailsService.getCompensation(candidateId);
    }

    @PutMapping("/compensation")
    @PreAuthorize("hasAnyRole('HR', 'ADMIN')")
    @Operation(summary = "Create or update candidate salary and notice period (HR / ADMIN only)")
    public CandidateCompensationResponse upsertCompensation(
            @PathVariable Long candidateId,
            @Valid @RequestBody CandidateCompensationRequest request
    ) {
        return detailsService.upsertCompensation(candidateId, request);
    }

    @GetMapping("/department-history")
    @Operation(summary = "View current and previous departments for a candidate")
    public List<DepartmentHistoryResponse> getDepartmentHistory(@PathVariable Long candidateId) {
        return detailsService.getDepartmentHistory(candidateId);
    }

    @PostMapping("/department-transfers")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAnyRole('HR', 'ADMIN', 'RECRUITER')")
    @Operation(summary = "Transfer candidate to a department and close previous active assignment")
    public DepartmentHistoryResponse transferDepartment(
            @PathVariable Long candidateId,
            @Valid @RequestBody DepartmentTransferRequest request
    ) {
        return detailsService.transferDepartment(candidateId, request);
    }

    @GetMapping("/photo")
    @Operation(summary = "Fetch candidate profile photo bytes (returns 404 when none is uploaded)")
    public ResponseEntity<byte[]> getPhoto(@PathVariable Long candidateId) {
        CandidatePhoto photo = photoService.getPhoto(candidateId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(photo.getContentType()))
                .contentLength(photo.getFileSize())
                .cacheControl(CacheControl.noStore())
                .header("X-Photo-Variant", "original")
                .body(photo.getPhotoData());
    }

    @GetMapping("/photo/thumbnail")
    @Operation(summary = "Fetch async Kafka-generated low-byte thumbnail (falls back to original while pending)")
    public ResponseEntity<byte[]> getPhotoThumbnail(@PathVariable Long candidateId) {
        CandidatePhotoService.PhotoPayload payload = photoService.getThumbnailOrOriginal(candidateId);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(payload.contentType()))
                .contentLength(payload.fileSize())
                .cacheControl(CacheControl.noStore())
                .header("X-Photo-Variant", payload.variant())
                .body(payload.bytes());
    }

    @PutMapping(value = "/photo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAnyRole('HR', 'ADMIN', 'RECRUITER')")
    @Operation(summary = "Upload or replace candidate profile photo (JPEG, PNG, or WebP; size-limited)")
    public CandidatePhotoMetadataResponse uploadPhoto(
            @PathVariable Long candidateId,
            @RequestPart("file") MultipartFile file,
            HttpServletRequest request
    ) {
        PhotoSecurityValidator.ValidatedPhoto validated =
                (PhotoSecurityValidator.ValidatedPhoto) request.getAttribute(PhotoUploadSecurityFilter.VALIDATED_PHOTO_ATTR);
        return validated != null
                ? photoService.uploadValidatedPhoto(candidateId, validated)
                : photoService.uploadPhoto(candidateId, file);
    }

    @DeleteMapping("/photo")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAnyRole('HR', 'ADMIN', 'RECRUITER')")
    @Operation(summary = "Remove candidate profile photo")
    public void deletePhoto(@PathVariable Long candidateId) {
        photoService.deletePhoto(candidateId);
    }
}
