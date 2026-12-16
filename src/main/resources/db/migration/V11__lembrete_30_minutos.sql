-- Lembretes passaram de (1 dia, 2 horas) para (2 horas, 30 minutos) antes do horário
ALTER TABLE agendamento RENAME COLUMN lembrete_2h_enviado TO lembrete_30m_enviado;
ALTER TABLE agendamento RENAME COLUMN lembrete_24h_enviado TO lembrete_2h_enviado;
