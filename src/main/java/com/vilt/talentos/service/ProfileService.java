package com.vilt.talentos.service;

import com.vilt.talentos.dto.AdminUpdateRequest;
import com.vilt.talentos.dto.ProfileRequest;
import com.vilt.talentos.dto.ProfileSelfUpdateRequest;
import com.vilt.talentos.dto.SkillEntry;
import com.vilt.talentos.entity.*;
import com.vilt.talentos.exception.BadRequestException;
import com.vilt.talentos.exception.ConflictException;
import com.vilt.talentos.exception.ResourceNotFoundException;
import com.vilt.talentos.mapper.ProfileMapper;
import com.vilt.talentos.repository.*;
import jakarta.persistence.criteria.Join;
import jakarta.persistence.criteria.Predicate;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class ProfileService {

    private static final String FULLY_ALLOCATED_STATUS = "Alocado Integral (100%)";
    private static final String BENCH_STATUS = "Disponível (Bench)";

    private final ProfileRepository profileRepo;
    private final SkillRepository skillRepo;
    private final UserRepository userRepo;
    private final GroupRepository groupRepo;
    private final ProjectRepository projectRepo;
    private final SquadRepository squadRepo;
    private final TalentEvaluationService evaluationService;
    private final ProfileMapper profileMapper;
    private final AuditLogService auditLogService;
    private final JobPostingAllocationRepository allocationRepo;

    @Transactional
    public Profile createOrUpdate(UUID userId, ProfileRequest req) {
        log.info("Criando ou atualizando perfil para o usuário ID: {}", userId);

        var user = userRepo.findById(userId)
                .orElseThrow(() -> {
                    log.warn("Falha na submissão de perfil: Usuário ID: {} não encontrado.", userId);
                    return new ResourceNotFoundException("Usuário não encontrado.");
                });

        var evaluation = evaluationService.evaluate(req);

        var existingProfile = profileRepo.findByUserId(userId);
        boolean isNewProfile = existingProfile.isEmpty();
        var profile = existingProfile.orElseGet(() -> Profile.builder()
                .user(user).status(DomainStatus.PENDING).build());
        Map<String, Object> oldValue = isNewProfile ? null : profileAuditSnapshot(profile);
        List<Map<String, Object>> oldSkills = profileSkillSnapshots(profile);

        // Ativa apenas perfis pendentes de contas de recurso ativas; preserva inativações e alocações.
        if (profile.getStatus() == DomainStatus.PENDING
                && user.getRole() == UserRole.RESOURCE
                && user.getStatus() == DomainStatus.ACTIVE) {
            profile.setStatus(DomainStatus.ACTIVE);
        }
        if (user.getRole() == UserRole.RESOURCE
                && user.getStatus() == DomainStatus.ACTIVE
                && profile.getResourceStatus() == ResourceStatus.PENDING_REGISTRATION) {
            profile.setResourceStatus(ResourceStatus.AVAILABLE);
        }

        profileMapper.updateEntity(req, profile);
        if (req.photoUrl() != null)
            profile.setPhotoUrl(sanitizePhotoUrl(req.photoUrl()));
        if (req.levelOverride() != null)
            profile.setLevelOverride(blankToNull(req.levelOverride()));

        // Matrícula é preenchida apenas pelo admin
        profile.setLevel(evaluation.nivel().name());
        profile.setLevelScore(evaluation.score());
        profile.setLevelJustification(evaluation.justificativa());
        // Reconciliação de skills HARD (recursos só mexem em HARD)
        reconcileSkills(profile, req.skills(), null);

        Profile saved = profileRepo.save(profile);
        log.info("Perfil salvo. ID do Perfil: {}, status: {}", saved.getId(), saved.getStatus());

        Map<String, Object> newValue = profileAuditSnapshot(saved);
        recordProfileSkillChanges(oldSkills, profileSkillSnapshots(saved), saved.getUser().getId());
        if (isNewProfile) {
            auditLogService.record(AuditOperation.CREATE, "PROFILE", saved.getId(), saved.getUser().getId(), null,
                    newValue);
        } else if (!Objects.equals(oldValue, newValue)) {
            auditLogService.record(AuditOperation.UPDATE, "PROFILE", saved.getId(), saved.getUser().getId(), oldValue,
                    newValue);
        }

        return saved;
    }

    private Map<String, Object> profileAuditSnapshot(Profile profile) {
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("URL da foto", profile.getPhotoUrl());
        snapshot.put("Status do recurso", profile.getResourceStatus());
        snapshot.put("Cargo", profile.getJobTitle());
        snapshot.put("Contato", profile.getContact());
        snapshot.put("E-mail de contato", profile.getContactEmail());
        snapshot.put("Telefone", profile.getPhone());
        snapshot.put("Endereço", profile.getAddress());
        snapshot.put("CEP", profile.getPostalCode());
        snapshot.put("Cidade/Estado", profile.getCityState());
        snapshot.put("Área", profile.getArea());
        snapshot.put("Sobre mim", profile.getAbout());
        snapshot.put("Prontidão técnica", profile.getStackReadiness());
        snapshot.put("Status de alocação", profile.getAllocationStatus());
        snapshot.put("Nível de mentoria", profile.getMentorshipLevel());
        snapshot.put("Autonomia", profile.getAutonomy());
        snapshot.put("Trilha de carreira", profile.getCareerPath());
        snapshot.put("Quantidade de certificações", profile.getCertificationsCount());
        snapshot.put("Nível de acompanhamento", profile.getMonitoringLevel());
        snapshot.put("Nível", profile.getLevel());
        snapshot.put("Senioridade (override)", profile.getLevelOverride());
        snapshot.put("Pontuação do nível", profile.getLevelScore());
        snapshot.put("Justificativa do nível", profile.getLevelJustification());
        snapshot.put("Anos de experiência", profile.getExperienceYears());
        snapshot.put("Quantidade de projetos", profile.getProjectsCount());
        snapshot.put("Disponibilidade", profile.getAvailability());
        snapshot.put("Certificações", profile.getCertifications());
        snapshot.put("URL do LinkedIn", profile.getLinkedinUrl());
        snapshot.put("URL do GitHub", profile.getGithubUrl());
        snapshot.put("Papel em revisão de código", profile.getCodeReviewRole());
        snapshot.put("Status do recurso", profile.getResourceStatus());
        snapshot.put("Projeto alocado", profile.getAllocationProject() != null
                ? profile.getAllocationProject().getId()
                : null);
        snapshot.put("Squad alocada", profile.getAllocationSquad() != null
                ? profile.getAllocationSquad().getId()
                : null);
        snapshot.put("Status", profile.getStatus());
        snapshot.put("Skills", profile.getSkills().stream()
                .sorted(Comparator
                        .comparing((ProfileSkill skill) -> skill.getSkill().getName(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(ProfileSkill::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(skill -> {
                    Map<String, Object> skillSnapshot = new LinkedHashMap<>();
                    skillSnapshot.put("ID", skill.getId());
                    skillSnapshot.put("ID da skill", skill.getSkill().getId());
                    skillSnapshot.put("Skill", skill.getSkill().getName());
                    skillSnapshot.put("Tipo", skill.getSkill().getType());
                    skillSnapshot.put("Nível de proficiência", skill.getProficiencyLevel());
                    return skillSnapshot;
                })
                .toList());
        return snapshot;
    }

    @Transactional
    public Profile updateMyProfile(UUID userId, ProfileSelfUpdateRequest req) {
        log.info("Atualizando perfil do recurso autenticado. Usuário ID: {}", userId);

        Profile profile = profileRepo.findByUserId(userId)
                .orElseThrow(() -> {
                    log.warn("Atualização falhou: Perfil não encontrado para o usuário ID: {}", userId);
                    return new ResourceNotFoundException("Perfil não encontrado para o usuário");
                });
        Map<String, Object> oldValue = profileAuditSnapshot(profile);
        List<Map<String, Object>> oldSkills = profileSkillSnapshots(profile);

        if (req.photoUrl() != null)
            profile.setPhotoUrl(sanitizePhotoUrl(req.photoUrl()));
        if (req.jobTitle() != null)
            profile.setJobTitle(blankToNull(req.jobTitle()));
        if (req.area() != null)
            profile.setArea(blankToNull(req.area()));
        if (req.about() != null)
            profile.setAbout(blankToNull(req.about()));
        if (req.experienceYears() != null)
            profile.setExperienceYears(req.experienceYears());
        if (req.linkedinUrl() != null)
            profile.setLinkedinUrl(blankToNull(req.linkedinUrl()));
        if (req.githubUrl() != null)
            profile.setGithubUrl(blankToNull(req.githubUrl()));
        if (req.contact() != null)
            profile.setContact(blankToNull(req.contact()));
        if (req.contactEmail() != null)
            profile.setContactEmail(blankToNull(req.contactEmail()));
        if (req.phone() != null)
            profile.setPhone(blankToNull(req.phone()));
        if (req.address() != null)
            profile.setAddress(blankToNull(req.address()));
        if (req.postalCode() != null)
            profile.setPostalCode(normalizePostalCode(req.postalCode()));
        if (req.cityState() != null)
            profile.setCityState(blankToNull(req.cityState()));
        if (req.levelOverride() != null)
            profile.setLevelOverride(blankToNull(req.levelOverride()));

        if (req.skills() != null) {
            reconcileSkills(profile, req.skills(), null);
        }

        if (profile.getUser().getRole() == UserRole.RESOURCE
                && profile.getUser().getStatus() == DomainStatus.ACTIVE
                && req.area() != null
                && !req.area().isBlank()) {
            if (profile.getStatus() == DomainStatus.PENDING) {
                profile.setStatus(DomainStatus.ACTIVE);
            }
            if (profile.getResourceStatus() == ResourceStatus.PENDING_REGISTRATION) {
                profile.setResourceStatus(ResourceStatus.AVAILABLE);
            }
        }

        Profile saved = profileRepo.save(profile);
        Map<String, Object> newValue = profileAuditSnapshot(saved);
        recordProfileSkillChanges(oldSkills, profileSkillSnapshots(saved), saved.getUser().getId());
        if (!Objects.equals(oldValue, newValue)) {
            auditLogService.record(AuditOperation.UPDATE, "PROFILE", saved.getId(), saved.getUser().getId(), oldValue,
                    newValue);
        }
        log.info("Perfil ID: {} atualizado pelo recurso com sucesso.", saved.getId());
        return saved;
    }

    public boolean isValidPhotoUrl(String photoUrl) {
        if (photoUrl == null) {
            return false;
        }
        String trimmed = photoUrl.trim();
        return !trimmed.isEmpty()
                && !trimmed.equalsIgnoreCase("null")
                && !trimmed.equalsIgnoreCase("undefined");
    }

    public String sanitizePhotoUrl(String photoUrl) {
        return isValidPhotoUrl(photoUrl) ? photoUrl.trim() : null;
    }

    private String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private String normalizePostalCode(String postalCode) {
        if (postalCode == null || postalCode.isBlank())
            return null;
        String digits = postalCode.replaceAll("\\D", "");
        if (digits.length() == 8) {
            return digits.substring(0, 5) + "-" + digits.substring(5);
        }
        return digits.isBlank() ? null : digits;
    }

    public Profile getByUserId(UUID userId) {
        Profile profile = profileRepo.findByUserId(userId)
                .orElseThrow(() -> {
                    log.warn("Busca falhou: Perfil não encontrado para o usuário ID: {}", userId);
                    return new ResourceNotFoundException("Perfil não encontrado para o usuário");
                });

        return profile;
    }

    public Profile getById(UUID id) {
        return profileRepo.findById(id)
                .orElseThrow(() -> {
                    log.warn("Busca falhou: Perfil não encontrado para o ID: {}", id);
                    return new ResourceNotFoundException("Perfil não encontrado para o ID: " + id);
                });
    }

    public Page<Profile> getByStatus(DomainStatus status, Pageable pageable) {
        Page<Profile> page = profileRepo.findByStatus(status, pageable);

        if (page.isEmpty()) {
            log.warn("Busca por perfis com status '{}' retornou vazia.", status);
            throw new ResourceNotFoundException("No profiles found with status: " + status);
        }

        return page;
    }

    public Page<Profile> getAll(Pageable pageable) {
        Page<Profile> page = profileRepo.findAll(pageable);

        if (page.isEmpty()) {
            log.warn("Busca geral por perfis retornou vazia.");
            throw new ResourceNotFoundException("No profiles found");
        }

        return page;
    }

    public Page<Profile> getAllWithFilters(DomainStatus status, ResourceStatus resourceStatus,
                                           String skillName, Pageable pageable) {
        return profileRepo.findAll((root, query, cb) -> {

            List<Predicate> predicates = new ArrayList<>();

            if (status != null) {
                predicates.add(cb.equal(root.get("status"), status));
            }

            if (resourceStatus != null) {
                predicates.add(cb.equal(root.get("resourceStatus"), resourceStatus));
            }

            if (skillName != null && !skillName.isBlank()) {
                Join<Profile, ProfileSkill> ps = root.join("skills");
                predicates.add(cb.equal(cb.upper(ps.get("skill").get("name")), skillName.trim().toUpperCase()));

                if (query.getResultType() != Long.class && pageable.getSort().isUnsorted()) {
                    query.orderBy(
                            cb.asc(cb.selectCase()
                                    .when(cb.equal(root.get("allocationStatus"), "Disponível (Bench)"), 1)
                                    .when(cb.equal(root.get("allocationStatus"), "Alocado Parcial"), 2)
                                    .when(cb.equal(root.get("allocationStatus"), "Em Transição (saindo de projeto)"), 3)
                                    .when(cb.equal(root.get("allocationStatus"), "Alocado Integral (100%)"), 4)
                                    .otherwise(5)),
                            cb.desc(ps.get("proficiencyLevel")));
                }
            } else if (query.getResultType() != Long.class && pageable.getSort().isUnsorted()) {
                query.orderBy(
                        cb.asc(cb.selectCase()
                                .when(cb.equal(root.get("allocationStatus"), "Disponível (Bench)"), 1)
                                .when(cb.equal(root.get("allocationStatus"), "Alocado Parcial"), 2)
                                .when(cb.equal(root.get("allocationStatus"), "Em Transição (saindo de projeto)"), 3)
                                .when(cb.equal(root.get("allocationStatus"), "Alocado Integral (100%)"), 4)
                                .otherwise(5)));
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        }, pageable);
    }

    @Transactional
    public Profile adminUpdate(UUID profileId, AdminUpdateRequest req) {
        log.info("Iniciando atualização administrativa para o perfil ID: {}", profileId);

        var profile = profileRepo.findById(profileId)
                .orElseThrow(() -> {
                    log.warn("Falha na atualização do perfil: Perfil ID: {} não encontrado.", profileId);
                    return new ResourceNotFoundException("Perfil não encontrado");
                });
        Map<String, Object> oldValue = profileAuditSnapshot(profile);
        List<Map<String, Object>> oldSkills = profileSkillSnapshots(profile);
        boolean wasAllocatedToProject = profile.getAllocationProject() != null;
        boolean wasAllocatedToSquad = profile.getAllocationSquad() != null;

        if (req.status() != null) {
            try {
                profile.setStatus(DomainStatus.valueOf(req.status()));
            } catch (IllegalArgumentException e) {
                log.warn(
                        "Tentativa inválida de alterar perfil ID: {} para o status desconhecido: '{}'. Status ignorado.",
                        profileId, req.status());
            }
        }

        profileMapper.updateEntityFromAdmin(req, profile);

        if (req.registrationStatus() != null) {
            try {
                profile.setRegistrationStatus(RegistrationStatus.valueOf(req.registrationStatus()));
            } catch (IllegalArgumentException e) {
                log.warn(
                        "Tentativa inválida de alterar perfil ID: {} para o status de registro desconhecido: '{}'. Status de registro ignorado.",
                        profileId, req.registrationStatus());
            }
        }

        if (profile.getRegistrationStatus() == RegistrationStatus.NOT_REQUIRED) {
            profile.setRegistrationNumber(null);
            profile.setRegistrationRequestedAt(null);
            profile.setRegistrationNotes(null);
        } else {
            if (req.registrationNumber() != null) {
                String number = req.registrationNumber().trim();
                profile.setRegistrationNumber(number.isEmpty() ? null : number);
            }
            if (req.registrationRequestedAt() != null) {
                profile.setRegistrationRequestedAt(req.registrationRequestedAt());
            }
            if (req.registrationNotes() != null) {
                String notes = req.registrationNotes().trim();
                profile.setRegistrationNotes(notes.isEmpty() ? null : notes);
            }
        }

        if (req.technicalProposalStatus() != null && !req.technicalProposalStatus().isBlank()) {
            try {
                profile.setTechnicalProposalStatus(TechnicalProposalStatus.valueOf(req.technicalProposalStatus()));
            } catch (IllegalArgumentException e) {
                log.warn("Status de proposta técnica inválido '{}' para o perfil {}. Valor ignorado.",
                        req.technicalProposalStatus(), profileId);
            }
        } else if (req.technicalProposalStatus() != null) {
            profile.setTechnicalProposalStatus(null);
        }

        applyResourceStatusAutomation(
                profile,
                wasAllocatedToProject,
                wasAllocatedToSquad);

        if (req.groupId() != null) {
            UUID oldGroupId = profile.getUser().getGroup() == null
                    ? null
                    : profile.getUser().getGroup().getId();
            var group = groupRepo.findById(req.groupId())
                    .orElseThrow(() -> {
                        log.warn("Tentativa de associar grupo ao perfil ID: {} falhou: Grupo não encontrado.",
                                profileId);
                        return new BadRequestException("Group not found");
                    });
            profile.getUser().setGroup(group);
            userRepo.save(profile.getUser());

            if (!Objects.equals(oldGroupId, group.getId())) {
                Map<String, Object> oldGroupValue = new LinkedHashMap<>();
                oldGroupValue.put("Grupo", oldGroupId);
                auditLogService.recordUserChange(
                        AuditOperation.UPDATE,
                        profile.getUser().getId(),
                        oldGroupValue,
                        Map.of("Grupo", group.getId()));
            }
        }

        // Reconciliação de skills HARD e SOFT
        if (req.skills() != null || req.softSkills() != null) {
            reconcileSkills(profile, req.skills(), req.softSkills());
        }

        Profile saved = profileRepo.save(profile);
        Map<String, Object> newValue = profileAuditSnapshot(saved);
        recordProfileSkillChanges(oldSkills, profileSkillSnapshots(saved), saved.getUser().getId());
        if (!Objects.equals(oldValue, newValue)) {
            auditLogService.record(AuditOperation.UPDATE, "PROFILE", saved.getId(), saved.getUser().getId(), oldValue,
                    newValue);
        }
        log.info("Perfil ID: {} atualizado administrativamente com sucesso.", profileId);

        return saved;
    }

    @Transactional
    public Profile deactivateProfile(UUID profileId) {
        Profile profile = getById(profileId);
        if (profile.getStatus() != DomainStatus.PENDING && profile.getStatus() != DomainStatus.ACTIVE) {
            throw new ConflictException("Somente perfis pendentes ou ativos podem ser inativados.");
        }

        Map<String, Object> oldValue = profileAuditSnapshot(profile);
        if (profile.getStatus() == DomainStatus.ACTIVE) {
            allocationRepo.deactivateByProfileId(profileId);
            profile.setAllocationProject(null);
            profile.setAllocationSquad(null);
            resetAllocationStatusLabel(profile);
            profile.setResourceStatus(ResourceStatus.AVAILABLE);
        }

        profile.setStatus(DomainStatus.INACTIVE);
        Profile saved = profileRepo.save(profile);
        Map<String, Object> newValue = profileAuditSnapshot(saved);
        auditLogService.record(
                AuditOperation.UPDATE,
                "PROFILE",
                saved.getId(),
                saved.getUser().getId(),
                oldValue,
                newValue);
        log.info("Perfil {} inativado com sucesso.", profileId);
        return saved;
    }

    private void applyResourceStatusAutomation(
            Profile profile,
            boolean wasAllocatedToProject,
            boolean wasAllocatedToSquad) {
        boolean deallocated = wasAllocatedToProject && profile.getAllocationProject() == null;
        if (deallocated) {
            allocationRepo.deactivateByProfileId(profile.getId());
            resetAllocationStatusLabel(profile);
            profile.setResourceStatus(
                    profile.getAllocationSquad() != null ? ResourceStatus.ALLOCATED : ResourceStatus.AVAILABLE);
            log.info("Perfil {}: desalocado — status do recurso atualizado independentemente da matrícula.",
                    profile.getId());
            return;
        }

        if (profile.getAllocationSquad() != null) {
            profile.setResourceStatus(ResourceStatus.ALLOCATED);
            return;
        }

        if (wasAllocatedToSquad && profile.getAllocationSquad() == null) {
            boolean hasActiveAllocation = allocationRepo.existsByProfileIdAndActiveTrue(profile.getId());
            if (!hasActiveAllocation) {
                resetAllocationStatusLabel(profile);
            }
            profile.setResourceStatus(hasActiveAllocation ? ResourceStatus.ALLOCATED : ResourceStatus.AVAILABLE);
            return;
        }
    }

    private void resetAllocationStatusLabel(Profile profile) {
        if (FULLY_ALLOCATED_STATUS.equalsIgnoreCase(profile.getAllocationStatus())) {
            profile.setAllocationStatus(BENCH_STATUS);
        }
    }

    private void reconcileSkills(Profile profile, List<SkillEntry> hardEntries, List<SkillEntry> softEntries) {
        // Build maps of request skills if they are provided
        Map<String, SkillEntry> requestedHard = null;
        if (hardEntries != null) {
            requestedHard = hardEntries.stream()
                    .filter(s -> s.name() != null && !s.name().isBlank())
                    .collect(Collectors.toMap(
                            s -> s.name().trim().toUpperCase(),
                            s -> s,
                            (existing, replacement) -> existing));
        }

        Map<String, SkillEntry> requestedSoft = null;
        if (softEntries != null) {
            requestedSoft = softEntries.stream()
                    .filter(s -> s.name() != null && !s.name().isBlank())
                    .collect(Collectors.toMap(
                            s -> s.name().trim().toUpperCase(),
                            s -> s,
                            (existing, replacement) -> existing));
        }

        validateSkillTypes(profile, requestedHard, requestedSoft);

        // 1. Process existing profile skills and update in place or remove
        List<ProfileSkill> toRemove = new ArrayList<>();
        for (ProfileSkill ps : profile.getSkills()) {
            String name = ps.getSkill().getName().trim().toUpperCase();
            SkillType currentType = ps.getSkill().getType();

            if (currentType == SkillType.HARD) {
                if (requestedHard != null) {
                    if (requestedHard.containsKey(name)) {
                        // Keep and update
                        SkillEntry entry = requestedHard.remove(name);
                        ps.setProficiencyLevel(entry.proficiencyLevel());
                    } else {
                        // Removed from HARD (and not added to SOFT)
                        toRemove.add(ps);
                    }
                } else {
                    // We are not reconciling HARD skills, so do not touch them
                }
            } else if (currentType == SkillType.SOFT) {
                if (requestedSoft != null) {
                    if (requestedSoft.containsKey(name)) {
                        // Keep and update
                        SkillEntry entry = requestedSoft.remove(name);
                        ps.setProficiencyLevel(entry.proficiencyLevel());
                    } else {
                        // Removed from SOFT (and not added to HARD)
                        toRemove.add(ps);
                    }
                } else {
                    // We are not reconciling SOFT skills, so do not touch them
                }
            }
        }

        // Remove marked skills
        profile.getSkills().removeAll(toRemove);

        // 2. Add remaining new HARD skills
        if (requestedHard != null) {
            for (var entry : requestedHard.values()) {
                String name = entry.name().trim().toUpperCase();
                Integer level = entry.proficiencyLevel();

                var skill = skillRepo.findByName(name)
                        .orElseThrow(() -> skillNotFound(entry.name()));

                if (skill.getType() != SkillType.HARD) {
                    throw skillTypeMismatch(entry.name(), skill.getType(), SkillType.HARD);
                }

                profile.getSkills().add(ProfileSkill.builder()
                        .profile(profile)
                        .skill(skill)
                        .proficiencyLevel(level)
                        .build());
            }
        }

        // 3. Add remaining new SOFT skills
        if (requestedSoft != null) {
            for (var entry : requestedSoft.values()) {
                String name = entry.name().trim().toUpperCase();
                Integer level = entry.proficiencyLevel();

                var skill = skillRepo.findByName(name)
                        .orElseThrow(() -> skillNotFound(entry.name()));

                if (skill.getType() != SkillType.SOFT) {
                    throw skillTypeMismatch(entry.name(), skill.getType(), SkillType.SOFT);
                }

                profile.getSkills().add(ProfileSkill.builder()
                        .profile(profile)
                        .skill(skill)
                        .proficiencyLevel(level)
                        .build());
            }
        }
    }

    private void validateSkillTypes(
            Profile profile,
            Map<String, SkillEntry> requestedHard,
            Map<String, SkillEntry> requestedSoft) {
        if (requestedHard != null && requestedSoft != null) {
            for (String name : requestedHard.keySet()) {
                if (requestedSoft.containsKey(name)) {
                    throw new BadRequestException(
                            "A skill '" + name + "' não pode ser enviada como HARD e SOFT na mesma atualização.");
                }
            }
        }

        Map<String, SkillType> profileSkillTypes = profile.getSkills().stream()
                .collect(Collectors.toMap(
                        skill -> skill.getSkill().getName().trim().toUpperCase(),
                        skill -> skill.getSkill().getType(),
                        (existing, replacement) -> existing));

        validateSkillTypes(requestedHard, SkillType.HARD, profileSkillTypes);
        validateSkillTypes(requestedSoft, SkillType.SOFT, profileSkillTypes);
    }

    private void validateSkillTypes(
            Map<String, SkillEntry> requestedSkills,
            SkillType expectedType,
            Map<String, SkillType> profileSkillTypes) {
        if (requestedSkills == null) {
            return;
        }

        for (Map.Entry<String, SkillEntry> requested : requestedSkills.entrySet()) {
            SkillType existingType = profileSkillTypes.get(requested.getKey());
            if (existingType == null) {
                existingType = skillRepo.findByName(requested.getKey())
                        .map(Skill::getType)
                        .orElseThrow(() -> skillNotFound(requested.getValue().name()));
            }
            if (existingType != null && existingType != expectedType) {
                throw skillTypeMismatch(requested.getValue().name(), existingType, expectedType);
            }
        }
    }

    private BadRequestException skillNotFound(String skillName) {
        return new BadRequestException(
                "A skill '" + skillName + "' não existe no catálogo. Cadastre-a antes de adicioná-la ao perfil.");
    }

    private BadRequestException skillTypeMismatch(String skillName, SkillType actualType, SkillType expectedType) {
        return new BadRequestException(
                "A skill '" + skillName + "' está cadastrada como " + actualType
                        + " e não pode ser salva como " + expectedType + ".");
    }

    private List<Map<String, Object>> profileSkillSnapshots(Profile profile) {
        return profile.getSkills().stream()
                .sorted(Comparator
                        .comparing((ProfileSkill skill) -> skill.getSkill().getName(), String.CASE_INSENSITIVE_ORDER)
                        .thenComparing(ProfileSkill::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .map(skill -> {
                    Map<String, Object> snapshot = new LinkedHashMap<>();
                    snapshot.put("ID", skill.getId());
                    snapshot.put("ID da skill", skill.getSkill().getId());
                    snapshot.put("Skill", skill.getSkill().getName());
                    snapshot.put("Tipo", skill.getSkill().getType());
                    snapshot.put("Nível de proficiência", skill.getProficiencyLevel());
                    return snapshot;
                })
                .toList();
    }

    private void recordProfileSkillChanges(
            List<Map<String, Object>> oldSkills,
            List<Map<String, Object>> newSkills,
            UUID userAffectedId) {
        Map<UUID, Map<String, Object>> oldBySkill = oldSkills.stream()
                .collect(Collectors.toMap(
                        skill -> (UUID) skill.get("ID da skill"),
                        skill -> skill,
                        (existing, replacement) -> replacement,
                        LinkedHashMap::new));
        Map<UUID, Map<String, Object>> newBySkill = newSkills.stream()
                .collect(Collectors.toMap(
                        skill -> (UUID) skill.get("ID da skill"),
                        skill -> skill,
                        (existing, replacement) -> replacement,
                        LinkedHashMap::new));

        for (Map.Entry<UUID, Map<String, Object>> entry : newBySkill.entrySet()) {
            Map<String, Object> oldSkill = oldBySkill.get(entry.getKey());
            Map<String, Object> newSkill = entry.getValue();
            if (oldSkill == null) {
                auditLogService.record(AuditOperation.CREATE, "PROFILE_SKILL",
                        (UUID) newSkill.get("ID"), userAffectedId, null, newSkill);
            } else if (!Objects.equals(oldSkill, newSkill)) {
                auditLogService.record(AuditOperation.UPDATE, "PROFILE_SKILL",
                        (UUID) newSkill.get("ID"), userAffectedId, oldSkill, newSkill);
            }
        }

        for (Map.Entry<UUID, Map<String, Object>> entry : oldBySkill.entrySet()) {
            if (!newBySkill.containsKey(entry.getKey())) {
                auditLogService.record(AuditOperation.DELETE, "PROFILE_SKILL",
                        (UUID) entry.getValue().get("ID"), userAffectedId, entry.getValue(), null);
            }
        }
    }

    public String getInitials(String fullName) {
        if (fullName == null || fullName.isBlank()) {
            return "";
        }

        String[] nameParts = fullName.trim().split("\\s+");

        if (nameParts.length == 1) {
            return nameParts[0]
                    .substring(0, 1)
                    .toUpperCase();
        }

        return (nameParts[0].substring(0, 1)
                + nameParts[nameParts.length - 1].substring(0, 1)).toUpperCase();
    }
}
