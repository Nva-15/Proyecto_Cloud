package com.proyecto.panaderialosandes.repositorios;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.proyecto.panaderialosandes.models.EstadoNotificacion;
import com.proyecto.panaderialosandes.models.Notificacion;

public interface NotificacionRepository extends JpaRepository<Notificacion, Long> {

    Optional<Notificacion> findByClaveIdempotencia(String claveIdempotencia);

    // candidatas a enviar: pendientes o con error cuyo reintento ya toca, y reservas vencidas
    // (la replica que la tenia se cayo a mitad del envio)
    @Query("""
            select n.id from Notificacion n
            where (n.estado in :listas and (n.proximoIntento is null or n.proximoIntento <= :ahora))
               or (n.estado = com.proyecto.panaderialosandes.models.EstadoNotificacion.ENVIANDO and n.reservadaHasta < :ahora)
            order by n.id""")
    List<Long> idsParaEnviar(@Param("listas") Collection<EstadoNotificacion> listas,
            @Param("ahora") LocalDateTime ahora, Pageable limite);

    // RESERVA ATOMICA: solo una replica logra cambiar la fila a ENVIANDO (devuelve 1); las demas reciben 0.
    // Asi varias replicas trabajan en paralelo sin enviar el mismo correo dos veces (consumidores competidores).
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
            update Notificacion n
               set n.estado = com.proyecto.panaderialosandes.models.EstadoNotificacion.ENVIANDO,
                   n.reservadaPor = :instancia, n.reservadaHasta = :hasta, n.actualizadaEn = :ahora
             where n.id = :id
               and ((n.estado in :listas and (n.proximoIntento is null or n.proximoIntento <= :ahora))
                 or (n.estado = com.proyecto.panaderialosandes.models.EstadoNotificacion.ENVIANDO and n.reservadaHasta < :ahora))""")
    int reservar(@Param("id") Long id, @Param("listas") Collection<EstadoNotificacion> listas,
            @Param("instancia") String instancia, @Param("ahora") LocalDateTime ahora,
            @Param("hasta") LocalDateTime hasta);

    // enviados por el proveedor cuyo resultado de entrega aun se debe consultar
    @Query("""
            select n.id from Notificacion n
            where n.estado in :estados and n.mensajeId is not null and n.proveedor = :proveedor
              and n.enviadaEn >= :desde
            order by n.enviadaEn""")
    List<Long> idsParaSeguimiento(@Param("estados") Collection<EstadoNotificacion> estados,
            @Param("proveedor") String proveedor, @Param("desde") LocalDateTime desde, Pageable limite);

    @EntityGraph(attributePaths = { "venta", "venta.cliente_id" })
    Page<Notificacion> findByEstadoIn(Collection<EstadoNotificacion> estados, Pageable pagina);

    @EntityGraph(attributePaths = { "venta", "venta.cliente_id" })
    @Query("select n from Notificacion n")
    Page<Notificacion> listarTodas(Pageable pagina);

    @EntityGraph(attributePaths = { "eventos", "venta" })
    @Query("select n from Notificacion n where n.id = :id")
    Optional<Notificacion> buscarConEventos(@Param("id") Long id);

    @Query("select n.estado, count(n) from Notificacion n group by n.estado")
    List<Object[]> contarPorEstado();
}
