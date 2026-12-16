package com.barbeariaoliveira.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

import com.barbeariaoliveira.entity.PushInscricao;

public interface PushInscricaoRepository extends JpaRepository<PushInscricao, Long> {

    Optional<PushInscricao> findByEndpoint(String endpoint);

    List<PushInscricao> findByTelefoneCliente(String telefoneCliente);
}
