package com.vilt.talentos.controller;

import com.vilt.talentos.entity.ExperienceLevel;
import com.vilt.talentos.entity.JobPosting;
import com.vilt.talentos.entity.JobPostingSkill;
import com.vilt.talentos.entity.JobPostingStatus;
import com.vilt.talentos.entity.Skill;
import com.vilt.talentos.repository.JobPostingRepository;
import com.vilt.talentos.repository.SkillRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:job-posting-pagination;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.flyway.enabled=false",
        "spring.brevo.api-key=test",
        "spring.brevo.from-email=test@example.com",
        "spring.brevo.from-name=Test"
})
@AutoConfigureMockMvc
@Transactional
@WithMockUser(roles = "ADMIN")
class AdminJobPostingPaginationIntegrationTest {

    private static final int POSTINGS_PER_ENDPOINT = 25;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JobPostingRepository jobPostingRepository;

    @Autowired
    private SkillRepository skillRepository;

    @Autowired
    private EntityManager entityManager;

    @BeforeEach
    void seedPostingsAcrossPages() {
        List<Skill> skills = skillRepository.saveAll(List.of(
                Skill.builder().name("Java").build(),
                Skill.builder().name("Spring").build()));

        seedPostings("active", List.of(JobPostingStatus.OPEN, JobPostingStatus.SCREENING,
                JobPostingStatus.ALLOCATING), skills);
        seedPostings("inactive", List.of(JobPostingStatus.FILLED, JobPostingStatus.CLOSED,
                JobPostingStatus.CANCELLED), skills);

        // Exercise SQL and fetched associations instead of reading the fixture from the persistence context.
        entityManager.flush();
        entityManager.clear();
    }

    @ParameterizedTest
    @ValueSource(strings = {"active", "inactive"})
    void shouldUseDefaultPaginationAndReturnAccurateTotals(String endpoint) throws Exception {
        expectPage(list(endpoint), 0, 20, 20, POSTINGS_PER_ENDPOINT, 2)
                .andExpect(jsonPath("$.content[0].vacancyCode").value(code(endpoint, 0)))
                .andExpect(jsonPath("$.content[19].vacancyCode").value(code(endpoint, 19)))
                .andExpect(jsonPath("$.content[0].skills.length()").value(2));

        expectPage(list(endpoint).param("page", "1").param("size", "20"), 1, 20, 5,
                POSTINGS_PER_ENDPOINT, 2)
                .andExpect(jsonPath("$.content[0].vacancyCode").value(code(endpoint, 20)))
                .andExpect(jsonPath("$.content[4].vacancyCode").value(code(endpoint, 24)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"active", "inactive"})
    void shouldFindFirstPageTitleAfterVisitingSecondPageAndResettingPage(String endpoint) throws Exception {
        expectPage(list(endpoint).param("page", "1").param("size", "20"), 1, 20, 5,
                POSTINGS_PER_ENDPOINT, 2);

        expectPage(list(endpoint).param("title", "BACKEND 00").param("page", "0").param("size", "20"),
                0, 20, 1, 1, 1)
                .andExpect(jsonPath("$.content[0].vacancyCode").value(code(endpoint, 0)))
                .andExpect(jsonPath("$.content[0].title").value("Desenvolvedor Backend 00"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"active", "inactive"})
    void shouldFindTitleOutsideTheOriginalFirstPage(String endpoint) throws Exception {
        expectPage(list(endpoint), 0, 20, 20, POSTINGS_PER_ENDPOINT, 2);

        expectPage(list(endpoint).param("title", "BACKEND 24").param("page", "0").param("size", "20"),
                0, 20, 1, 1, 1)
                .andExpect(jsonPath("$.content[0].vacancyCode").value(code(endpoint, 24)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"active", "inactive"})
    void shouldFilterVacancyCodeAcrossPagesAndCombineItWithTitle(String endpoint) throws Exception {
        expectPage(list(endpoint).param("vacancyCode", code(endpoint, 24).toLowerCase(Locale.ROOT))
                        .param("page", "0").param("size", "20"), 0, 20, 1, 1, 1)
                .andExpect(jsonPath("$.content[0].vacancyCode").value(code(endpoint, 24)));

        expectPage(list(endpoint).param("vacancyCode", "-024").param("title", "backend")
                        .param("page", "0").param("size", "20"), 0, 20, 1, 1, 1)
                .andExpect(jsonPath("$.content[0].vacancyCode").value(code(endpoint, 24)));

        expectPage(list(endpoint).param("vacancyCode", "-024").param("title", "backend 00")
                .param("page", "0").param("size", "20"), 0, 20, 0, 0, 0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"active", "inactive"})
    void shouldCountFilteredPostingsAndApplyRequestedPageAndSize(String endpoint) throws Exception {
        // Ten matches: a full page forces the count query despite the fetch of two skills per posting.
        expectPage(list(endpoint).param("title", "BACKEND 0").param("page", "2").param("size", "3"),
                2, 3, 3, 10, 4)
                .andExpect(jsonPath("$.content[0].vacancyCode").value(code(endpoint, 6)))
                .andExpect(jsonPath("$.content[2].vacancyCode").value(code(endpoint, 8)));

        expectPage(list(endpoint).param("title", "BACKEND 0").param("page", "3").param("size", "3"),
                3, 3, 1, 10, 4)
                .andExpect(jsonPath("$.content[0].vacancyCode").value(code(endpoint, 9)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"active", "inactive"})
    void shouldReturnEmptyContentButKeepFilteredTotalsWhenPageIsNotReset(String endpoint) throws Exception {
        expectPage(list(endpoint).param("title", "BACKEND 00").param("page", "1").param("size", "20"),
                1, 20, 0, 1, 1);
    }

    private void seedPostings(String endpoint, List<JobPostingStatus> statuses, List<Skill> skills) {
        for (int index = 0; index < POSTINGS_PER_ENDPOINT; index++) {
            JobPosting posting = JobPosting.builder()
                    .vacancyCode(code(endpoint, index))
                    .title("Desenvolvedor Backend %02d".formatted(index))
                    .experienceLevel(ExperienceLevel.PLENO)
                    .recruiter("Recrutador")
                    .status(statuses.get(index % statuses.size()))
                    .active(endpoint.equals("active"))
                    .openingDate(Instant.parse("2026-01-01T00:00:00Z"))
                    .build();
            for (Skill skill : skills) {
                posting.getSkills().add(JobPostingSkill.builder().jobPosting(posting).skill(skill).build());
            }
            jobPostingRepository.save(posting);
        }
    }

    private MockHttpServletRequestBuilder list(String endpoint) {
        return get("/api/v1/admin/job-postings/{endpoint}", endpoint).param("sort", "vacancyCode,asc");
    }

    private ResultActions expectPage(MockHttpServletRequestBuilder request, int page, int size,
                                     int contentSize, int totalElements, int totalPages) throws Exception {
        return mockMvc.perform(request)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.number").value(page))
                .andExpect(jsonPath("$.size").value(size))
                .andExpect(jsonPath("$.content.length()").value(contentSize))
                .andExpect(jsonPath("$.totalElements").value(totalElements))
                .andExpect(jsonPath("$.totalPages").value(totalPages));
    }

    private String code(String endpoint, int index) {
        return "%s-%03d".formatted(endpoint.toUpperCase(Locale.ROOT), index);
    }
}
