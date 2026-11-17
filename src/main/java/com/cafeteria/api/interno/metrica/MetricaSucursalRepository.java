package com.cafeteria.api.interno.metrica;

import org.springframework.data.jpa.repository.JpaRepository;

import org.springframework.data.domain.Pageable;

import java.util.List;

public interface MetricaSucursalRepository extends JpaRepository<MetricaSucursal, MetricaSucursalId> {

    List<MetricaSucursal> findAllByOrderByFechaDescSucursalIdAsc(Pageable limite);

    List<MetricaSucursal> findBySucursalIdOrderByFechaDesc(Long sucursalId, Pageable limite);
}
