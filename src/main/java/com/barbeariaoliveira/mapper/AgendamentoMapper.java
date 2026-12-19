package com.barbeariaoliveira.mapper;

import java.time.LocalDateTime;
import java.time.ZoneId;
import org.springframework.stereotype.Component;
import com.barbeariaoliveira.config.BarbeariaProperties;
import com.barbeariaoliveira.dto.AgendamentoResponse;
import com.barbeariaoliveira.entity.Agendamento;
import com.barbeariaoliveira.notificacao.CalendarioIcs;
import com.barbeariaoliveira.notificacao.WhatsAppLinkBuilder;

@Component
public class AgendamentoMapper {

    private final BarbeariaProperties barbeariaProperties;
    private final WhatsAppLinkBuilder whatsAppLinkBuilder;
    private final CalendarioIcs calendarioIcs;

    public AgendamentoMapper(BarbeariaProperties barbeariaProperties,
                             WhatsAppLinkBuilder whatsAppLinkBuilder,
                             CalendarioIcs calendarioIcs) {
        this.barbeariaProperties = barbeariaProperties;
        this.whatsAppLinkBuilder = whatsAppLinkBuilder;
        this.calendarioIcs = calendarioIcs;
    }

    public AgendamentoResponse toResponse(Agendamento agendamento){
        return toResponse(agendamento, null);
    }

    /** Com o número de faltas do cliente (agenda do painel). */
    public AgendamentoResponse toResponse(Agendamento agendamento, Integer faltasCliente){
        ZoneId fuso = barbeariaProperties.fusoHorario();
        LocalDateTime inicioLocal = LocalDateTime.ofInstant(agendamento.getDataHoraInicio(), fuso);

        return new AgendamentoResponse(
                agendamento.getId(),
                agendamento.getServico().getId(),
                agendamento.getServico().getNome(),
                agendamento.getBarbeiro().getId(),
                agendamento.getBarbeiro().getNome(),
                agendamento.getNomeCliente(),
                agendamento.getTelefoneCliente(),
                inicioLocal,
                LocalDateTime.ofInstant(agendamento.getDataHoraFim(), fuso),
                agendamento.getValorCobrado(),
                agendamento.getStatus(),
                whatsAppLinkBuilder.linkParaBarbearia(agendamento, inicioLocal),
                whatsAppLinkBuilder.linkParaCliente(agendamento, inicioLocal),
                calendarioIcs.caminho(agendamento),
                calendarioIcs.caminhoLembrete(agendamento),
                agendamento.getMarcadoEm() == null ? null : LocalDateTime.ofInstant(agendamento.getMarcadoEm(), fuso),
                faltasCliente
        );
    }
}
