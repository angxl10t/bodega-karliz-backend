package com.bodega.backend.repository;

import com.bodega.backend.entity.TerminalPairingCode;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public interface TerminalPairingCodeRepository extends JpaRepository<TerminalPairingCode, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<TerminalPairingCode> findFirstByCodigoAndUsadoFalseOrderByFechaCreacionDesc(String codigo);

    Optional<TerminalPairingCode> findByCodigoAndUsadoFalse(String codigo);

    List<TerminalPairingCode> findByBodega_IdBodegaAndUsadoFalseAndFechaExpiracionAfter(Long idBodega, OffsetDateTime now);

    void deleteByFechaExpiracionBefore(OffsetDateTime now);
}
