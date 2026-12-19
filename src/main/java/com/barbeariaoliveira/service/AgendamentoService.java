package com.barbeariaoliveira.service;

import java.time.*;
import java.util.*;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.barbeariaoliveira.config.BarbeariaProperties;
import com.barbeariaoliveira.dto.AgendamentoRequest;
import com.barbeariaoliveira.dto.AgendamentoResponse;
import com.barbeariaoliveira.entity.Agendamento;
import com.barbeariaoliveira.entity.Barbeiro;
import com.barbeariaoliveira.entity.HorarioTrabalho;
import com.barbeariaoliveira.entity.Servico;
import com.barbeariaoliveira.enums.DiaSemana;
import com.barbeariaoliveira.enums.StatusAgendamento;
import com.barbeariaoliveira.exception.RecursoNaoEncontradoException;
import com.barbeariaoliveira.exception.RegraNegocioException;
import com.barbeariaoliveira.mapper.AgendamentoMapper;
import com.barbeariaoliveira.notificacao.AvisoAgendamento;
import com.barbeariaoliveira.notificacao.CalendarioIcs;
import com.barbeariaoliveira.repository.AgendamentoRepository;
import com.barbeariaoliveira.repository.BarbeiroRepository;
import com.barbeariaoliveira.repository.HorarioTrabalhoRepository;
import com.barbeariaoliveira.repository.ServicoRepository;
import com.barbeariaoliveira.repository.UsuarioRepository;
import com.barbeariaoliveira.security.UsuarioLogado;
import com.barbeariaoliveira.util.TelefoneUtils;

@Service
public class AgendamentoService {

    private final AgendamentoRepository agendamentoRepository;
    private final ServicoRepository servicoRepository;
    private final BarbeiroRepository barbeiroRepository;
    private final HorarioTrabalhoRepository horarioTrabalhoRepository;
    private final AgendamentoMapper agendamentoMapper;
    private final BarbeariaProperties barbeariaProperties;
    private final ApplicationEventPublisher eventos;
    private final UsuarioRepository usuarioRepository;

    public AgendamentoService(AgendamentoRepository agendamentoRepository,
            ServicoRepository servicoRepository,
            BarbeiroRepository barbeiroRepository,
            HorarioTrabalhoRepository horarioTrabalhoRepository,
            AgendamentoMapper agendamentoMapper,
            BarbeariaProperties barbeariaProperties,
            ApplicationEventPublisher eventos,
            UsuarioRepository usuarioRepository) {
        this.agendamentoRepository = agendamentoRepository;
        this.servicoRepository = servicoRepository;
        this.barbeiroRepository = barbeiroRepository;
        this.horarioTrabalhoRepository = horarioTrabalhoRepository;
        this.agendamentoMapper = agendamentoMapper;
        this.barbeariaProperties = barbeariaProperties;
        this.eventos = eventos;
        this.usuarioRepository = usuarioRepository;
    }

    // ---------------- Ações públicas (chamadas pelos Controllers) ----------------

