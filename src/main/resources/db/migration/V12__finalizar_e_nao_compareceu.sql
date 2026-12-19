-- Etapa 1: o barbeiro marca "Finalizar atendimento" ou "Não compareceu".
-- PENDENTE = o horário acabou e ainda não foi marcado.
ALTER TABLE agendamento DROP CONSTRAINT IF EXISTS ck_agendamento_status;
ALTER TABLE agendamento ADD CONSTRAINT ck_agendamento_status
    CHECK (status IN ('AGENDADO', 'CONFIRMADO', 'EM_ANDAMENTO', 'PENDENTE', 'CONCLUIDO', 'NAO_COMPARECEU', 'CANCELADO'));

-- Quando e quem marcou (base para o selo do cartão fidelidade)
ALTER TABLE agendamento
    ADD COLUMN marcado_em     TIMESTAMPTZ,
    ADD COLUMN marcado_por_id BIGINT,
    ADD CONSTRAINT fk_agendamento_marcado_por FOREIGN KEY (marcado_por_id) REFERENCES usuario (id);

-- Contar faltas por cliente e achar pendentes rápido
CREATE INDEX ix_agendamento_telefone_status ON agendamento (telefone_cliente, status);
CREATE INDEX ix_agendamento_status_inicio ON agendamento (status, data_hora_inicio);
