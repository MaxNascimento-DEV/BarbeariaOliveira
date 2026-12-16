package com.barbeariaoliveira.controller;

import java.util.HashMap;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import com.barbeariaoliveira.dto.LembreteInscricaoRequest;
import com.barbeariaoliveira.service.LembreteService;

import jakarta.validation.Valid;

/** Notificações do site: o navegador do cliente se inscreve para receber lembretes. */
@RestController
@RequestMapping("/api/public")
public class LembretePublicController {

    private final LembreteService lembreteService;

    public LembretePublicController(LembreteService lembreteService) {
        this.lembreteService = lembreteService;
    }

    /** Chave pública VAPID (o navegador precisa dela para se inscrever). */
    @GetMapping("/lembretes/configuracao")
    public Map<String, Object> configuracao() {
        Map<String, Object> resposta = new HashMap<>();
        resposta.put("habilitado", lembreteService.habilitado());
        resposta.put("chavePublica", lembreteService.chavePublica());
        return resposta;
    }

    @PostMapping("/agendamentos/{id}/lembretes")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void inscrever(@PathVariable Long id, @RequestParam String codigo,
                          @Valid @RequestBody LembreteInscricaoRequest request) {
        lembreteService.inscrever(id, codigo, request);
    }
}
