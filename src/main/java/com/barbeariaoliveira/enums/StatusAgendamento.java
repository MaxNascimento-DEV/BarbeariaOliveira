package com.barbeariaoliveira.enums;

import java.util.EnumSet;
import java.util.Set;

public enum StatusAgendamento {
    AGENDADO,
    CONFIRMADO,
    EM_ANDAMENTO,
    PENDENTE,        // o horário acabou e o barbeiro ainda não marcou se o cliente veio
    CONCLUIDO,       // "Finalizado": o barbeiro marcou que atendeu
    NAO_COMPARECEU,  // o barbeiro marcou que o cliente não veio
    CANCELADO;


    public static final Set<StatusAgendamento> ATIVOS =
    EnumSet.of(AGENDADO, CONFIRMADO, EM_ANDAMENTO);

    /** Podem receber "Finalizar atendimento" ou "Não compareceu" (depois que o horário começa). */
    public static final Set<StatusAgendamento> MARCAVEIS =
    EnumSet.of(CONFIRMADO, EM_ANDAMENTO, PENDENTE);

    /** Resultado marcado pelo barbeiro (dá para desfazer no mesmo dia). */
    public static final Set<StatusAgendamento> MARCADOS =
    EnumSet.of(CONCLUIDO, NAO_COMPARECEU);

    public boolean podeMudarPara(StatusAgendamento novo) {
        return switch (this) {
            case AGENDADO       -> Set.of(CONFIRMADO, CANCELADO).contains(novo);
            case CONFIRMADO     -> Set.of(EM_ANDAMENTO, CANCELADO, CONCLUIDO, NAO_COMPARECEU).contains(novo);
            case EM_ANDAMENTO   -> Set.of(PENDENTE, CANCELADO, CONCLUIDO, NAO_COMPARECEU).contains(novo);
            case PENDENTE       -> Set.of(CONCLUIDO, NAO_COMPARECEU).contains(novo);
            case CONCLUIDO, NAO_COMPARECEU -> novo == PENDENTE; // desfazer a marcação
            case CANCELADO      -> false;
        };
    }
}
