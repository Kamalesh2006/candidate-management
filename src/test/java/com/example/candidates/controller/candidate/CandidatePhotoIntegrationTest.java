package com.example.candidates.controller.candidate;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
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
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:photo_test_db;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "app.cache.key-prefix=candidate-mgmt-photo-test:",
        "app.photo.max-bytes=2048",
        "app.photo.thumbnail.max-source-dimension=100"
})
class CandidatePhotoIntegrationTest {

    private static final byte[] VALID_PNG = encodeImage("png", 16, 16);
    private static final byte[] VALID_JPEG = encodeImage("jpg", 16, 16);

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void uploadFetchReplaceAndDeletePhotoUpdatesHasPhotoFlagAndSetsCsp() throws Exception {
        long candidateId = createCandidate();

        mockMvc.perform(get("/api/v1/candidates/{id}", candidateId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasPhoto").value(false));
        mockMvc.perform(get("/api/v1/candidates/{id}/photo", candidateId))
                .andExpect(status().isNotFound());

        // Upload real PNG with application/octet-stream -> server stores verified image/png.
        MockMultipartFile pngFile = new MockMultipartFile("file", "avatar.png", "application/octet-stream", VALID_PNG);
        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/v1/candidates/{id}/photo", candidateId)
                        .file(pngFile)
                        .with(req -> { req.setMethod("PUT"); return req; }))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.candidateId").value(candidateId))
                .andExpect(jsonPath("$.contentType").value("image/png"))
                .andExpect(jsonPath("$.fileSize").value(VALID_PNG.length));

        mockMvc.perform(get("/api/v1/candidates/{id}", candidateId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasPhoto").value(true));

        mockMvc.perform(get("/api/v1/candidates/{id}/photo", candidateId))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/png"))
                .andExpect(header().string("Content-Security-Policy", "default-src 'none'; sandbox"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(content().bytes(VALID_PNG));

        // Replace with real JPEG.
        MockMultipartFile jpegFile = new MockMultipartFile("file", "avatar.jpg", "image/jpeg", VALID_JPEG);
        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/v1/candidates/{id}/photo", candidateId)
                        .file(jpegFile)
                        .with(req -> { req.setMethod("PUT"); return req; }))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.contentType").value("image/jpeg"));

        mockMvc.perform(get("/api/v1/candidates/{id}/photo", candidateId))
                .andExpect(status().isOk())
                .andExpect(content().contentType("image/jpeg"))
                .andExpect(content().bytes(VALID_JPEG));

        // Delete resets hasPhoto=false.
        mockMvc.perform(delete("/api/v1/candidates/{id}/photo", candidateId))
                .andExpect(status().isNoContent());
        mockMvc.perform(get("/api/v1/candidates/{id}", candidateId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasPhoto").value(false));
    }

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void filterRejectsCorruptedTruncatedPolyglotAndMaliciousUploads() throws Exception {
        long candidateId = createCandidate();

        // 1. Oversized upload -> 413 Payload Too Large.
        byte[] oversized = new byte[2049];
        System.arraycopy(VALID_PNG, 0, oversized, 0, VALID_PNG.length);
        putPhoto(candidateId, new MockMultipartFile("file", "big.png", "image/png", oversized))
                .andExpect(status().isPayloadTooLarge())
                .andExpect(jsonPath("$.code").value(413));

        // 2. Truncated / corrupted PNG (missing IEND trailer) -> 400.
        byte[] truncatedPng = Arrays.copyOf(VALID_PNG, VALID_PNG.length - 10);
        putPhoto(candidateId, new MockMultipartFile("file", "corrupt.png", "image/png", truncatedPng))
                .andExpect(status().isBadRequest());

        // 3. Truncated / corrupted JPEG (missing EOI FF D9) -> 400.
        byte[] truncatedJpeg = Arrays.copyOf(VALID_JPEG, VALID_JPEG.length - 5);
        putPhoto(candidateId, new MockMultipartFile("file", "corrupt.jpg", "image/jpeg", truncatedJpeg))
                .andExpect(status().isBadRequest());

        // 4. Polyglot PNG with appended script payload -> 400.
        byte[] trailer = "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8);
        byte[] polyglotPng = new byte[VALID_PNG.length + trailer.length];
        System.arraycopy(VALID_PNG, 0, polyglotPng, 0, VALID_PNG.length);
        System.arraycopy(trailer, 0, polyglotPng, VALID_PNG.length, trailer.length);
        putPhoto(candidateId, new MockMultipartFile("file", "polyglot.png", "image/png", polyglotPng))
                .andExpect(status().isBadRequest());

        // 5. PNG with corrupted trailing bytes (no script marker, still invalid trailer) -> 400.
        byte[] trailingBytes = Arrays.copyOf(VALID_PNG, VALID_PNG.length + 4);
        trailingBytes[trailingBytes.length - 1] = 0x42;
        putPhoto(candidateId, new MockMultipartFile("file", "trailing.png", "image/png", trailingBytes))
                .andExpect(status().isBadRequest());

        // 6. SVG disguised as PNG -> 400.
        byte[] svg = "<svg xmlns='http://www.w3.org/2000/svg'><script>alert(1)</script></svg>".getBytes(StandardCharsets.UTF_8);
        putPhoto(candidateId, new MockMultipartFile("file", "xss.png", "image/png", svg))
                .andExpect(status().isBadRequest());

        // 7. Double dangerous extension & path traversal -> 400.
        putPhoto(candidateId, new MockMultipartFile("file", "shell.php.png", "image/png", VALID_PNG))
                .andExpect(status().isBadRequest());
        putPhoto(candidateId, new MockMultipartFile("file", "../../evil.png", "image/png", VALID_PNG))
                .andExpect(status().isBadRequest());

        // 8. Content-Type mismatch (PNG bytes declared as image/jpeg) -> 400.
        putPhoto(candidateId, new MockMultipartFile("file", "avatar.png", "image/jpeg", VALID_PNG))
                .andExpect(status().isBadRequest());

        // 9. File extension mismatch (PNG bytes named .jpg) -> 400.
        putPhoto(candidateId, new MockMultipartFile("file", "avatar.jpg", "image/png", VALID_PNG))
                .andExpect(status().isBadRequest());

        // 10. Dimensions exceeding max-source-dimension (120x120 > 100x100) -> 400.
        byte[] tooWidePng = encodeImage("png", 120, 120);
        putPhoto(candidateId, new MockMultipartFile("file", "huge-dims.png", "image/png", tooWidePng))
                .andExpect(status().isBadRequest());

        // 11. Unexpected extra multipart part -> 400.
        MockMultipartFile extra = new MockMultipartFile("extra", "e.png", "image/png", VALID_PNG);
        mockMvc.perform(MockMvcRequestBuilders.multipart("/api/v1/candidates/{id}/photo", candidateId)
                        .file(new MockMultipartFile("file", "avatar.png", "image/png", VALID_PNG))
                        .file(extra)
                        .with(req -> { req.setMethod("PUT"); return req; }))
                .andExpect(status().isBadRequest());

        // 12. Corrupted WebP (invalid RIFF size) -> 400.
        byte[] badWebp = "RIFF\u0010\u0000\u0000\u0000WEBPVP8 ".getBytes(StandardCharsets.ISO_8859_1);
        putPhoto(candidateId, new MockMultipartFile("file", "bad.webp", "image/webp", badWebp))
                .andExpect(status().isBadRequest());

        // 13. Empty file -> 400.
        putPhoto(candidateId, new MockMultipartFile("file", "empty.png", "image/png", new byte[0]))
                .andExpect(status().isBadRequest());
    }

    @Test
    @WithMockUser(username = "interviewer", roles = "INTERVIEWER")
    void interviewerCannotUploadOrDeletePhoto() throws Exception {
        putPhoto(1L, new MockMultipartFile("file", "a.png", "image/png", VALID_PNG))
                .andExpect(status().isForbidden());

        mockMvc.perform(delete("/api/v1/candidates/1/photo"))
                .andExpect(status().isForbidden());
    }

    @Test
    void unauthenticatedUploadIsRejectedWith401BeforeParsing() throws Exception {
        putPhoto(1L, new MockMultipartFile("file", "a.png", "image/png", VALID_PNG))
                .andExpect(status().isUnauthorized());
    }

    private org.springframework.test.web.servlet.ResultActions putPhoto(long candidateId, MockMultipartFile file) throws Exception {
        return mockMvc.perform(MockMvcRequestBuilders.multipart("/api/v1/candidates/{id}/photo", candidateId)
                .file(file)
                .with(req -> { req.setMethod("PUT"); return req; }));
    }

    private long createCandidate() throws Exception {
        String email = "photo-" + UUID.randomUUID() + "@example.com";
        MvcResult created = mockMvc.perform(post("/api/v1/candidates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "firstName": "Kamal",
                                  "lastName": "Kumar",
                                  "email": "%s",
                                  "yearsExperience": 3.0,
                                  "skills": ["Java"]
                                }
                                """.formatted(email)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asLong();
    }

    private static byte[] encodeImage(String format, int width, int height) {
        try {
            BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            try {
                g.setColor(new Color(0, 58, 62));
                g.fillRect(0, 0, width, height);
            } finally {
                g.dispose();
            }
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            if (!ImageIO.write(img, format, baos)) {
                throw new IllegalStateException("No ImageIO writer for " + format);
            }
            return baos.toByteArray();
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to generate sample test image", ex);
        }
    }
}