    @Transactional
    public AgendamentoResponse criar(AgendamentoRequest request) {
        // Serviço e barbeiro ativos
        Servico servico = buscarServicoAtivo(request.servicoId());
        Barbeiro barbeiro = buscarBarbeiroAtivo(request.barbeiroId());

        // Início e fim em UTC
        ZoneId fuso = barbeariaProperties.fusoHorario();
        Instant inicio = request.dataHoraInicio().atZone(fuso).toInstant();
        Instant fim = inicio.plus(Duration.ofMinutes(servico.getDuracaoMinutos()));

        // a janela é verificada ANTES da folga, para dar a mensagem mais útil
        Instant agora = Instant.now();
        Optional<String> motivoJanela = verificarJanela(inicio, agora);
        if (motivoJanela.isPresent()) {
            throw new RegraNegocioException(motivoJanela.get());
        }

        // O barbeiro trabalha nesse dia?
        DiaSemana dia = DiaSemana.de(request.dataHoraInicio().getDayOfWeek());
        HorarioTrabalho horario = horarioTrabalhoRepository
                .findByBarbeiroIdAndDiaSemana(barbeiro.getId(), dia)
                .orElseThrow(() -> new RegraNegocioException("O barbeiro não atende neste dia."));

        // Buscar o que já ocupa o barbeiro nesse dia
        LocalDate data = request.dataHoraInicio().toLocalDate();
        List<Agendamento> ocupados = agendamentoRepository.buscarOcupadosNoPeriodo(
                barbeiro.getId(),
                StatusAgendamento.ATIVOS,
                data.atStartOfDay(fuso).toInstant(),
                data.plusDays(1).atStartOfDay(fuso).toInstant());

        // Expediente, almoço e conflito
        Optional<String> motivo = verificarHorario(
                request.dataHoraInicio(), servico, horario, ocupados, agora); // ⭐ "agora" no lugar de Instant.now()
        if (motivo.isPresent()) {
            throw new RegraNegocioException(motivo.get());
        }

        // O cliente já tem agendamento ativo?
        String telefone = TelefoneUtils.normalizar(request.telefoneCliente());
        if (agendamentoRepository.existsByTelefoneClienteAndStatusIn(telefone, StatusAgendamento.ATIVOS)) {
            throw new RegraNegocioException("Você já possui um agendamento ativo.");
        }

        // Montar, salvar e devolver
        Agendamento agendamento = Agendamento.builder()
                .barbeiro(barbeiro)
                .servico(servico)
                .nomeCliente(request.nomeCliente().strip())
                .telefoneCliente(telefone)
                .dataHoraInicio(inicio)
                .dataHoraFim(fim)
                .valorCobrado(servico.getValor())
                .build();

        Agendamento salvo = agendamentoRepository.save(agendamento);
        // Avisa no Telegram depois do commit (TelegramNotificador)
        eventos.publishEvent(criarAviso(salvo, AvisoAgendamento.Tipo.NOVO));
        return agendamentoMapper.toResponse(salvo);
    }

    @Transactional
    public AgendamentoResponse confirmar(Long id) {
        Agendamento agendamento = buscarEntidadePorId(id);
        mudarStatus(agendamento, StatusAgendamento.CONFIRMADO);
        return comFaltas(agendamentoRepository.save(agendamento));
    }

    // ---- Painel do barbeiro: mesmas ações, só nos agendamentos dele ----

    @Transactional
    public AgendamentoResponse confirmarDoBarbeiro(Long id, Long barbeiroId) {
        Agendamento agendamento = buscarDoBarbeiro(id, barbeiroId);
        mudarStatus(agendamento, StatusAgendamento.CONFIRMADO);
        return comFaltas(agendamentoRepository.save(agendamento));
    }

    @Transactional
    public AgendamentoResponse cancelarDoBarbeiro(Long id, Long barbeiroId) {
        Agendamento agendamento = buscarDoBarbeiro(id, barbeiroId);
        mudarStatus(agendamento, StatusAgendamento.CANCELADO);
        return comFaltas(agendamentoRepository.save(agendamento));
    }

    @Transactional(readOnly = true)
    public List<AgendamentoResponse> listarPorDataDoBarbeiro(LocalDate data, Long barbeiroId) {
        ZoneId fuso = barbeariaProperties.fusoHorario();
        return comFaltas(agendamentoRepository.buscarPorPeriodoDoBarbeiro(
                barbeiroId, data.atStartOfDay(fuso).toInstant(), data.plusDays(1).atStartOfDay(fuso).toInstant()));
    }

    @Transactional(readOnly = true)
    public List<AgendamentoResponse> listarCriadosAposDoBarbeiro(Long aposId, Long barbeiroId) {
        List<AgendamentoResponse> respostas = new ArrayList<>();
        for (Agendamento agendamento : agendamentoRepository.buscarCriadosAposDoBarbeiro(aposId, barbeiroId)) {
            respostas.add(agendamentoMapper.toResponse(agendamento));
        }
        return respostas;
    }

    @Transactional(readOnly = true)
    public Long buscarUltimoIdDoBarbeiro(Long barbeiroId) {
        return agendamentoRepository.buscarUltimoIdDoBarbeiro(barbeiroId);
    }

    /** Agendamento de OUTRO barbeiro responde "não encontrado" (não revela que existe). */
    private Agendamento buscarDoBarbeiro(Long id, Long barbeiroId) {
        Agendamento agendamento = buscarEntidadePorId(id);
        if (barbeiroId == null || !barbeiroId.equals(agendamento.getBarbeiro().getId())) {
            throw new RecursoNaoEncontradoException("Agendamento não encontrado.");
        }
        return agendamento;
    }

    @Transactional
    public AgendamentoResponse cancelar(Long id) {
        Agendamento agendamento = buscarEntidadePorId(id);
        mudarStatus(agendamento, StatusAgendamento.CANCELADO);
        return comFaltas(agendamentoRepository.save(agendamento));
    }

