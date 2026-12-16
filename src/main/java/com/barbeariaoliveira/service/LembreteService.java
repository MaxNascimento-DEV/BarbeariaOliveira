package com.barbeariaoliveira.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.barbeariaoliveira.config.BarbeariaProperties;
import com.barbeariaoliveira.config.PushProperties;
import com.barbeariaoliveira.dto.LembreteInscricaoRequest;
import com.barbeariaoliveira.entity.Agendamento;
import com.barbeariaoliveira.entity.PushInscricao;
import com.barbeariaoliveira.enums.StatusAgendamento;
import com.barbeariaoliveira.exception.RecursoNaoEncontradoException;
import com.barbeariaoliveira.exception.RegraNegocioException;
import com.barbeariaoliveira.notificacao.CalendarioIcs;
import com.barbeariaoliveira.notificacao.WebPushSender;
import com.barbeariaoliveira.repository.AgendamentoRepository;
import com.barbeariaoliveira.repository.PushInscricaoRepository;

/**
 * Lembretes por notificação do site (Web Push):
 * - o cliente ativa na tela de sucesso do agendamento (inscreve o navegador);
 * - 2 horas e 30 minutos antes de cada agendamento ativo daquele telefone, ele recebe um aviso.
 */
@Service
public class LembreteService {

    private static final Duration ANTES_2H = Duration.ofHours(2);
    private static final Duration ANTES_30M = Duration.ofMinutes(30);
    private static final DateTimeFormatter HORA = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter DIA = DateTimeFormatter.ofPattern("EEEE, dd/MM", Locale.of("pt", "BR"));

    private final PushProperties pushProperties;
    private final BarbeariaProperties barbeariaProperties;
    private final PushInscricaoRepository inscricaoRepository;
    private final AgendamentoRepository agendamentoRepository;
    private final CalendarioIcs calendarioIcs;
    private final WebPushSender sender;

    public LembreteService(PushProperties pushProperties, BarbeariaProperties barbeariaProperties,
            PushInscricaoRepository inscricaoRepository, AgendamentoRepository agendamentoRepository,
            CalendarioIcs calendarioIcs, WebPushSender sender) {
        this.pushProperties = pushProperties;
        this.barbeariaProperties = barbeariaProperties;
        this.inscricaoRepository = inscricaoRepository;
        this.agendamentoRepository = agendamentoRepository;
        this.calendarioIcs = calendarioIcs;
        this.sender = sender;
    }

    public boolean habilitado() {
        return pushProperties.ativo();
    }

    public String chavePublica() {
        return pushProperties.ativo() ? pushProperties.chavePublica().trim() : null;
    }

    /** Inscreve o navegador nos lembretes do telefone daquele agendamento e manda um aviso de teste. */
    @Transactional
    public void inscrever(Long agendamentoId, String codigo, LembreteInscricaoRequest request) {
        if (!pushProperties.ativo()) {
            throw new RegraNegocioException("Lembretes por notificação estão desativados.");
        }
        if (!calendarioIcs.codigoValido(agendamentoId, codigo)) {
            throw new RecursoNaoEncontradoException("Agendamento não encontrado.");
        }
        Agendamento agendamento = agendamentoRepository.findById(agendamentoId)
                .orElseThrow(() -> new RecursoNaoEncontradoException("Agendamento não encontrado."));

        // Mesmo navegador de novo: atualiza (as chaves podem ter mudado)
        PushInscricao inscricao = inscricaoRepository.findByEndpoint(request.endpoint())
                .orElseGet(PushInscricao::new);
        inscricao.setEndpoint(request.endpoint());
        inscricao.setP256dh(request.keys().p256dh());
        inscricao.setAuth(request.keys().auth());
        inscricao.setTelefoneCliente(agendamento.getTelefoneCliente());
        inscricaoRepository.save(inscricao);

        enviar(inscricao, "Lembretes ativados ✅",
                "Vamos te avisar 2 horas antes e 30 minutos antes do seu horário na " + barbeariaProperties.nome() + ".");
    }

    /** Chamado a cada minuto pelo agendador. */
    @Transactional
    public void enviarLembretesPendentes() {
        if (!pushProperties.ativo()) {
            return;
        }
        Instant agora = Instant.now();
        List<Agendamento> pendentes = agendamentoRepository.buscarComLembretePendente(
                EnumSet.of(StatusAgendamento.AGENDADO, StatusAgendamento.CONFIRMADO), agora, agora.plus(ANTES_2H));

        for (Agendamento a : pendentes) {
            Duration falta = Duration.between(agora, a.getDataHoraInicio());
            Duration antecedencia = Duration.between(a.getCriadoEm(), a.getDataHoraInicio());

            if (!a.getLembrete2hEnviado() && falta.compareTo(ANTES_2H) <= 0) {
                // Só faz sentido se foi agendado com mais de 2h (senão o cliente acabou de marcar)
                if (antecedencia.compareTo(ANTES_2H) > 0 && falta.compareTo(ANTES_30M) > 0) {
                    avisar(a, "O seu " + servico(a) + " é " + quando(a) + " às " + hora(a) + " ✂️",
                            "Faltam 2 horas. Com " + barbeiro(a) + " · " + barbeariaProperties.nome());
                }
                a.setLembrete2hEnviado(true);
            }
            if (!a.getLembrete30mEnviado() && falta.compareTo(ANTES_30M) <= 0) {
                if (antecedencia.compareTo(ANTES_30M) > 0) {
                    avisar(a, "O seu " + servico(a) + " é daqui a 30 minutos ⏰",
                            "Às " + hora(a) + " com " + barbeiro(a) + " · " + barbeariaProperties.nome());
                }
                a.setLembrete30mEnviado(true);
            }
            agendamentoRepository.save(a);
        }
    }

    private void avisar(Agendamento a, String titulo, String texto) {
        for (PushInscricao inscricao : inscricaoRepository.findByTelefoneCliente(a.getTelefoneCliente())) {
            enviar(inscricao, titulo, texto);
        }
    }

    private void enviar(PushInscricao inscricao, String titulo, String texto) {
        if (sender.enviar(inscricao, titulo, texto, "/") == WebPushSender.Resultado.EXPIRADO) {
            inscricaoRepository.delete(inscricao);
        }
    }

    private String servico(Agendamento a) {
        return a.getServico().getNome();
    }

    private String barbeiro(Agendamento a) {
        return a.getBarbeiro().getNome();
    }

    private String hora(Agendamento a) {
        return HORA.format(local(a));
    }

    /** "hoje", "amanhã" ou o dia da semana. */
    private String quando(Agendamento a) {
        ZoneId fuso = barbeariaProperties.fusoHorario();
        LocalDate dia = local(a).toLocalDate();
        LocalDate hoje = LocalDate.now(fuso);
        if (dia.equals(hoje)) {
            return "hoje";
        }
        if (dia.equals(hoje.plusDays(1))) {
            return "amanhã";
        }
        return DIA.format(dia);
    }

    private LocalDateTime local(Agendamento a) {
        return LocalDateTime.ofInstant(a.getDataHoraInicio(), barbeariaProperties.fusoHorario());
    }
}
