package com.vilt.talentos.controller;

import com.vilt.talentos.dto.JobPostingAllocationBatchRequest;
import com.vilt.talentos.dto.JobPostingAllocationBatchResponse;
import com.vilt.talentos.dto.JobPostingAllocationResponse;
import com.vilt.talentos.dto.JobPostingCandidateMatchResponse;
import com.vilt.talentos.dto.JobPostingFilterRequest;
import com.vilt.talentos.dto.JobPostingRequest;
import com.vilt.talentos.dto.JobPostingResponse;
import com.vilt.talentos.dto.JobPostingStatusRequest;
import com.vilt.talentos.service.JobPostingAllocationService;
import com.vilt.talentos.service.JobPostingService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.data.domain.Sort;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/job-postings")
@RequiredArgsConstructor
@Tag(name = "Admin Job Posting", description = "Gerenciamento de vagas — requer role ADMIN")
@SecurityRequirement(name = "bearerAuth")
public class AdminJobPostingController {

    private final JobPostingService jobPostingService;
    private final JobPostingAllocationService jobPostingAllocationService;

    @GetMapping("/active")
    @Operation(summary = "Listar vagas ativas com filtros")
    public Page<JobPostingResponse> listActive(
            JobPostingFilterRequest filters,
            @PageableDefault(size = 20, sort = "updatedAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return jobPostingService.findAllActive(filters, pageable);
    }

    @GetMapping("/inactive")
    @Operation(summary = "Listar vagas inativas com filtros")
    public Page<JobPostingResponse> listInactive(
            JobPostingFilterRequest filters,
            @PageableDefault(size = 20, sort = "updatedAt", direction = Sort.Direction.DESC) Pageable pageable) {
        return jobPostingService.findAllInactive(filters, pageable);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Obter vaga por ID")
    public JobPostingResponse getById(@PathVariable UUID id) {
        return jobPostingService.findById(id);
    }

    @GetMapping("/{id}/matches")
    @Operation(summary = "Ranking de candidatos compatíveis (Match)", description = "Calcula a compatibilidade dos colaboradores com a vaga e retorna o ranking com score, skills e resumo.")
    public Page<JobPostingCandidateMatchResponse> getCandidateMatches(
            @PathVariable UUID id,
            @RequestParam(required = false) Integer minScore,
            @RequestParam(required = false) String availability,
            @RequestParam(required = false) String search,
            @PageableDefault(size = 20) Pageable pageable) {
        return jobPostingService.findCandidatesForJobPosting(id, minScore, availability, search, pageable);
    }

    @GetMapping("/{id}/allocations")
    @Operation(summary = "Listar alocações da vaga", description = "Retorna os recursos alocados para a vaga informada.")
    public List<JobPostingAllocationResponse> listAllocations(@PathVariable UUID id) {
        return jobPostingAllocationService.listByJobPosting(id);
    }

    @PostMapping("/{id}/allocations")
    @ResponseStatus(HttpStatus.CREATED)
    @Operation(summary = "Alocar recurso na vaga", description = "Vincula o recurso selecionado à squad e ao projeto da vaga com seu papel/função, atualiza o status do recurso para ALLOCATED e marca a vaga como FILLED.")
    public JobPostingAllocationBatchResponse allocate(
            @PathVariable UUID id,
            @RequestBody @Valid JobPostingAllocationBatchRequest request) {
        return jobPostingAllocationService.allocate(id, request);
    }

    @PostMapping
    @Operation(summary = "Criar nova vaga")
    @ResponseStatus(HttpStatus.CREATED)
    public JobPostingResponse create(@RequestBody @Valid JobPostingRequest request) {
        return jobPostingService.create(request);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Atualizar vaga existente")
    public JobPostingResponse update(@PathVariable UUID id, @RequestBody @Valid JobPostingRequest request) {
        return jobPostingService.update(id, request);
    }

    @PatchMapping("/{id}/activate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Ativar vaga")
    public void activate(@PathVariable UUID id) {
        jobPostingService.setActiveStatus(id, true);
    }

    @PatchMapping("/{id}/status")
    public JobPostingResponse updateStatus(
            @PathVariable UUID id,
            @Valid @RequestBody JobPostingStatusRequest request) {
        return jobPostingService.updateStatus(id, request.status());
    }

    @PatchMapping("/{id}/deactivate")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Desativar vaga")
    public void deactivate(@PathVariable UUID id) {
        jobPostingService.setActiveStatus(id, false);
    }

    @DeleteMapping("cleaning_delete/{id}")
    @ResponseStatus(HttpStatus.OK)
    @Operation(summary = "Excluir vaga")
    public void delete(@PathVariable UUID id) {
        jobPostingService.deleteJobPosting(id);
    }
}
