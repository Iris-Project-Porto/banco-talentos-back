package com.vilt.talentos.controller;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.vilt.talentos.dto.CreateResourceRequest;
import com.vilt.talentos.dto.CreateResourceResponse;
import com.vilt.talentos.entity.*;
import com.vilt.talentos.service.EmailService;
import com.vilt.talentos.service.TalentEvaluationService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:resource-profiles;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.H2Dialect",
        "spring.flyway.enabled=false",
        "spring.brevo.api-key=test",
        "spring.brevo.from-email=test@example.com",
        "spring.brevo.from-name=Test",
        "app.url=http://localhost:5173",
        "app.allowed-email-domain=vilt-group.com"
})
@AutoConfigureMockMvc
@Transactional
class ResourceProfileIntegrationTest {

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private PasswordEncoder passwordEncoder;
    @Autowired
    private JdbcTemplate jdbcTemplate;
    @Autowired
    private DataSource dataSource;

    // Keep HTTP, services, mapping and persistence real; prevent external e-mail and AI calls.
    @MockBean
    private EmailService emailService;
    @MockBean
    private TalentEvaluationService evaluationService;

    private User admin;
    private Group group;

    @BeforeEach
    void setUp() {
        group = persist(Group.builder().name("Integration group").build());
        admin = createUser(UserRole.ADMIN, DomainStatus.ACTIVE);
        when(evaluationService.evaluate(any())).thenReturn(
                new TalentEvaluationService.Evaluation(ExperienceLevel.PLENO, 50, "Test evaluation"));
    }

