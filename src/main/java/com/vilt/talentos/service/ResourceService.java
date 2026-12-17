package com.vilt.talentos.service;

import com.vilt.talentos.config.AppProperties;
import com.vilt.talentos.dto.CreateResourceRequest;
import com.vilt.talentos.dto.CreateResourceResponse;
import com.vilt.talentos.entity.*;
import com.vilt.talentos.exception.BadRequestException;
import com.vilt.talentos.exception.ResourceNotFoundException;
import com.vilt.talentos.repository.GroupRepository;
import com.vilt.talentos.repository.ProfileRepository;
import com.vilt.talentos.repository.UserReferenceCleanupRepository;
import com.vilt.talentos.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class ResourceService {

    private static final String UPPER = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final String LOWER = "abcdefghjkmnpqrstuvwxyz";
    private static final String DIGITS = "23456789";
    private static final String SPECIAL = "!@#$%&*";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final UserRepository userRepo;
    private final ProfileRepository profileRepo;
    private final GroupRepository groupRepo;
    private final UserReferenceCleanupRepository userReferenceCleanupRepo;
    private final PasswordEncoder passwordEncoder;
    private final EmailService emailService;
    private final AppProperties appProperties;
    private final AuditLogService auditLogService;

    @Transactional
    public CreateResourceResponse createByAdmin(CreateResourceRequest request) {
        String email = normalizeAndValidateEmail(request.email());
        log.info("Iniciando cadastro administrativo de recurso para o e-mail: {}", email);

        if (userRepo.findByEmailIgnoreCase(email).isPresent()) {
            log.warn("Falha no cadastro de recurso: e-mail '{}' já está em uso.", email);
            throw new BadRequestException("E-mail já em uso.");
        }

        var group = groupRepo.findById(request.groupId())
                .orElseThrow(() -> {
                    log.warn("Falha no cadastro de recurso: grupo ID '{}' não encontrado.", request.groupId());
                    return new BadRequestException("Grupo não encontrado.");
                });

        String provisionalPassword = generateProvisionalPassword();

        User user = User.builder()
                .name(request.name().trim())
                .email(email)
                .password(passwordEncoder.encode(provisionalPassword))
                .role(UserRole.RESOURCE)
                .mustChangePassword(true)
                .status(DomainStatus.ACTIVE)
                .emailVerified(true)
                .group(group)
                .build();
        userRepo.save(user);
        auditLogService.recordUserChange(
                AuditOperation.CREATE,
                user.getId(),
                null,
                Map.of("Usuário", "criado", "Senha", "alterada"));

        Profile profile = Profile.builder()
                .user(user)
                .status(DomainStatus.ACTIVE)
                .registrationStatus(RegistrationStatus.NOT_REQUIRED)
                .resourceStatus(ResourceStatus.PENDING_REGISTRATION)
                .build();
        profileRepo.save(profile);

        log.info("Recurso cadastrado com sucesso. Usuário ID: {}, Perfil ID: {}. Enviando credenciais provisórias.",
                user.getId(), profile.getId());

        emailService.sendResourceWelcomeEmail(
                user.getEmail(),
                user.getName(),
                user.getEmail(),
                provisionalPassword,
                appProperties.getUrl() + "/login");

        return new CreateResourceResponse(profile.getId(), user.getId(), user.getName(), user.getEmail());
    }

    private String normalizeAndValidateEmail(String email) {
        if (email == null || email.isBlank()) {
            throw new BadRequestException("O e-mail é obrigatório.");
        }

        String normalizedEmail = email.trim().toLowerCase();
        String domain = appProperties.getAllowedEmailDomain();

        if (!normalizedEmail.endsWith("@" + domain)) {
            throw new BadRequestException("E-mail deve ser do domínio '" + domain + "'");
        }

        return normalizedEmail;
    }

    private String generateProvisionalPassword() {
        List<Character> chars = new ArrayList<>();
        chars.add(randomChar(UPPER));
        chars.add(randomChar(LOWER));
        chars.add(randomChar(DIGITS));
        chars.add(randomChar(SPECIAL));

        String all = UPPER + LOWER + DIGITS + SPECIAL;
        for (int i = 0; i < 8; i++) {
            chars.add(randomChar(all));
        }

        Collections.shuffle(chars, RANDOM);
        StringBuilder password = new StringBuilder(chars.size());
        for (char c : chars) {
            password.append(c);
        }
        return password.toString();
    }

    private char randomChar(String source) {
        return source.charAt(RANDOM.nextInt(source.length()));
    }

    @Transactional
    public void deleteById(UUID id) {
        // Remove referências dependentes antes de excluir o perfil e a conta do recurso.
        Profile profile = profileRepo.findById(id)
                .orElseGet(() -> userRepo.findById(id)
                        .filter(user -> user.getRole() == UserRole.RESOURCE)
                        .flatMap(user -> profileRepo.findByUserId(user.getId()))
                        .orElseThrow(() -> new ResourceNotFoundException("Recurso não encontrado.")));

        User user = profile.getUser();
        if (user == null || user.getRole() != UserRole.RESOURCE) {
            throw new ResourceNotFoundException("Recurso não encontrado.");
        }

        // Registra o histórico antes da limpeza, pois o usuário será removido fisicamente.
        Map<String, Object> oldValue = resourceAuditSnapshot(profile);
        auditLogService.record(AuditOperation.DELETE, "PROFILE", profile.getId(),
                user.getId(), oldValue, null);

        auditLogService.recordUserChange(
                AuditOperation.DELETE,
                user.getId(),
                null,
                Map.of("Usuário", "excluído"));

        userReferenceCleanupRepo.deleteReferences(user.getId());
        profileRepo.delete(profile);
        userRepo.delete(user);
    }

    private Map<String, Object> resourceAuditSnapshot(Profile profile) {
        // Preserva a identificação do recurso para consultas futuras ao histórico.
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("ID do perfil", profile.getId());
        snapshot.put("ID do usuário", profile.getUser().getId());
        snapshot.put("Nome do usuário", profile.getUser().getName());
        snapshot.put("Email do usuário", profile.getUser().getEmail());
        snapshot.put("Cargo", profile.getJobTitle());
        snapshot.put("Área", profile.getArea());
        snapshot.put("Status", profile.getStatus());
        return snapshot;
    }
}
