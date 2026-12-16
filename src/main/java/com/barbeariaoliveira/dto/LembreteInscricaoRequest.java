package com.barbeariaoliveira.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** O que o navegador devolve em pushManager.subscribe() (subscription.toJSON()). */
public record LembreteInscricaoRequest(

        @NotBlank
        @Size(max = 1000)
        @Pattern(regexp = "^https://.+", message = "Endereço de notificação inválido.")
        String endpoint,

        @NotNull
        @Valid
        Chaves keys) {

    public record Chaves(
            @NotBlank @Size(max = 200) String p256dh,
            @NotBlank @Size(max = 100) String auth) {
    }
}