    @Test
    void shouldListResourceImmediatelyAndKeepItActiveAfterSubmissionAndEdits() throws Exception {
        var request = new CreateResourceRequest("Novo Recurso", "novo@vilt-group.com", group.getId());
        var result = mockMvc.perform(post("/api/v1/admin/resources")
                        .with(user(admin.getId().toString()).roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andReturn();
        var created = objectMapper.readValue(result.getResponse().getContentAsString(), CreateResourceResponse.class);
        Profile profile = reload(created.profileId());
        assertThat(profile.getStatus()).isEqualTo(DomainStatus.ACTIVE);
        assertThat(profile.getResourceStatus()).isEqualTo(ResourceStatus.AVAILABLE);
        assertThat(profile.getRegistrationStatus()).isEqualTo(RegistrationStatus.NOT_REQUIRED);
        assertThat(profile.getUser().getStatus()).isEqualTo(DomainStatus.ACTIVE);
        assertThat(profile.getUser().isMustChangePassword()).isTrue();

        var password = ArgumentCaptor.forClass(String.class);
        verify(emailService).sendResourceWelcomeEmail(eq(created.email()), eq(created.name()), eq(created.email()),
                password.capture(), eq("http://localhost:5173/login"));
        assertThat(passwordEncoder.matches(password.getValue(), profile.getUser().getPassword())).isTrue();
        assertListed(created.profileId());

        persist(Skill.builder().name("JAVA").build());
        submit(profile, "Desenvolvedor", DomainStatus.ACTIVE, true);
        assertListed(created.profileId());
        submit(profile, "Desenvolvedor Sênior", DomainStatus.ACTIVE, false);
        editAsResourceAndAdmin(profile, DomainStatus.ACTIVE);

        Profile updated = reload(created.profileId());
        assertThat(updated.getStatus()).isEqualTo(DomainStatus.ACTIVE);
        assertThat(updated.getResourceStatus()).isEqualTo(ResourceStatus.AVAILABLE);
        assertThat(updated.getJobTitle()).isEqualTo("Desenvolvedor Sênior");
        assertThat(updated.getAbout()).isEqualTo("Atualizado pelo recurso");
        assertThat(updated.getArea()).isEqualTo("Engineering");
        assertThat(updated.getSkills()).hasSize(1);
        assertThat(updated.getSkills()).singleElement()
                .extracting(profileSkill -> profileSkill.getSkill().getName()).isEqualTo("JAVA");
        assertListed(created.profileId());
        verifyNoMoreInteractions(emailService);
    }

    @Test
    void shouldNotDuplicateSkillsOrDeleteEquipmentsWhenResourceUpdatesProfile() throws Exception {
        Profile profile = createProfile(UserRole.RESOURCE, DomainStatus.ACTIVE, DomainStatus.ACTIVE,
                ResourceStatus.AVAILABLE);
        Skill skill = persist(Skill.builder().name("JAVA").type(SkillType.HARD).build());
        persist(ProfileSkill.builder().profile(profile).skill(skill).proficiencyLevel(6).build());
        for (int i = 1; i <= 3; i++) {
            persist(ResourceEquipment.builder().profile(profile).hostname("Notebook " + i).build());
        }
        entityManager.flush();
        entityManager.clear();

        mockMvc.perform(get("/api/v1/profile")
                        .with(user(profile.getUser().getId().toString()).roles("RESOURCE")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.skills", hasSize(1)))
                .andExpect(jsonPath("$.equipments", hasSize(3)));

        mockMvc.perform(get("/api/v1/admin/profiles/active")
                        .with(user(admin.getId().toString()).roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].skills", hasSize(1)))
                .andExpect(jsonPath("$.content[0].equipments", hasSize(3)));

        mockMvc.perform(patch("/api/v1/profile")
                        .with(user(profile.getUser().getId().toString()).roles("RESOURCE"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"about\":\"Atualizado\",\"skills\":[{\"name\":\"JAVA\",\"proficiencyLevel\":8}]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.skills", hasSize(1)))
                .andExpect(jsonPath("$.equipments", hasSize(3)));

        entityManager.flush();
        entityManager.clear();
        Profile updated = entityManager.find(Profile.class, profile.getId());
        assertThat(updated.getSkills()).singleElement()
                .satisfies(savedSkill -> assertThat(savedSkill.getProficiencyLevel()).isEqualTo(8));
        assertThat(updated.getEquipments()).hasSize(3);
    }

    @Test
    void shouldFilterAdminProfilesByResourceStatusAndSkillTogether() throws Exception {
        Profile pendingWithJava = createProfile(UserRole.RESOURCE, DomainStatus.ACTIVE, DomainStatus.ACTIVE,
                ResourceStatus.PENDING_REGISTRATION);
        Profile availableWithJava = createProfile(UserRole.RESOURCE, DomainStatus.ACTIVE, DomainStatus.ACTIVE,
                ResourceStatus.AVAILABLE);
        createProfile(UserRole.RESOURCE, DomainStatus.ACTIVE, DomainStatus.ACTIVE,
                ResourceStatus.PENDING_REGISTRATION);
        Skill java = persist(Skill.builder().name("JAVA").type(SkillType.HARD).build());
        persist(ProfileSkill.builder().profile(pendingWithJava).skill(java).proficiencyLevel(7).build());
        persist(ProfileSkill.builder().profile(availableWithJava).skill(java).proficiencyLevel(6).build());
        entityManager.flush();
        entityManager.clear();

        mockMvc.perform(get("/api/v1/admin/profiles")
                        .with(user(admin.getId().toString()).roles("ADMIN"))
                        .param("resourceStatus", "PENDING_REGISTRATION")
                        .param("skill", "JAVA"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content", hasSize(1)))
                .andExpect(jsonPath("$.content[0].id").value(pendingWithJava.getId().toString()))
                .andExpect(jsonPath("$.content[0].resourceStatus").value("PENDING_REGISTRATION"));
    }

    @Test
    void shouldCreateActiveProfileOnFirstSubmissionForResourceWithoutProfile() throws Exception {
        User resource = createUser(UserRole.RESOURCE, DomainStatus.ACTIVE);
        mockMvc.perform(post("/api/v1/profile")
                        .with(user(resource.getId().toString()).roles("RESOURCE"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"area\":\"IT\",\"jobTitle\":\"Developer\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.resourceStatus").value("AVAILABLE"));

        entityManager.flush();
        UUID profileId = entityManager.createQuery("select p.id from Profile p where p.user.id = :userId", UUID.class)
                .setParameter("userId", resource.getId()).getSingleResult();
        assertListed(profileId);
        verifyNoInteractions(emailService);
    }

    @Test
    void shouldMakePendingRegistrationAvailableWithRequiredAreaAndNoOptionalFieldsOrSkills() throws Exception {
        Profile profile = createProfile(UserRole.RESOURCE, DomainStatus.ACTIVE, DomainStatus.ACTIVE,
                ResourceStatus.PENDING_REGISTRATION);

        mockMvc.perform(post("/api/v1/profile")
                        .with(user(profile.getUser().getId().toString()).roles("RESOURCE"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"area\":\"IT\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resourceStatus").value("AVAILABLE"))
                .andExpect(jsonPath("$.skills", hasSize(0)));

        assertThat(reload(profile.getId()).getResourceStatus()).isEqualTo(ResourceStatus.AVAILABLE);
    }

    @Test
    void shouldKeepPendingRegistrationWhenRequiredAreaIsMissing() throws Exception {
        Profile profile = createProfile(UserRole.RESOURCE, DomainStatus.ACTIVE, DomainStatus.ACTIVE,
                ResourceStatus.PENDING_REGISTRATION);

        mockMvc.perform(post("/api/v1/profile")
                        .with(user(profile.getUser().getId().toString()).roles("RESOURCE"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest());

        assertThat(reload(profile.getId()).getResourceStatus()).isEqualTo(ResourceStatus.PENDING_REGISTRATION);
    }

    @Test
    void shouldMakePendingRegistrationAvailableWhenAreaIsSubmittedThroughProfileEdit() throws Exception {
        Profile profile = createProfile(UserRole.RESOURCE, DomainStatus.ACTIVE, DomainStatus.PENDING,
                ResourceStatus.PENDING_REGISTRATION);

        mockMvc.perform(patch("/api/v1/profile")
                        .with(user(profile.getUser().getId().toString()).roles("RESOURCE"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"area\":\"Engineering\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.resourceStatus").value("AVAILABLE"));

        Profile updated = reload(profile.getId());
        assertThat(updated.getArea()).isEqualTo("Engineering");
        assertThat(updated.getStatus()).isEqualTo(DomainStatus.ACTIVE);
        assertThat(updated.getResourceStatus()).isEqualTo(ResourceStatus.AVAILABLE);
    }

    @Test
    void shouldKeepPendingRegistrationWhenProfileEditOmitsArea() throws Exception {
        Profile profile = createProfile(UserRole.RESOURCE, DomainStatus.ACTIVE, DomainStatus.PENDING,
                ResourceStatus.PENDING_REGISTRATION);

        mockMvc.perform(patch("/api/v1/profile")
                        .with(user(profile.getUser().getId().toString()).roles("RESOURCE"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"about\":\"Atualizado\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.resourceStatus").value("PENDING_REGISTRATION"));

        Profile updated = reload(profile.getId());
        assertThat(updated.getStatus()).isEqualTo(DomainStatus.PENDING);
        assertThat(updated.getResourceStatus()).isEqualTo(ResourceStatus.PENDING_REGISTRATION);
    }

    @ParameterizedTest
    @CsvSource({"ACTIVE, ALLOCATED, ACTIVE", "INACTIVE, ALLOCATED, INACTIVE",
            "INACTIVE, AVAILABLE, INACTIVE", "PENDING, ALLOCATED, ACTIVE"})
    void shouldPreserveInactivationAllocationAndRegistrationOnEdits(
            DomainStatus initialStatus, ResourceStatus resourceStatus, DomainStatus expectedStatus) throws Exception {
        Profile profile = createProfile(UserRole.RESOURCE, DomainStatus.ACTIVE, initialStatus, resourceStatus);
        entityManager.flush();
        List<Map<String, Object>> allocationsBefore = jdbcTemplate.queryForList("SELECT * FROM job_posting_allocations");

        submit(profile, "Novo cargo", expectedStatus, false);
        editAsResourceAndAdmin(profile, expectedStatus);

        Profile updated = reload(profile.getId());
        assertThat(updated.getStatus()).isEqualTo(expectedStatus);
        assertThat(updated.getResourceStatus()).isEqualTo(resourceStatus);
        assertThat(updated.getRegistrationStatus()).isEqualTo(RegistrationStatus.TICKET_AWAITING_APPROVAL);
        assertThat(updated.getRegistrationNumber()).isEqualTo("MAT-123");
        assertThat(updated.getRegistrationNotes()).isEqualTo("Aguardar chamado");
        assertThat(updated.getRegistrationRequestedAt()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(jdbcTemplate.queryForList("SELECT * FROM job_posting_allocations")).isEqualTo(allocationsBefore);
        if (resourceStatus == ResourceStatus.ALLOCATED) {
            assertThat(updated.getAllocationProject().getId()).isEqualTo(profile.getAllocationProject().getId());
            assertThat(updated.getAllocationSquad().getId()).isEqualTo(profile.getAllocationSquad().getId());
            assertThat(updated.getAllocationStatus()).isEqualTo("Alocado Integral (100%)");
        }
        verifyNoInteractions(emailService);
    }

    @ParameterizedTest
    @CsvSource({"RESOURCE, INACTIVE", "RESOURCE, PENDING", "ADMIN, PENDING", "ADMIN, ACTIVE"})
    void shouldNotAutomaticallyActivatePendingProfilesOfOtherAccounts(UserRole role, DomainStatus accountStatus)
            throws Exception {
        Profile profile = createProfile(role, accountStatus, DomainStatus.PENDING, ResourceStatus.AVAILABLE);
        submit(profile, "Novo cargo", DomainStatus.PENDING, false);
        assertThat(reload(profile.getId()).getUser().getStatus()).isEqualTo(accountStatus);
        verifyNoInteractions(emailService);
    }

    @Test
    void migrationShouldOnlyActivateEligiblePendingProfilesAndPreserveAllOtherData() {
        Profile available = createProfile(UserRole.RESOURCE, DomainStatus.ACTIVE, DomainStatus.PENDING,
                ResourceStatus.AVAILABLE);
        Profile allocated = createProfile(UserRole.RESOURCE, DomainStatus.ACTIVE, DomainStatus.PENDING,
                ResourceStatus.ALLOCATED);
        createProfile(UserRole.RESOURCE, DomainStatus.ACTIVE, DomainStatus.INACTIVE, ResourceStatus.ALLOCATED);
        createProfile(UserRole.RESOURCE, DomainStatus.ACTIVE, DomainStatus.ACTIVE, ResourceStatus.AVAILABLE);
        createProfile(UserRole.RESOURCE, DomainStatus.INACTIVE, DomainStatus.PENDING, ResourceStatus.AVAILABLE);
        createProfile(UserRole.RESOURCE, DomainStatus.PENDING, DomainStatus.PENDING, ResourceStatus.AVAILABLE);
        createProfile(UserRole.ADMIN, DomainStatus.PENDING, DomainStatus.PENDING, ResourceStatus.AVAILABLE);
        createProfile(UserRole.ADMIN, DomainStatus.ACTIVE, DomainStatus.PENDING, ResourceStatus.AVAILABLE);
        Skill skill = persist(Skill.builder().name("JAVA").build());
        persist(ProfileSkill.builder().profile(allocated).skill(skill).proficiencyLevel(7).build());
        persist(ResourceEquipment.builder().profile(allocated).hostname("Notebook").build());
        entityManager.flush();

        Map<String, List<Map<String, Object>>> expected = databaseSnapshot();
        Set<UUID> activatedIds = Set.of(available.getId(), allocated.getId());
        expected.get("profiles").stream()
                .filter(row -> activatedIds.contains(row.get("id")))
                .forEach(row -> row.put("status", "ACTIVE"));

        var migration = new ResourceDatabasePopulator(
                new ClassPathResource("db/migration/V36__activate_pending_resource_profiles.sql"));
        migration.execute(dataSource);
        entityManager.clear();
        assertThat(databaseSnapshot()).isEqualTo(expected);

        // Reapplying must not change data or affect profiles already active/inactive.
        migration.execute(dataSource);
        assertThat(databaseSnapshot()).isEqualTo(expected);
        verifyNoInteractions(emailService);
    }

    @Test
    void shouldKeepAdministrativeAccountApprovalAndItsNotification() throws Exception {
        User pendingAdmin = createUser(UserRole.ADMIN, DomainStatus.PENDING);
        mockMvc.perform(get("/api/v1/admin/users/pending")
                        .with(user(admin.getId().toString()).roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", hasItem(pendingAdmin.getId().toString())));

        mockMvc.perform(post("/api/v1/admin/users/{id}/approve", pendingAdmin.getId())
                        .with(user(admin.getId().toString()).roles("ADMIN")))
                .andExpect(status().isOk());
        entityManager.flush();
        entityManager.clear();
        User approved = entityManager.find(User.class, pendingAdmin.getId());
        assertThat(approved.getStatus()).isEqualTo(DomainStatus.ACTIVE);
        assertThat(approved.getApprovedBy().getId()).isEqualTo(admin.getId());
        assertThat(approved.getApprovedAt()).isNotNull();
        verify(emailService).sendAdminApprovalConfirmedEmail(
                pendingAdmin.getEmail(), pendingAdmin.getName(), "http://localhost:5173");
        verifyNoMoreInteractions(emailService);
    }

    private void submit(Profile profile, String title, DomainStatus expectedStatus, boolean withSkills) throws Exception {
        Map<String, Object> request = new LinkedHashMap<>(Map.of("area", "IT", "jobTitle", title));
        if (withSkills) {
            request.put("skills", List.of(Map.of("name", "JAVA", "proficiencyLevel", 6)));
        }
        mockMvc.perform(post("/api/v1/profile")
                        .with(user(profile.getUser().getId().toString()).roles(profile.getUser().getRole().name()))
                        .contentType(MediaType.APPLICATION_JSON).content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(expectedStatus.name()));
    }

    private void editAsResourceAndAdmin(Profile profile, DomainStatus expectedStatus) throws Exception {
        mockMvc.perform(patch("/api/v1/profile")
                        .with(user(profile.getUser().getId().toString()).roles("RESOURCE"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"about\":\"Atualizado pelo recurso\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(expectedStatus.name()));
        mockMvc.perform(patch("/api/v1/admin/profiles/{id}", profile.getId())
                        .with(user(admin.getId().toString()).roles("ADMIN"))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"area\":\"Engineering\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value(expectedStatus.name()));
    }

    private void assertListed(UUID profileId) throws Exception {
        entityManager.flush();
        entityManager.clear();
        mockMvc.perform(get("/api/v1/admin/profiles/active")
                        .with(user(admin.getId().toString()).roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[*].id", hasItem(profileId.toString())));
    }

    private User createUser(UserRole role, DomainStatus status) {
        return persist(User.builder().name("Test " + role).email(UUID.randomUUID() + "@vilt-group.com")
                .password("test-password-hash").role(role).status(status).emailVerified(true).group(group).build());
    }

    private Profile createProfile(UserRole role, DomainStatus accountStatus, DomainStatus status,
                                  ResourceStatus resourceStatus) {
        Profile profile = persist(Profile.builder().user(createUser(role, accountStatus)).status(status)
                .resourceStatus(resourceStatus).area("IT").about("Dados existentes")
                .registrationStatus(RegistrationStatus.TICKET_AWAITING_APPROVAL).registrationNumber("MAT-123")
                .registrationRequestedAt(LocalDate.of(2026, 11, 1)).registrationNotes("Aguardar chamado").build());
        if (resourceStatus == ResourceStatus.ALLOCATED) {
            Project project = persist(Project.builder().name("Project " + profile.getId()).build());
            Squad squad = persist(Squad.builder().name("Squad " + profile.getId()).project(project).build());
            profile.setAllocationProject(project);
            profile.setAllocationSquad(squad);
            profile.setAllocationStatus("Alocado Integral (100%)");
            JobPosting posting = persist(JobPosting.builder().title("Developer").experienceLevel(ExperienceLevel.PLENO)
                    .recruiter("Recruiter").status(JobPostingStatus.FILLED).openingDate(Instant.now()).build());
            persist(JobPostingAllocation.builder().profile(profile).jobPosting(posting).project(project).squad(squad)
                    .startDate(LocalDate.of(2026, 11, 1)).role("Developer").build());
        }
        return profile;
    }

    private <T> T persist(T entity) {
        entityManager.persist(entity);
        return entity;
    }

    private Profile reload(UUID profileId) {
        entityManager.flush();
        entityManager.clear();
        return entityManager.find(Profile.class, profileId);
    }

    private Map<String, List<Map<String, Object>>> databaseSnapshot() {
        Map<String, List<Map<String, Object>>> snapshot = new LinkedHashMap<>();
        for (String table : List.of("profiles", "users", "profile_skills", "resource_equipments",
                "job_posting_allocations", "job_postings", "projects", "squads")) {
            snapshot.put(table, jdbcTemplate.queryForList("SELECT * FROM " + table + " ORDER BY id"));
        }
        return snapshot;
    }
}
