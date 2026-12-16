-- Notificações do site (Web Push): navegadores inscritos para receber lembretes
CREATE TABLE push_inscricao (
    id               BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    endpoint         VARCHAR(1000) NOT NULL,
    p256dh           VARCHAR(200)  NOT NULL,
    auth             VARCHAR(100)  NOT NULL,
    telefone_cliente VARCHAR(20)   NOT NULL,
    criado_em        TIMESTAMPTZ   NOT NULL DEFAULT now(),
    CONSTRAINT uk_push_inscricao_endpoint UNIQUE (endpoint)
);

CREATE INDEX idx_push_inscricao_telefone ON push_inscricao (telefone_cliente);

-- Controle dos lembretes já enviados (para não mandar duas vezes)
ALTER TABLE agendamento
    ADD COLUMN lembrete_24h_enviado BOOLEAN NOT NULL DEFAULT false,
    ADD COLUMN lembrete_2h_enviado  BOOLEAN NOT NULL DEFAULT false;
