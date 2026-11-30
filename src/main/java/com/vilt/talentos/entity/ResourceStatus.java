package com.vilt.talentos.entity;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public enum ResourceStatus {
    AVAILABLE("Disponível"),
    ALLOCATED("Alocado");

    private final String description;
}
