package com.barbeariaoliveira.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.barbeariaoliveira.config.BarbeariaProperties;
import com.barbeariaoliveira.dto.ConfiguracaoPublicaResponse;

/**
 * O site lê daqui quantos dias mostrar no calendário.
 * Assim, mudar BARBEARIA_DIAS_MAXIMOS no Railway já vale no site, sem novo deploy do front.
 */
@RestController
@RequestMapping("/api/public/configuracao")
public class ConfiguracaoPublicController {

    private final BarbeariaProperties barbeariaProperties;

    public ConfiguracaoPublicController(BarbeariaProperties barbeariaProperties) {
        this.barbeariaProperties = barbeariaProperties;
    }

    @GetMapping
    public ConfiguracaoPublicaResponse buscar() {
        return new ConfiguracaoPublicaResponse(
                barbeariaProperties.nome(),
                barbeariaProperties.diasMaximosAntecedencia(),
                barbeariaProperties.antecedenciaMinima().toMinutes(),
                barbeariaProperties.intervaloHorarios().toMinutes());
    }
}