    @Transactional(readOnly = true)
    public List<AgendamentoResponse> listarPorData(LocalDate data) {
        ZoneId fuso = barbeariaProperties.fusoHorario();
        Instant inicioDoDia = data.atStartOfDay(fuso).toInstant();
        Instant fimDoDia = data.plusDays(1).atStartOfDay(fuso).toInstant();

        return comFaltas(agendamentoRepository.buscarPorPeriodo(inicioDoDia, fimDoDia));
    }

    @Transactional
    public void processarTransicoesAutomaticas() {
        Instant agora = Instant.now();

        // 1. Cancelar os não confirmados dentro do prazo
        List<Agendamento> naoConfirmados = agendamentoRepository.findByStatusAndDataHoraInicioLessThanEqual(
                StatusAgendamento.AGENDADO, agora.plus(barbeariaProperties.prazoConfirmacao()));
        for (Agendamento agendamento : naoConfirmados) {
            mudarStatus(agendamento, StatusAgendamento.CANCELADO);
            eventos.publishEvent(criarAviso(agendamento, AvisoAgendamento.Tipo.CANCELADO_SEM_CONFIRMACAO));
        }

        // 2. Iniciar os confirmados cujo horário chegou
        List<Agendamento> paraIniciar = agendamentoRepository.findByStatusAndDataHoraInicioLessThanEqual(
                StatusAgendamento.CONFIRMADO, agora);
        for (Agendamento agendamento : paraIniciar) {
            mudarStatus(agendamento, StatusAgendamento.EM_ANDAMENTO);
        }

        // 3. Horário acabou: fica PENDENTE até o barbeiro marcar "Finalizar atendimento" ou "Não compareceu"
        //    (não conclui mais sozinho: o selo do cartão fidelidade depende dessa marcação)
        List<Agendamento> paraMarcar = agendamentoRepository.findByStatusAndDataHoraFimLessThanEqual(
                StatusAgendamento.EM_ANDAMENTO, agora);
        for (Agendamento agendamento : paraMarcar) {
            mudarStatus(agendamento, StatusAgendamento.PENDENTE);
        }
    }

    // ---------------- Finalizar atendimento / Não compareceu ----------------

    /**
     * Marca o resultado do atendimento: CONCLUIDO ("Finalizar atendimento") ou NAO_COMPARECEU.
     * Admin marca qualquer agendamento; barbeiro só os dele (somenteDoBarbeiro).
     * Só depois que o horário começa.
     */
    @Transactional
    public AgendamentoResponse marcarResultado(Long id, StatusAgendamento resultado,
                                               UsuarioLogado logado, boolean somenteDoBarbeiro) {
        if (!StatusAgendamento.MARCADOS.contains(resultado)) {
            throw new IllegalArgumentException("Resultado inválido: " + resultado);
        }
        Agendamento agendamento = somenteDoBarbeiro
                ? buscarDoBarbeiro(id, logado.barbeiroId())
                : buscarEntidadePorId(id);

        // Clique duplo ou duas abas: já está marcado assim, só devolve
        if (agendamento.getStatus() == resultado) {
            return comFaltas(agendamento);
        }
        if (!StatusAgendamento.MARCAVEIS.contains(agendamento.getStatus())) {
            throw new RegraNegocioException(switch (agendamento.getStatus()) {
                case CANCELADO -> "Este agendamento foi cancelado.";
                case AGENDADO -> "Confirme o agendamento antes de marcar o atendimento.";
                case CONCLUIDO, NAO_COMPARECEU -> "Este atendimento já foi marcado. Use \"Desfazer\" para corrigir.";
                default -> "Não é possível marcar este agendamento.";
            });
        }

        Instant agora = Instant.now();
        if (agora.isBefore(agendamento.getDataHoraInicio())) {
            throw new RegraNegocioException("Só dá para marcar depois que o horário começa (às "
                    + horaLocal(agendamento.getDataHoraInicio()) + ").");
        }

        mudarStatus(agendamento, resultado);
        agendamento.setMarcadoEm(agora);
        agendamento.setMarcadoPor(usuarioRepository.getReferenceById(logado.id()));
        return comFaltas(agendamentoRepository.save(agendamento));
    }

