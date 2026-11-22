package com.proyecto.panaderialosandes.repositorios;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import com.proyecto.panaderialosandes.models.Ventas;

public interface VentaRepository extends JpaRepository<Ventas, Integer>{

    // compras de un cliente (mas recientes primero) para el asistente de IA
    @org.springframework.data.jpa.repository.Query("select v from Ventas v where v.cliente_id.id = :clienteId order by v.fecha desc, v.id desc")
    java.util.List<Ventas> comprasDelCliente(@org.springframework.data.repository.query.Param("clienteId") int clienteId);

    // cantidad de ventas de un dia (misma regla de fecha que el reporte de ventas)
    @Query(value = "SELECT COUNT(*) FROM ventas WHERE DATE(fecha) = :fecha", nativeQuery = true)
    long contarDelDia(@Param("fecha") String fecha);
}
