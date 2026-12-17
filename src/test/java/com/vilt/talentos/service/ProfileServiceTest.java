package com.vilt.talentos.service;

import com.vilt.talentos.dto.AdminUpdateRequest;
import com.vilt.talentos.dto.AdminUpdateRequestFixtures;
import com.vilt.talentos.dto.ProfileRequest;
import com.vilt.talentos.dto.ProfileSelfUpdateRequest;
import com.vilt.talentos.dto.SkillEntry;
import com.vilt.talentos.entity.AuditOperation;
import com.vilt.talentos.entity.DomainStatus;
import com.vilt.talentos.entity.ExperienceLevel;
import com.vilt.talentos.entity.Profile;
import com.vilt.talentos.entity.ProfileSkill;
import com.vilt.talentos.entity.Project;
import com.vilt.talentos.entity.RegistrationStatus;
import com.vilt.talentos.entity.ResourceStatus;
import com.vilt.talentos.entity.Skill;
import com.vilt.talentos.entity.SkillType;
import com.vilt.talentos.entity.Squad;
import com.vilt.talentos.entity.User;
import com.vilt.talentos.entity.UserRole;
import com.vilt.talentos.exception.BadRequestException;
import com.vilt.talentos.exception.ConflictException;
import com.vilt.talentos.mapper.ProfileMapper;
import com.vilt.talentos.repository.GroupRepository;
import com.vilt.talentos.repository.JobPostingAllocationRepository;
import com.vilt.talentos.repository.ProfileRepository;
import com.vilt.talentos.repository.ProjectRepository;
import com.vilt.talentos.repository.SkillRepository;
import com.vilt.talentos.repository.SquadRepository;
import com.vilt.talentos.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ProfileServiceTest {

    @Mock
    private ProfileRepository profileRepo;
    @Mock
    private UserRepository userRepo;
    @Mock
    private TalentEvaluationService evaluationService;
    @Mock
    private ProfileMapper profileMapper;
    @Mock
    private AuditLogService auditLogService;
    @Mock
    private SkillRepository skillRepo;
    @Mock
    private GroupRepository groupRepo;
    @Mock
    private ProjectRepository projectRepo;
    @Mock
    private SquadRepository squadRepo;
    @Mock
    private JobPostingAllocationRepository allocationRepo;

    @InjectMocks
    private ProfileService profileService;

    @Test
    void createOrUpdate_WhenResourceCompletesPendingProfile_ShouldBecomeAvailable() {
        UUID userId = UUID.randomUUID();
        UUID profileId = UUID.randomUUID();
        User user = User.builder()
                .id(userId)
                .email("test@vilt-group.com")
                .role(UserRole.RESOURCE)
                .status(DomainStatus.ACTIVE)
                .build();
        Profile profile = Profile.builder()
                .id(profileId)
                .user(user)
                .status(DomainStatus.ACTIVE)
                .resourceStatus(ResourceStatus.PENDING_REGISTRATION)
                .build();
        ProfileRequest req = new ProfileRequest(
                null, "Dev", "IT",
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null,
                null, null
        );

        when(userRepo.findById(userId)).thenReturn(Optional.of(user));
        when(profileRepo.findByUserId(userId)).thenReturn(Optional.of(profile));
        when(evaluationService.evaluate(any())).thenReturn(
                new TalentEvaluationService.Evaluation(ExperienceLevel.PLENO, 50, "Justification"));
        when(profileRepo.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        doAnswer(invocation -> null).when(profileMapper).updateEntity(any(), any());

        Profile result = profileService.createOrUpdate(userId, req);

        assertEquals(DomainStatus.ACTIVE, result.getStatus());
        assertEquals(ResourceStatus.AVAILABLE, result.getResourceStatus());
    }

    @Test
    void createOrUpdate_WhenProfileIsActive_ShouldRemainActive() {
        UUID userId = UUID.randomUUID();
        UUID profileId = UUID.randomUUID();
        User user = User.builder().id(userId).email("test@vilt-group.com").build();
        Profile profile = Profile.builder().id(profileId).user(user).area("Old area").status(DomainStatus.ACTIVE).build();
        ProfileRequest req = new ProfileRequest(
                null, "Dev", "IT",
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null,
                null, null
        );

        when(userRepo.findById(userId)).thenReturn(Optional.of(user));
        when(profileRepo.findByUserId(userId)).thenReturn(Optional.of(profile));
        when(evaluationService.evaluate(any())).thenReturn(new TalentEvaluationService.Evaluation(ExperienceLevel.PLENO, 50, "Justification"));
        when(profileRepo.save(any())).thenAnswer(invocation -> invocation.getArgument(0));
        doAnswer(invocation -> {
            ProfileRequest request = invocation.getArgument(0);
            Profile target = invocation.getArgument(1);
            target.setArea(request.area());
            target.setJobTitle(request.jobTitle());
            return null;
        }).when(profileMapper).updateEntity(any(), any());

        Profile result = profileService.createOrUpdate(userId, req);

        assertEquals(DomainStatus.ACTIVE, result.getStatus(), "Profile should remain active after update by resource");
        ArgumentCaptor<Object> oldValue = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> newValue = ArgumentCaptor.forClass(Object.class);
        verify(auditLogService).record(
                eq(AuditOperation.UPDATE), eq("PROFILE"), eq(profileId), eq(userId),
                oldValue.capture(), newValue.capture());
        assertEquals("Old area", ((Map<?, ?>) oldValue.getValue()).get("Área"));
        assertEquals(DomainStatus.ACTIVE, ((Map<?, ?>) oldValue.getValue()).get("Status"));
        assertEquals("IT", ((Map<?, ?>) newValue.getValue()).get("Área"));
        assertEquals(DomainStatus.ACTIVE, ((Map<?, ?>) newValue.getValue()).get("Status"));
    }

    @Test
    void createOrUpdate_WhenProfileDoesNotExist_ShouldAuditCreation() {
        UUID userId = UUID.randomUUID();
        UUID profileId = UUID.randomUUID();
        User user = User.builder().id(userId).email("test@vilt-group.com").build();
        ProfileRequest req = new ProfileRequest(
                null, "Dev", "IT",
                null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, null, null, null,
                null, "Sr"
        );

        when(userRepo.findById(userId)).thenReturn(Optional.of(user));
        when(profileRepo.findByUserId(userId)).thenReturn(Optional.empty());
        when(evaluationService.evaluate(any())).thenReturn(
                new TalentEvaluationService.Evaluation(ExperienceLevel.PLENO, 50, "Justification"));
        doAnswer(invocation -> {
            ProfileRequest request = invocation.getArgument(0);
            Profile target = invocation.getArgument(1);
            target.setArea(request.area());
            target.setJobTitle(request.jobTitle());
            return null;
        }).when(profileMapper).updateEntity(any(), any());
        when(profileRepo.save(any())).thenAnswer(invocation -> {
            Profile saved = invocation.getArgument(0);
            saved.setId(profileId);
            return saved;
        });

        Profile result = profileService.createOrUpdate(userId, req);

        assertEquals(profileId, result.getId());
        assertEquals(DomainStatus.ACTIVE, result.getStatus());
        assertEquals(ResourceStatus.AVAILABLE, result.getResourceStatus());
        ArgumentCaptor<Object> newValue = ArgumentCaptor.forClass(Object.class);
        verify(auditLogService).record(
                eq(AuditOperation.CREATE), eq("PROFILE"), eq(profileId), eq(userId),
                isNull(), newValue.capture());
        assertEquals("IT", ((Map<?, ?>) newValue.getValue()).get("Área"));
        assertEquals(ExperienceLevel.PLENO.name(), ((Map<?, ?>) newValue.getValue()).get("Nível"));
        assertEquals("Sr", result.getLevelOverride());
    }

    @Test
    void updateMyProfile_WhenFieldsChange_ShouldAuditOldAndNewValues() {
        UUID userId = UUID.randomUUID();
        UUID profileId = UUID.randomUUID();
        Profile profile = Profile.builder()
                .id(profileId)
                .user(User.builder().id(userId).build())
                .area("Old area")
                .phone("111")
                .skills(new java.util.LinkedHashSet<>())
                .build();
        ProfileSelfUpdateRequest req = new ProfileSelfUpdateRequest(
                null, null, "New area", null, null, null, null, null,
                null, "222", null, null, null, null, null, "Sr");

        when(profileRepo.findByUserId(userId)).thenReturn(Optional.of(profile));
        when(profileRepo.save(profile)).thenReturn(profile);

        profileService.updateMyProfile(userId, req);

        ArgumentCaptor<Object> oldValue = ArgumentCaptor.forClass(Object.class);
        ArgumentCaptor<Object> newValue = ArgumentCaptor.forClass(Object.class);
        verify(auditLogService).record(
                eq(AuditOperation.UPDATE), eq("PROFILE"), eq(profileId), eq(userId),
                oldValue.capture(), newValue.capture());
        assertEquals("Old area", ((Map<?, ?>) oldValue.getValue()).get("Área"));
        assertEquals("111", ((Map<?, ?>) oldValue.getValue()).get("Telefone"));
        assertEquals("New area", ((Map<?, ?>) newValue.getValue()).get("Área"));
        assertEquals("222", ((Map<?, ?>) newValue.getValue()).get("Telefone"));
        assertEquals("Sr", profile.getLevelOverride());
        assertEquals("Sr", ((Map<?, ?>) newValue.getValue()).get("Senioridade (override)"));
    }

    @Test
    void updateMyProfile_clearsLevelOverrideWhenBlank() {
        UUID userId = UUID.randomUUID();
        Profile profile = Profile.builder()
                .user(User.builder().id(userId).build())
                .levelOverride("Sr")
                .skills(new java.util.LinkedHashSet<>())
                .build();
        ProfileSelfUpdateRequest request = new ProfileSelfUpdateRequest(
                null, null, null, null, null, null, null, null,
                null, null, null, null, null, null, null, "");
        when(profileRepo.findByUserId(userId)).thenReturn(Optional.of(profile));
        when(profileRepo.save(profile)).thenReturn(profile);

        profileService.updateMyProfile(userId, request);

        assertNull(profile.getLevelOverride());
    }

    @Test
    void adminUpdate_rejectsHardSkillRequestedAsSoft() {
        UUID profileId = UUID.randomUUID();
        User user = User.builder().email("test@vilt-group.com").build();

        Skill skill = Skill.builder()
                .id(UUID.randomUUID())
                .name("ADAPTABILIDADE E FLEXIBILIDADE")
                .type(SkillType.HARD)
                .build();

        ProfileSkill ps = ProfileSkill.builder()
                .skill(skill)
                .proficiencyLevel(5)
                .build();

        Profile profile = Profile.builder()
                .id(profileId)
                .user(user)
                .status(DomainStatus.ACTIVE)
                .skills(new java.util.LinkedHashSet<>(java.util.List.of(ps)))
                .build();
        ps.setProfile(profile);

        AdminUpdateRequest req = AdminUpdateRequestFixtures.withStatusAndSkills(
                "ACTIVE", "SENIOR",
                java.util.List.of(new SkillEntry("TYPESCRIPT", 7)),
                java.util.List.of(new SkillEntry("ADAPTABILIDADE E FLEXIBILIDADE", 10))
        );

        when(profileRepo.findById(profileId)).thenReturn(Optional.of(profile));
        when(skillRepo.findByName("TYPESCRIPT")).thenReturn(Optional.of(
                Skill.builder().name("TYPESCRIPT").type(SkillType.HARD).build()));

        assertThrows(BadRequestException.class, () -> profileService.adminUpdate(profileId, req));

        assertEquals(SkillType.HARD, skill.getType());
        assertEquals(5, ps.getProficiencyLevel());
        verify(skillRepo, never()).save(any(Skill.class));
        verify(profileRepo, never()).save(any(Profile.class));
    }

    @Test
    void updateMyProfile_rejectsSkillThatDoesNotExistInCatalog() {
        UUID userId = UUID.randomUUID();
        Profile profile = Profile.builder()
                .user(User.builder().id(userId).build())
                .skills(new java.util.LinkedHashSet<>())
                .build();
        ProfileSelfUpdateRequest request = new ProfileSelfUpdateRequest(
                null, null, null, null, null, null, null, null,
                null, null, null, null, null,
                java.util.List.of(new SkillEntry("JAVA", 9)),
                null,
                null);
        when(profileRepo.findByUserId(userId)).thenReturn(Optional.of(profile));
        when(skillRepo.findByName("JAVA")).thenReturn(Optional.empty());

        BadRequestException exception = assertThrows(
                BadRequestException.class,
                () -> profileService.updateMyProfile(userId, request));

        assertTrue(exception.getMessage().contains("não existe no catálogo"));
        verify(skillRepo, never()).save(any(Skill.class));
        verify(profileRepo, never()).save(any(Profile.class));
    }

    @Test
    void adminUpdate_shouldNotChangeResourceStatusWhenRegistrationIsInProgress() {
        UUID profileId = UUID.randomUUID();
        Profile profile = Profile.builder()
                .id(profileId)
                .user(User.builder().email("test@vilt-group.com").build())
                .status(DomainStatus.ACTIVE)
                .registrationStatus(RegistrationStatus.NOT_REQUIRED)
                .resourceStatus(ResourceStatus.AVAILABLE)
                .skills(new java.util.LinkedHashSet<>())
                .build();

        AdminUpdateRequest req = AdminUpdateRequestFixtures.withRegistrationStatus("REQUESTED_VIA_TICKET");

        when(profileRepo.findById(profileId)).thenReturn(Optional.of(profile));
        when(profileRepo.save(any(Profile.class))).thenAnswer(inv -> inv.getArgument(0));

        Profile result = profileService.adminUpdate(profileId, req);

        assertEquals(RegistrationStatus.REQUESTED_VIA_TICKET, result.getRegistrationStatus());
        assertEquals(ResourceStatus.AVAILABLE, result.getResourceStatus());
    }

    @Test
    void deactivateProfile_shouldDeallocateAndSetInactiveWhenActive() {
        UUID profileId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Project project = Project.builder().id(UUID.randomUUID()).name("Projeto atual").build();
        Squad squad = Squad.builder().id(UUID.randomUUID()).name("Squad atual").project(project).build();
        Profile profile = Profile.builder()
                .id(profileId)
                .user(User.builder().id(userId).build())
                .status(DomainStatus.ACTIVE)
                .resourceStatus(ResourceStatus.ALLOCATED)
                .allocationProject(project)
                .allocationSquad(squad)
                .allocationStatus("Alocado Integral (100%)")
                .skills(new java.util.LinkedHashSet<>())
                .build();

        when(profileRepo.findById(profileId)).thenReturn(Optional.of(profile));
        when(profileRepo.save(any(Profile.class))).thenAnswer(inv -> inv.getArgument(0));

        Profile result = profileService.deactivateProfile(profileId);

        assertEquals(DomainStatus.INACTIVE, result.getStatus());
        assertEquals(ResourceStatus.AVAILABLE, result.getResourceStatus());
        assertNull(result.getAllocationProject());
        assertNull(result.getAllocationSquad());
        assertEquals("Disponível (Bench)", result.getAllocationStatus());
        verify(allocationRepo).deactivateByProfileId(profileId);
        verify(auditLogService).record(
                eq(AuditOperation.UPDATE),
                eq("PROFILE"),
                eq(profileId),
                eq(userId),
                anyMap(),
                anyMap());
    }

    @Test
    void deactivateProfile_shouldOnlySetInactiveWhenPending() {
        UUID profileId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        Profile profile = Profile.builder()
                .id(profileId)
                .user(User.builder().id(userId).build())
                .status(DomainStatus.PENDING)
                .resourceStatus(ResourceStatus.AVAILABLE)
                .skills(new java.util.LinkedHashSet<>())
                .build();

        when(profileRepo.findById(profileId)).thenReturn(Optional.of(profile));
        when(profileRepo.save(any(Profile.class))).thenAnswer(inv -> inv.getArgument(0));

        Profile result = profileService.deactivateProfile(profileId);

        assertEquals(DomainStatus.INACTIVE, result.getStatus());
        assertEquals(ResourceStatus.AVAILABLE, result.getResourceStatus());
        verifyNoInteractions(allocationRepo);
    }

    @Test
    void deactivateProfile_shouldRejectAlreadyInactiveProfile() {
        UUID profileId = UUID.randomUUID();
        Profile profile = Profile.builder()
                .id(profileId)
                .status(DomainStatus.INACTIVE)
                .skills(new java.util.LinkedHashSet<>())
                .build();

        when(profileRepo.findById(profileId)).thenReturn(Optional.of(profile));

        assertThrows(ConflictException.class, () -> profileService.deactivateProfile(profileId));

        verify(profileRepo, never()).save(any(Profile.class));
        verifyNoInteractions(allocationRepo, auditLogService);
    }

    @Test
    void adminUpdate_ca009_shouldNotChangeResourceStatusForAnyRegistrationStatus() {
        for (String status : java.util.List.of(
                "REQUESTED_VIA_TICKET",
                "TICKET_AWAITING_APPROVAL",
                "TICKET_AWAITING_SERVICE"
        )) {
            UUID profileId = UUID.randomUUID();
            Profile profile = Profile.builder()
                    .id(profileId)
                    .user(User.builder().email("test@vilt-group.com").build())
                    .status(DomainStatus.ACTIVE)
                    .registrationStatus(RegistrationStatus.NOT_REQUIRED)
                    .resourceStatus(ResourceStatus.AVAILABLE)
                    .skills(new java.util.LinkedHashSet<>())
                    .build();

            when(profileRepo.findById(profileId)).thenReturn(Optional.of(profile));
            when(profileRepo.save(any(Profile.class))).thenAnswer(inv -> inv.getArgument(0));

            Profile result = profileService.adminUpdate(
                    profileId,
                    AdminUpdateRequestFixtures.withRegistrationStatus(status)
            );

            assertEquals(ResourceStatus.AVAILABLE, result.getResourceStatus(),
                    "CA009: matrícula " + status + " não deve alterar o Status do Recurso");
        }
    }

    @Test
    void adminUpdate_ca010_shouldNotChangeResourceStatusWhenRegistrationIsReleased() {
        UUID profileId = UUID.randomUUID();
        Profile profile = Profile.builder()
                .id(profileId)
                .user(User.builder().email("test@vilt-group.com").build())
                .status(DomainStatus.ACTIVE)
                .registrationStatus(RegistrationStatus.REQUESTED_VIA_TICKET)
                .resourceStatus(ResourceStatus.AVAILABLE)
                .skills(new java.util.LinkedHashSet<>())
                .build();

        AdminUpdateRequest req = AdminUpdateRequestFixtures.withRegistrationStatus("RELEASED");

        when(profileRepo.findById(profileId)).thenReturn(Optional.of(profile));
        when(profileRepo.save(any(Profile.class))).thenAnswer(inv -> inv.getArgument(0));

        Profile result = profileService.adminUpdate(profileId, req);

        assertEquals(RegistrationStatus.RELEASED, result.getRegistrationStatus());
        assertEquals(ResourceStatus.AVAILABLE, result.getResourceStatus(),
                "CA010: matrícula Liberada não deve alterar o Status do Recurso");
    }

    @Test
    void adminUpdate_ca011_shouldNotChangeResourceStatusWhenRegistrationReturnsToNotRequired() {
        UUID profileId = UUID.randomUUID();
        Profile profile = Profile.builder()
                .id(profileId)
                .user(User.builder().email("test@vilt-group.com").build())
                .status(DomainStatus.ACTIVE)
                .registrationStatus(RegistrationStatus.RELEASED)
                .resourceStatus(ResourceStatus.ALLOCATED)
                .skills(new java.util.LinkedHashSet<>())
                .build();

        AdminUpdateRequest req = AdminUpdateRequestFixtures.withRegistrationStatus("NOT_REQUIRED");

        when(profileRepo.findById(profileId)).thenReturn(Optional.of(profile));
        when(profileRepo.save(any(Profile.class))).thenAnswer(inv -> inv.getArgument(0));

        Profile result = profileService.adminUpdate(profileId, req);

        assertEquals(RegistrationStatus.NOT_REQUIRED, result.getRegistrationStatus());
        assertEquals(ResourceStatus.ALLOCATED, result.getResourceStatus(),
                "CA011: matrícula Não Necessário não deve alterar o Status do Recurso");
    }

    @Test
    void adminUpdate_shouldPreserveProjectAndSquadWhenOmittedFromRequest() {
        UUID profileId = UUID.randomUUID();
        Project project = Project.builder().id(UUID.randomUUID()).name("Portal").build();
        Squad squad = Squad.builder().id(UUID.randomUUID()).name("Squad Alpha").project(project).build();
        Profile profile = Profile.builder()
                .id(profileId)
                .user(User.builder().email("test@vilt-group.com").build())
                .status(DomainStatus.ACTIVE)
                .registrationStatus(RegistrationStatus.RELEASED)
                .resourceStatus(ResourceStatus.ALLOCATED)
                .allocationProject(project)
                .allocationSquad(squad)
                .skills(new java.util.LinkedHashSet<>())
                .build();

        AdminUpdateRequest req = AdminUpdateRequest.builder()
                .costCenter("CC-123")
                .build();

        when(profileRepo.findById(profileId)).thenReturn(Optional.of(profile));
        when(profileRepo.save(any(Profile.class))).thenAnswer(inv -> inv.getArgument(0));

        Profile result = profileService.adminUpdate(profileId, req);

        assertEquals(project, result.getAllocationProject());
        assertEquals(squad, result.getAllocationSquad());
        assertEquals(RegistrationStatus.RELEASED, result.getRegistrationStatus());
        assertEquals(ResourceStatus.ALLOCATED, result.getResourceStatus());
        verify(allocationRepo, never()).deactivateByProfileId(any());
    }

    @Test
    void adminUpdate_shouldIgnoreAllocationProjectAndSquadChangesInRequest() {
        UUID profileId = UUID.randomUUID();
        Project currentProject = Project.builder().id(UUID.randomUUID()).name("Projeto Atual").build();
        Squad currentSquad = Squad.builder().id(UUID.randomUUID()).name("Squad Atual").project(currentProject).build();
        Profile profile = Profile.builder()
                .id(profileId)
                .user(User.builder().email("test@vilt-group.com").build())
                .status(DomainStatus.ACTIVE)
                .resourceStatus(ResourceStatus.ALLOCATED)
                .allocationProject(currentProject)
                .allocationSquad(currentSquad)
                .skills(new java.util.LinkedHashSet<>())
                .build();

        AdminUpdateRequest req = AdminUpdateRequest.builder()
                .allocationProjectId(UUID.randomUUID())
                .allocationSquadId(UUID.randomUUID())
                .projectManagerName("Gerente Forjado")
                .build();

        when(profileRepo.findById(profileId)).thenReturn(Optional.of(profile));
        when(profileRepo.save(any(Profile.class))).thenAnswer(inv -> inv.getArgument(0));

        Profile result = profileService.adminUpdate(profileId, req);

        assertEquals(currentProject, result.getAllocationProject());
        assertEquals(currentSquad, result.getAllocationSquad());
        verifyNoInteractions(projectRepo, squadRepo);
    }

    @Test
    void isValidPhotoUrl_shouldValidateAccurately() {
        assertFalse(profileService.isValidPhotoUrl(null));
        assertFalse(profileService.isValidPhotoUrl(""));
        assertFalse(profileService.isValidPhotoUrl("   "));
        assertFalse(profileService.isValidPhotoUrl("null"));
        assertFalse(profileService.isValidPhotoUrl("NULL"));
        assertFalse(profileService.isValidPhotoUrl("undefined"));
        assertFalse(profileService.isValidPhotoUrl("  undefined  "));
        assertTrue(profileService.isValidPhotoUrl("https://example.com/avatar.jpg"));
    }

    @Test
    void sanitizePhotoUrl_shouldReturnNullForInvalidUrls() {
        assertEquals(null, profileService.sanitizePhotoUrl(null));
        assertEquals(null, profileService.sanitizePhotoUrl(""));
        assertEquals(null, profileService.sanitizePhotoUrl("   "));
        assertEquals(null, profileService.sanitizePhotoUrl("null"));
        assertEquals(null, profileService.sanitizePhotoUrl("undefined"));
        assertEquals("https://example.com/photo.jpg", profileService.sanitizePhotoUrl("  https://example.com/photo.jpg  "));
    }

    @Test
    void getInitials_shouldReturnCorrectInitials() {
        assertEquals("", profileService.getInitials(null));
        assertEquals("", profileService.getInitials(""));
        assertEquals("", profileService.getInitials("   "));
        assertEquals("D", profileService.getInitials("Diogo"));
        assertEquals("DC", profileService.getInitials("Diogo Carrasco"));
        assertEquals("DB", profileService.getInitials("Diogo Bessa"));
        assertEquals("AS", profileService.getInitials("Aldilane Santos Silva"));
    }
}