    /** Marcou errado? Volta para PENDENTE, só no mesmo dia do atendimento. */
    @Transactional
    public AgendamentoResponse desfazerMarcacao(Long id, UsuarioLogado logado, boolean somenteDoBarbeiro) {
        Agendamento agendamento = somenteDoBarbeiro
                ? buscarDoBarbeiro(id, logado.barbeiroId())
                : buscarEntidadePorId(id);

        if (!StatusAgendamento.MARCADOS.contains(agendamento.getStatus())) {
            throw new RegraNegocioException("Este atendimento não tem marcação para desfazer.");
        }
        ZoneId fuso = barbeariaProperties.fusoHorario();
        if (!LocalDate.ofInstant(agendamento.getDataHoraInicio(), fuso).equals(LocalDate.now(fuso))) {
            throw new RegraNegocioException("Só dá para desfazer no mesmo dia do atendimento.");
        }

        // Volta para PENDENTE (e não para EM_ANDAMENTO) para não bloquear o cliente
        // se ele já tiver marcado outro horário nesse meio-tempo
        mudarStatus(agendamento, StatusAgendamento.PENDENTE);
        agendamento.setMarcadoEm(null);
        agendamento.setMarcadoPor(null);
        return comFaltas(agendamentoRepository.save(agendamento));
    }

    /** Atendimentos de dias anteriores que ficaram sem marcação (todos os barbeiros). */
    @Transactional(readOnly = true)
    public List<AgendamentoResponse> listarPendentesAnteriores() {
        return comFaltas(agendamentoRepository.buscarPorStatusAntes(StatusAgendamento.PENDENTE, inicioDeHoje()));
    }

    /** Atendimentos de dias anteriores que ficaram sem marcação (só do barbeiro do login). */
    @Transactional(readOnly = true)
    public List<AgendamentoResponse> listarPendentesAnterioresDoBarbeiro(Long barbeiroId) {
        return comFaltas(agendamentoRepository.buscarPorStatusAntesDoBarbeiro(
                StatusAgendamento.PENDENTE, inicioDeHoje(), barbeiroId));
    }

    /** Arquivo .ics do agendamento (botão "Adicionar à minha agenda"). */
    @Transactional(readOnly = true)
    public String gerarCalendario(Long id, String codigo, CalendarioIcs calendarioIcs) {
        // Código errado ou agendamento cancelado: responde "não encontrado" (não revela se existe)
        if (!calendarioIcs.codigoValido(id, codigo)) {
            throw new RecursoNaoEncontradoException("Agendamento não encontrado.");
        }
        Agendamento agendamento = buscarEntidadePorId(id);
        if (agendamento.getStatus() == StatusAgendamento.CANCELADO) {
            throw new RecursoNaoEncontradoException("Agendamento não encontrado.");
        }
        return calendarioIcs.gerar(agendamento);
    }

    @Transactional(readOnly = true)
    public List<LocalTime> listarDisponiveis(Long barbeiroId, Long servicoId, LocalDate data) {
        Servico servico = buscarServicoAtivo(servicoId);
        Barbeiro barbeiro = buscarBarbeiroAtivoSemLock(barbeiroId); // sem a chave!

        // O barbeiro trabalha nesse dia? (decisão 1: erro 409)
        DiaSemana dia = DiaSemana.de(data.getDayOfWeek());
        HorarioTrabalho horario = horarioTrabalhoRepository
                .findByBarbeiroIdAndDiaSemana(barbeiro.getId(), dia)
                .orElseThrow(() -> new RegraNegocioException("O barbeiro não atende neste dia."));

        // O que já ocupa o barbeiro nesse dia (uma consulta só)
        ZoneId fuso = barbeariaProperties.fusoHorario();
        List<Agendamento> ocupados = agendamentoRepository.buscarOcupadosNoPeriodo(
                barbeiro.getId(),
                StatusAgendamento.ATIVOS,
                data.atStartOfDay(fuso).toInstant(),
                data.plusDays(1).atStartOfDay(fuso).toInstant());

        // Testar cada candidato, de intervalo em intervalo
        Instant agora = Instant.now();
        LocalDateTime fechamento = data.atTime(horario.getHoraFechamento());
        LocalDateTime candidato = data.atTime(horario.getHoraAbertura());
        List<LocalTime> disponiveis = new ArrayList<>();

        while (!candidato.plusMinutes(servico.getDuracaoMinutos()).isAfter(fechamento)) {
            if (verificarHorario(candidato, servico, horario, ocupados, agora).isEmpty()) {
                disponiveis.add(candidato.toLocalTime());
            }
            candidato = candidato.plus(barbeariaProperties.intervaloHorarios());
        }

        return disponiveis;
    }

