package com.example.candidates.config.cache;

import com.example.candidates.repository.department.CandidateDepartmentHistoryRepository;
import com.example.candidates.repository.candidate.CandidateRepository;
import com.example.candidates.repository.department.DepartmentRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies transaction-aware read caching and eviction without wrapping tests in
 * {@code @Transactional} so commit-phase cache updates match production behavior.
 * Uses a dedicated H2 database so committed test rows cannot affect other test classes.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:read_cache_test_db;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
        "app.cache.key-prefix=candidate-mgmt-read-cache-test:"
})
class RedisCacheIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CacheManager cacheManager;

    @MockitoSpyBean
    private CandidateRepository candidateRepository;

    @MockitoSpyBean
    private DepartmentRepository departmentRepository;

    @MockitoSpyBean
    private CandidateDepartmentHistoryRepository departmentHistoryRepository;

    @BeforeEach
    void setUp() {
        for (String name : cacheManager.getCacheNames()) {
            Cache cache = cacheManager.getCache(name);
            if (cache != null) {
                cache.clear();
            }
        }
        reset(candidateRepository, departmentRepository, departmentHistoryRepository);
    }

    @Test
    void sensitiveAndRoleRedactedReadsAreNotRegisteredAsCaches() {
        assertThat(cacheManager).isInstanceOf(RedisCacheManager.class);
        assertThat(cacheManager.getCacheNames())
                .containsExactlyInAnyOrder(
                        RedisCacheConfig.SKILLS_CACHE,
                        RedisCacheConfig.DEPARTMENTS_CACHE,
                        RedisCacheConfig.CANDIDATES_CACHE,
                        RedisCacheConfig.DEPARTMENT_HISTORY_CACHE
                );
        assertThat(cacheManager.getCache("whereabouts")).isNull();
        assertThat(cacheManager.getCache("compensation")).isNull();
    }

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void candidateGetIsCachedAndEvictedOnStatusUpdateAndArchive() throws Exception {
        long candidateId = createCandidate("ENG");
        reset(candidateRepository);

        // First read populates cache; second read serves from cache without querying DB.
        mockMvc.perform(get("/api/v1/candidates/{id}", candidateId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NEW"));
        mockMvc.perform(get("/api/v1/candidates/{id}", candidateId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("NEW"));
        verify(candidateRepository, times(1)).findWithSkillsById(candidateId);

        // Status update evicts cached candidate entry after commit.
        mockMvc.perform(patch("/api/v1/candidates/{id}/status", candidateId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "status": "INTERVIEW" }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INTERVIEW"));

        mockMvc.perform(get("/api/v1/candidates/{id}", candidateId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INTERVIEW"));

        // Archive evicts cache so subsequent active read returns 404.
        mockMvc.perform(delete("/api/v1/candidates/{id}", candidateId))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/v1/candidates/{id}", candidateId))
                .andExpect(status().isNotFound());

        // includeArchived=true bypasses active cache and returns archived record without polluting it.
        mockMvc.perform(get("/api/v1/candidates/{id}", candidateId).param("includeArchived", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.archived").value(true));
        mockMvc.perform(get("/api/v1/candidates/{id}", candidateId))
                .andExpect(status().isNotFound());
    }

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void departmentTransferEvictsBothCandidateAndDepartmentHistoryCaches() throws Exception {
        long candidateId = createCandidate("ENG");
        reset(candidateRepository, departmentHistoryRepository);

        // Warm both caches.
        mockMvc.perform(get("/api/v1/candidates/{id}", candidateId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentDepartment.code").value("ENG"));
        mockMvc.perform(get("/api/v1/candidates/{id}/department-history", candidateId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mockMvc.perform(get("/api/v1/candidates/{id}/department-history", candidateId))
                .andExpect(status().isOk());
        verify(candidateRepository, times(1)).findWithSkillsById(candidateId);
        verify(departmentHistoryRepository, times(1)).findByCandidateIdOrderByStartDateDescIdDesc(candidateId);

        // Transfer updates currentDepartment AND history -> both caches must evict.
        mockMvc.perform(post("/api/v1/candidates/{id}/department-transfers", candidateId)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "departmentCode": "PLATFORM",
                                  "roleTitle": "Platform Engineer",
                                  "notes": "Cache eviction verification"
                                }
                                """))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/candidates/{id}", candidateId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentDepartment.code").value("PLATFORM"));
        mockMvc.perform(get("/api/v1/candidates/{id}/department-history", candidateId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));
    }

    @Test
    @WithMockUser(username = "hr", roles = "HR")
    void departmentListIsCachedUntilNewDepartmentIsCreated() throws Exception {
        mockMvc.perform(get("/api/v1/departments")).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/departments")).andExpect(status().isOk());
        verify(departmentRepository, times(1)).findAllByOrderByNameAsc();

        String code = "C" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        mockMvc.perform(post("/api/v1/departments")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "code": "%s", "name": "Cache Test Dept %s" }
                                """.formatted(code, code)))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/departments")).andExpect(status().isOk());
        verify(departmentRepository, times(2)).findAllByOrderByNameAsc();
    }

    private long createCandidate(String departmentCode) throws Exception {
        String email = "cache-" + UUID.randomUUID() + "@example.com";
        MvcResult result = mockMvc.perform(post("/api/v1/candidates")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "firstName": "Cache",
                                  "lastName": "Tester",
                                  "email": "%s",
                                  "yearsExperience": 3.5,
                                  "currentDepartmentCode": "%s",
                                  "skills": ["Java"]
                                }
                                """.formatted(email, departmentCode)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asLong();
    }
}
