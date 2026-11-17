package com.cafeteria.api.interno.metrica;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/** Consulta de métricas de ventas por sucursal (vista de solo lectura). */
@Service
@RequiredArgsConstructor
public class MetricaService {

    private final MetricaSucursalRepository metricaSucursalRepository;

    /** Tope de filas (una por sucursal y día, las más recientes primero). */
    static final int MAX_FILAS = 1000;

    /** Métricas de una sucursal, o de todas si {@code sucursalId} es null. */
    @Transactional(value = "empleadoTransactionManager", readOnly = true)
    public List<MetricaSucursal> listar(Long sucursalId) {
        if (sucursalId != null) {
            return metricaSucursalRepository.findBySucursalIdOrderByFechaDesc(
                    sucursalId, PageRequest.of(0, MAX_FILAS));
        }
        return metricaSucursalRepository.findAllByOrderByFechaDescSucursalIdAsc(
                PageRequest.of(0, MAX_FILAS));
    }
}