    // ---------------- Auxiliares (private) ----------------

    private Servico buscarServicoAtivo(Long servicoId) {
        Servico servico = servicoRepository.findById(servicoId)
                .orElseThrow(() -> new RecursoNaoEncontradoException("Serviço não encontrado."));
        if (!servico.getAtivo()) {
            throw new RegraNegocioException("Este serviço não está disponível para agendamento.");
        }
        return servico;
    }

    // Para o criar: busca COM a chave
    private Barbeiro buscarBarbeiroAtivo(Long barbeiroId) {
        Barbeiro barbeiro = barbeiroRepository.buscarComLock(barbeiroId)
                .orElseThrow(() -> new RecursoNaoEncontradoException("Barbeiro não encontrado."));
        validarBarbeiroAtivo(barbeiro);
        return barbeiro;
    }

    // Para consultas: busca SEM a chave
    private Barbeiro buscarBarbeiroAtivoSemLock(Long barbeiroId) {
        Barbeiro barbeiro = barbeiroRepository.findById(barbeiroId)
                .orElseThrow(() -> new RecursoNaoEncontradoException("Barbeiro não encontrado."));
        validarBarbeiroAtivo(barbeiro);
        return barbeiro;
    }

    // A regra do "ativo", num lugar só
    private void validarBarbeiroAtivo(Barbeiro barbeiro) {
        if (!barbeiro.getAtivo()) {
            throw new RegraNegocioException("Este barbeiro não está disponível para agendamento.");
        }
    }

    private Agendamento buscarEntidadePorId(Long id) {
        return agendamentoRepository.findById(id)
                .orElseThrow(() -> new RecursoNaoEncontradoException("Agendamento não encontrado."));
    }

    // Painel admin: avisos de agendamentos novos
    @Transactional(readOnly = true)
    public List<AgendamentoResponse> listarCriadosApos(Long aposId) {
        List<AgendamentoResponse> respostas = new ArrayList<>();
        for (Agendamento agendamento : agendamentoRepository.buscarCriadosApos(aposId)) {
            respostas.add(agendamentoMapper.toResponse(agendamento));
        }
        return respostas;
    }

    @Transactional(readOnly = true)
    public Long buscarUltimoId() {
        return agendamentoRepository.buscarUltimoId();
    }

    // Copia os dados ainda dentro da transação (as relações são LAZY)
    private AvisoAgendamento criarAviso(Agendamento a, AvisoAgendamento.Tipo tipo) {
        return new AvisoAgendamento(
                tipo,
                a.getId(),
                a.getNomeCliente(),
                a.getTelefoneCliente(),
                a.getServico().getNome(),
                a.getValorCobrado(),
                a.getBarbeiro().getNome(),
                a.getBarbeiro().getTelegramChatId(),
                LocalDateTime.ofInstant(a.getDataHoraInicio(), barbeariaProperties.fusoHorario()));
    }

    private Instant inicioDeHoje() {
        ZoneId fuso = barbeariaProperties.fusoHorario();
        return LocalDate.now(fuso).atStartOfDay(fuso).toInstant();
    }

    private String horaLocal(Instant instante) {
        LocalTime hora = LocalTime.ofInstant(instante, barbeariaProperties.fusoHorario());
        return String.format("%02d:%02d", hora.getHour(), hora.getMinute());
    }

    private AgendamentoResponse comFaltas(Agendamento agendamento) {
        return comFaltas(List.of(agendamento)).get(0);
    }

    /** Converte para resposta com o número de faltas de cada cliente (uma consulta só). */
    private List<AgendamentoResponse> comFaltas(List<Agendamento> agendamentos) {
        Set<String> telefones = new HashSet<>();
        for (Agendamento agendamento : agendamentos) {
            telefones.add(agendamento.getTelefoneCliente());
        }
        Map<String, Integer> faltas = new HashMap<>();
        if (!telefones.isEmpty()) {
            for (Object[] linha : agendamentoRepository.contarPorTelefone(StatusAgendamento.NAO_COMPARECEU, telefones)) {
                faltas.put((String) linha[0], ((Number) linha[1]).intValue());
            }
        }
        List<AgendamentoResponse> respostas = new ArrayList<>();
        for (Agendamento agendamento : agendamentos) {
            respostas.add(agendamentoMapper.toResponse(agendamento, faltas.getOrDefault(agendamento.getTelefoneCliente(), 0)));
        }
        return respostas;
    }

