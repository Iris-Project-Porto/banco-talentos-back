package com.vilt.talentos.entity;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum ResourceStatus {
    AVAILABLE("Disponível"),
    ALLOCATED("Alocado"),
    PENDING_REGISTRATION("Cadastro pendente");

    private final String description;
}
