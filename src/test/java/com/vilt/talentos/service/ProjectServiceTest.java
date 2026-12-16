package com.vilt.talentos.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.when;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.Optional;
import java.util.List;
import java.util.UUID;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.vilt.talentos.entity.Project;
import com.vilt.talentos.entity.Squad;
import com.vilt.talentos.mapper.ProjectMapper;
import com.vilt.talentos.mapper.SquadMapper;
import com.vilt.talentos.repository.JobPostingAllocationRepository;
import com.vilt.talentos.repository.JobPostingRepository;
import com.vilt.talentos.repository.ProfileRepository;
import com.vilt.talentos.repository.ProjectRepository;
import com.vilt.talentos.repository.SquadRepository;
import com.vilt.talentos.repository.UserRepository;

@ExtendWith(MockitoExtension.class)
public class ProjectServiceTest {
    @Mock
    ProjectRepository projectRepo;
    @Mock
    JobPostingAllocationRepository allocationRepo;
    @Mock
    JobPostingRepository jobPostingRepo;
    @Mock
    ProfileRepository profileRepo;
    @Mock
    UserRepository userRepo;
    @Mock
    SquadRepository squadRepo;
    @Mock
    ProjectMapper mapper;
    @Mock
    SquadMapper squadMapper;
    @Mock
    AuditLogService auditLogService;

    @InjectMocks
    ProjectService service;

    private UUID userId;

    @BeforeEach
    void authenticate() {
        userId = UUID.randomUUID();
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(userId.toString(), null));
        when(userRepo.findById(userId)).thenReturn(Optional.of(
                com.vilt.talentos.entity.User.builder().id(userId).build()));
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldRemoveSquadProjectLinksWhenProjectIsDeactivated() {
        UUID projectId = UUID.randomUUID();
        UUID squadId = UUID.randomUUID();
        Project project = Project.builder().id(projectId).name("Projeto Atlas").active(true).build();
        Squad squad = Squad.builder()
                .id(squadId)
                .name("Squad de Dados")
                .project(project)
                .active(true)
                .build();
        project.setSquads(new ArrayList<>(List.of(squad)));
        when(projectRepo.findById(projectId)).thenReturn(Optional.of(project));
        when(squadRepo.save(squad)).thenReturn(squad);
        when(profileRepo.findAllByAllocationSquadId(squadId)).thenReturn(List.of());

        service.setActiveStatus(projectId, false);

        assertThat(project.isActive()).isFalse();
        assertThat(project.getSquads()).isEmpty();
        assertThat(squad.getProject()).isNull();
        
    }
}
