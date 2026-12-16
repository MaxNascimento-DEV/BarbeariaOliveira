package com.barbeariaoliveira.scheduler;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.barbeariaoliveira.service.LembreteService;

/** A cada minuto, envia os lembretes de 2h e 30min que estiverem pendentes. */
@Component
public class LembreteScheduler {

    private final LembreteService lembreteService;

    public LembreteScheduler(LembreteService lembreteService) {
        this.lembreteService = lembreteService;
    }

    @Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
    public void enviarLembretes() {
        lembreteService.enviarLembretesPendentes();
    }
}
