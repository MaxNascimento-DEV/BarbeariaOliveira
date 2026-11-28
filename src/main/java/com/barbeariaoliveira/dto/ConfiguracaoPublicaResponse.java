package com.barbeariaoliveira.dto;

/** Regras de agendamento que o site precisa conhecer (vêm do application.yaml / variáveis). */
public record ConfiguracaoPublicaResponse(
        String nome,
        int diasMaximosAntecedencia,
        long antecedenciaMinimaMinutos,
        long intervaloMinutos) {
}
