package com.proyecto.panaderialosandes.repositorios;

import com.proyecto.panaderialosandes.models.DetalleVentas;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DetalleVentaRepository extends JpaRepository<DetalleVentas, Integer> {

    @org.springframework.data.jpa.repository.Query("select d from DetalleVentas d join fetch d.producto_id where d.venta_id.id in :ventas")
    java.util.List<DetalleVentas> deLasVentas(@org.springframework.data.repository.query.Param("ventas") java.util.Collection<Integer> ventas);
}