    private void mudarStatus(Agendamento agendamento, StatusAgendamento novo) {
        StatusAgendamento atual = agendamento.getStatus();
        if (!atual.podeMudarPara(novo)) {
            throw new RegraNegocioException(
                    "Não é possível alterar o agendamento de " + atual + " para " + novo + ".");
        }
        agendamento.setStatus(novo);
    }

    // a regra da janela de antecedência, num lugar só
    private Optional<String> verificarJanela(Instant inicio, Instant agora) {
        if (inicio.isBefore(agora.plus(barbeariaProperties.antecedenciaMinima()))) {
            return Optional.of("Agendamentos precisam de pelo menos "
                    + barbeariaProperties.antecedenciaMinima().toMinutes() + " minutos de antecedência.");
        }
        // Limite por DIA do calendário, contando hoje: com 7 dias, sábado vai até a sexta seguinte
        // (é exatamente o que o site mostra no calendário)
        ZoneId fuso = barbeariaProperties.fusoHorario();
        int dias = barbeariaProperties.diasMaximosAntecedencia();
        LocalDate ultimoDia = LocalDate.ofInstant(agora, fuso).plusDays(dias - 1L);
        if (LocalDate.ofInstant(inicio, fuso).isAfter(ultimoDia)) {
            return Optional.of("Agendamentos podem ser feitos para os próximos " + dias + " dias (até "
                    + String.format("%02d/%02d", ultimoDia.getDayOfMonth(), ultimoDia.getMonthValue()) + ").");
        }
        return Optional.empty();
    }

    private Optional<String> verificarHorario(LocalDateTime inicioLocal,
            Servico servico,
            HorarioTrabalho horario,
            List<Agendamento> ocupados,
            Instant agora) {
        ZoneId fuso = barbeariaProperties.fusoHorario();
        LocalDateTime fimLocal = inicioLocal.plusMinutes(servico.getDuracaoMinutos());
        Instant inicio = inicioLocal.atZone(fuso).toInstant();
        Instant fim = inicio.plus(Duration.ofMinutes(servico.getDuracaoMinutos()));

        // Antecedência mínima e limite
        Optional<String> motivoJanela = verificarJanela(inicio, agora);
        if (motivoJanela.isPresent()) {
            return motivoJanela;
        }

        // Dentro do expediente
        LocalDate data = inicioLocal.toLocalDate();
        LocalDateTime abertura = data.atTime(horario.getHoraAbertura());
        LocalDateTime fechamento = data.atTime(horario.getHoraFechamento());
        if (inicioLocal.isBefore(abertura) || fimLocal.isAfter(fechamento)) {
            return Optional.of("O barbeiro atende das " + horario.getHoraAbertura()
                    + " às " + horario.getHoraFechamento() + " neste dia.");
        }

        // alinhado à grade de horários (ex.: 09:00, 09:30, 10:00...)
        long minutosDesdeAbertura = Duration.between(abertura, inicioLocal).toMinutes();
        long intervalo = barbeariaProperties.intervaloHorarios().toMinutes();
        boolean alinhado = inicioLocal.getSecond() == 0
                && inicioLocal.getNano() == 0
                && minutosDesdeAbertura % intervalo == 0;
        if (!alinhado) {
            return Optional.of("Escolha um dos horários disponíveis (de "
                    + intervalo + " em " + intervalo + " minutos).");
        }

        // Fora do almoço
        if (horario.getAlmocoInicio() != null) {
            LocalDateTime almocoInicio = data.atTime(horario.getAlmocoInicio());
            LocalDateTime almocoFim = data.atTime(horario.getAlmocoFim());
            if (inicioLocal.isBefore(almocoFim) && fimLocal.isAfter(almocoInicio)) {
                return Optional.of("Este horário coincide com o intervalo de almoço do barbeiro ("
                        + horario.getAlmocoInicio() + " às " + horario.getAlmocoFim() + ").");
            }
        }

        // Conflito com outros agendamentos
        for (Agendamento ocupado : ocupados) {
            if (ocupado.getDataHoraInicio().isBefore(fim) && ocupado.getDataHoraFim().isAfter(inicio)) {
                return Optional.of("Este horário já está ocupado. Escolha outro horário.");
            }
        }

        return Optional.empty();
    }
}