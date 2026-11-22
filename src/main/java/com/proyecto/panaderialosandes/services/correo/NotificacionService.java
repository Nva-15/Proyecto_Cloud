package com.proyecto.panaderialosandes.services.correo;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.util.HtmlUtils;

import com.proyecto.panaderialosandes.models.DetalleVentas;
import com.proyecto.panaderialosandes.models.EstadoNotificacion;
import com.proyecto.panaderialosandes.models.Notificacion;
import com.proyecto.panaderialosandes.models.NotificacionEvento;
import com.proyecto.panaderialosandes.models.Ventas;
import com.proyecto.panaderialosandes.repositorios.NotificacionRepository;
import com.proyecto.panaderialosandes.services.HoraLocal;
import com.proyecto.panaderialosandes.services.correo.ProveedorCorreo.EventoEntrega;
import com.proyecto.panaderialosandes.services.correo.ProveedorCorreo.ResultadoEnvio;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;

// Comprobantes por correo con procesamiento ASINCRONO y TRAZABILIDAD completa:
//  1. La venta crea la notificacion en su misma transaccion (Transactional Outbox): nunca se pierde.
//  2. Un trabajador en segundo plano la envia: el vendedor no espera al proveedor de correo.
//  3. Varias replicas compiten por los pendientes; una reserva atomica evita envios duplicados.
//  4. Errores temporales -> reintento con espera creciente; errores definitivos -> sin reintento.
//  5. Con Brevo se consulta despues si el correo fue entregado, abierto o rebotado.
@Service
public class NotificacionService {

    private static final Logger logger = LoggerFactory.getLogger(NotificacionService.class);

    public static final String TIPO_COMPROBANTE = "COMPROBANTE";
    static final Set<EstadoNotificacion> LISTAS_PARA_ENVIAR = EnumSet.of(EstadoNotificacion.PENDIENTE,
            EstadoNotificacion.ERROR);
    static final Set<EstadoNotificacion> EN_SEGUIMIENTO = EnumSet.of(EstadoNotificacion.ENVIADO,
            EstadoNotificacion.REBOTE_TEMPORAL, EstadoNotificacion.ENTREGADO);
    private static final Pattern FORMATO_CORREO = Pattern.compile("^[A-Za-z0-9._%+'-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)*\\.[A-Za-z]{2,}$");
    private static final DateTimeFormatter FORMATO_FECHA = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm", Locale.forLanguageTag("es-PE"));

    private final NotificacionRepository repositorio;
    private final TransactionTemplate transaccion;
    private final ProveedorCorreo proveedor;
    private final String instancia;
    private final int maxIntentos;
    private final int horasSeguimiento;
    private final MeterRegistry metricas;
    private final Map<EstadoNotificacion, Long> totalesPorEstado = new EnumMap<>(EstadoNotificacion.class);

    public NotificacionService(NotificacionRepository repositorio, PlatformTransactionManager transacciones,
            List<ProveedorCorreo> proveedores, MeterRegistry metricas,
            @Value("${app.correo.proveedor:auto}") String preferido,
            @Value("${app.correo.max-intentos:6}") int maxIntentos,
            @Value("${app.correo.horas-seguimiento:72}") int horasSeguimiento,
            @Value("${HOSTNAME:local}") String instancia) {
        this.repositorio = repositorio;
        this.transaccion = new TransactionTemplate(transacciones);
        this.proveedor = elegir(proveedores, preferido);
        this.instancia = instancia;
        this.maxIntentos = maxIntentos;
        this.horasSeguimiento = horasSeguimiento;
        this.metricas = metricas;
        for (EstadoNotificacion estado : EstadoNotificacion.values()) {
            totalesPorEstado.put(estado, 0L);
            Gauge.builder("panaderia_correos", totalesPorEstado, m -> m.get(estado))
                    .description("Correos por estado (bandeja de salida)").tag("estado", estado.name())
                    .register(metricas);
        }
        logger.info("Correos: proveedor {}", proveedor == null ? "ninguno (los comprobantes quedan pendientes)"
                : proveedor.nombre());
    }

    // auto: Brevo si tiene API key y remitente; si no, SMTP (Mailpit) si hay host; si no, ninguno
    private static ProveedorCorreo elegir(List<ProveedorCorreo> proveedores, String preferido) {
        String p = preferido == null ? "auto" : preferido.trim().toLowerCase(Locale.ROOT);
        if (p.equals("ninguno")) {
            return null;
        }
        for (String nombre : p.equals("auto") ? List.of("brevo", "smtp") : List.of(p)) {
            for (ProveedorCorreo candidato : proveedores) {
                if (candidato.nombre().equals(nombre) && candidato.estaConfigurado()) {
                    return candidato;
                }
            }
        }
        return null;
    }

    public Optional<String> proveedorActivo() {
        return Optional.ofNullable(proveedor).map(ProveedorCorreo::nombre);
    }

    // ------------------------------------------------------------------ 1. outbox
    // Se llama DENTRO de la transaccion de la venta: si la venta se guarda, la notificacion tambien.
    @Transactional
    public Optional<Notificacion> crearComprobante(Ventas venta, List<DetalleVentas> detalles) {
        if (venta.getCliente_id() == null) {
            return Optional.empty();
        }
        String correo = venta.getCliente_id().getCorreo() == null ? "" : venta.getCliente_id().getCorreo().trim();
        if (correo.isEmpty()) {
            return Optional.empty();
        }
        String clave = "comprobante-venta-" + venta.getId();
        Optional<Notificacion> existente = repositorio.findByClaveIdempotencia(clave);
        if (existente.isPresent()) {
            return existente; // idempotente: la misma venta nunca genera dos comprobantes
        }
        LocalDateTime ahora = HoraLocal.ahora();
        Notificacion n = new Notificacion();
        n.setClaveIdempotencia(clave);
        n.setVenta(venta);
        n.setTipo(TIPO_COMPROBANTE);
        n.setDestinatario(correo);
        n.setNombreDestinatario(venta.getCliente_id().getNombre());
        n.setAsunto("Comprobante de tu compra N.° " + venta.getId() + " · Panadería Los Andes");
        n.setContenidoHtml(PlantillaComprobante.html(venta, detalles));
        n.setCreadaEn(ahora);
        n.setActualizadaEn(ahora);
        if (esCorreoValido(correo)) {
            n.setEstado(EstadoNotificacion.PENDIENTE);
            registrar(n, EstadoNotificacion.PENDIENTE, "Comprobante en la bandeja de salida", ahora, null);
        } else {
            n.setEstado(EstadoNotificacion.DESCARTADO);
            n.setUltimoError("Formato de correo invalido");
            registrar(n, EstadoNotificacion.DESCARTADO, "No se envio: el correo tiene un formato invalido", ahora, null);
        }
        return Optional.of(repositorio.save(n));
    }

    // ------------------------------------------------------------------ 2. envio asincrono
    // lo ejecuta el trabajador en segundo plano; devuelve cuantos correos proceso esta replica
    public int procesarPendientes(int lote) {
        if (proveedor == null) {
            return 0;
        }
        LocalDateTime ahora = HoraLocal.ahora();
        List<Long> ids = repositorio.idsParaEnviar(LISTAS_PARA_ENVIAR, ahora, PageRequest.of(0, lote));
        int procesados = 0;
        for (Long id : ids) {
            if (reservar(id)) {
                enviarReservada(id);
                procesados++;
            }
        }
        return procesados;
    }

    // reserva atomica: solo una replica gana; las demas pasan al siguiente correo
    boolean reservar(Long id) {
        LocalDateTime ahora = HoraLocal.ahora();
        Integer filas = transaccion.execute(s -> repositorio.reservar(id, LISTAS_PARA_ENVIAR, instancia, ahora,
                ahora.plusMinutes(2)));
        return filas != null && filas == 1;
    }

    private void enviarReservada(Long id) {
        Notificacion n = transaccion.execute(s -> repositorio.findById(id).orElse(null));
        if (n == null) {
            return;
        }
        String referencia = n.getClaveIdempotencia();
        // la llamada al proveedor va FUERA de una transaccion: no se bloquea la base de datos mientras espera
        ResultadoEnvio resultado;
        try {
            resultado = proveedor.enviar(new ProveedorCorreo.Correo(n.getDestinatario(), n.getNombreDestinatario(),
                    n.getAsunto(), n.getContenidoHtml(), referencia));
        } catch (RuntimeException e) {
            resultado = ResultadoEnvio.errorTemporal("Error inesperado: " + e.getMessage());
        }
        final ResultadoEnvio r = resultado;
        transaccion.executeWithoutResult(s -> aplicarResultado(id, r));
        Counter.builder("panaderia_correos_envios_total").description("Intentos de envio por resultado")
                .tag("resultado", r.tipo().name()).register(metricas).increment();
        logger.info("Correo {} a {}: {}{}", referencia, ocultar(n.getDestinatario()), r.tipo(),
                r.detalle() == null ? "" : " - " + r.detalle());
    }

    private void aplicarResultado(Long id, ResultadoEnvio r) {
        Notificacion n = repositorio.findById(id).orElseThrow();
        LocalDateTime ahora = HoraLocal.ahora();
        n.setIntentos(n.getIntentos() + 1);
        n.setProveedor(proveedor.nombre());
        n.setReservadaPor(null);
        n.setReservadaHasta(null);
        n.setActualizadaEn(ahora);
        switch (r.tipo()) {
            case ACEPTADO -> {
                n.setMensajeId(r.mensajeId());
                n.setEnviadaEn(ahora);
                n.setUltimoError(null);
                n.setProximoIntento(null);
                if (proveedor.informaEntrega()) {
                    n.setEstado(EstadoNotificacion.ENVIADO);
                    registrar(n, EstadoNotificacion.ENVIADO, "Aceptado por " + proveedor.nombre()
                            + " (intento " + n.getIntentos() + ")", ahora, null);
                } else {
                    n.setEstado(EstadoNotificacion.ENTREGADO);
                    n.setEntregadaEn(ahora);
                    registrar(n, EstadoNotificacion.ENTREGADO, "Entregado por SMTP (intento " + n.getIntentos() + ")",
                            ahora, null);
                }
            }
            case RECHAZADO -> {
                n.setEstado(EstadoNotificacion.RECHAZADO);
                n.setUltimoError(r.detalle());
                n.setProximoIntento(null);
                registrar(n, EstadoNotificacion.RECHAZADO, r.detalle(), ahora, null);
            }
            case ERROR_TEMPORAL -> {
                n.setUltimoError(r.detalle());
                if (n.getIntentos() >= maxIntentos) {
                    n.setEstado(EstadoNotificacion.FALLIDO);
                    n.setProximoIntento(null);
                    registrar(n, EstadoNotificacion.FALLIDO, "Se agotaron los " + maxIntentos + " intentos: " + r.detalle(),
                            ahora, null);
                } else {
                    Duration espera = esperaReintento(n.getIntentos());
                    n.setEstado(EstadoNotificacion.ERROR);
                    n.setProximoIntento(ahora.plus(espera));
                    registrar(n, EstadoNotificacion.ERROR, r.detalle() + " · reintento en " + espera.toSeconds() + " s",
                            ahora, null);
                }
            }
        }
    }

    // espera creciente (backoff exponencial): 30 s, 1 min, 2 min, 4 min... maximo 30 min
    public static Duration esperaReintento(int intentos) {
        long segundos = 30L << Math.min(Math.max(intentos - 1, 0), 10);
        return Duration.ofSeconds(Math.min(segundos, 1800));
    }

    // ------------------------------------------------------------------ 3. seguimiento de entrega
    public int actualizarEntregas(int lote) {
        if (proveedor == null || !proveedor.informaEntrega()) {
            return 0;
        }
        LocalDateTime desde = HoraLocal.ahora().minusHours(horasSeguimiento);
        List<Long> ids = repositorio.idsParaSeguimiento(EN_SEGUIMIENTO, proveedor.nombre(), desde,
                PageRequest.of(0, lote));
        int actualizados = 0;
        for (Long id : ids) {
            String mensajeId = transaccion.execute(s -> repositorio.findById(id).map(Notificacion::getMensajeId).orElse(null));
            if (mensajeId == null) {
                continue;
            }
            List<EventoEntrega> eventos = proveedor.consultarEventos(mensajeId);
            if (!eventos.isEmpty()) {
                Boolean cambio = transaccion.execute(s -> aplicarEventos(id, eventos));
                if (Boolean.TRUE.equals(cambio)) {
                    actualizados++;
                }
            }
        }
        return actualizados;
    }

    boolean aplicarEventos(Long id, Collection<EventoEntrega> eventos) {
        Notificacion n = repositorio.buscarConEventos(id).orElseThrow();
        boolean cambio = false;
        for (EventoEntrega e : eventos) {
            String clave = e.evento() + "@" + e.fecha();
            boolean yaRegistrado = n.getEventos().stream().anyMatch(ev -> clave.equals(ev.getEventoProveedor()));
            if (yaRegistrado) {
                continue;
            }
            registrar(n, e.estado(), e.detalle(), e.fecha(), clave);
            cambio = true;
            if (e.estado() == EstadoNotificacion.ENTREGADO && n.getEntregadaEn() == null) {
                n.setEntregadaEn(e.fecha());
            }
            if (e.estado() == EstadoNotificacion.ABIERTO && n.getAbiertaEn() == null) {
                n.setAbiertaEn(e.fecha());
                if (n.getEntregadaEn() == null) {
                    n.setEntregadaEn(e.fecha());
                }
            }
            if (prioridad(e.estado()) > prioridad(n.getEstado())) {
                n.setEstado(e.estado());
                if (e.estado().isProblema()) {
                    n.setUltimoError(e.detalle());
                }
            }
        }
        if (cambio) {
            n.setActualizadaEn(HoraLocal.ahora());
        }
        return cambio;
    }

    // el estado solo avanza: enviado < rebote temporal < entregado < abierto < problema definitivo
    private static int prioridad(EstadoNotificacion estado) {
        return switch (estado) {
            case ENVIADO -> 1;
            case REBOTE_TEMPORAL -> 2;
            case ENTREGADO -> 3;
            case ABIERTO -> 4;
            case REBOTADO, BLOQUEADO, RECHAZADO, FALLIDO -> 5;
            default -> 0;
        };
    }

    // ------------------------------------------------------------------ 4. administracion
    @Transactional
    public Notificacion reenviar(Long id, String nuevoCorreo, String usuario) {
        Notificacion n = repositorio.buscarConEventos(id)
                .orElseThrow(() -> new IllegalArgumentException("No existe la notificacion " + id));
        LocalDateTime ahora = HoraLocal.ahora();
        String detalle = "Reenvio solicitado por " + usuario;
        if (nuevoCorreo != null && !nuevoCorreo.isBlank()) {
            String correo = nuevoCorreo.trim();
            if (!esCorreoValido(correo)) {
                throw new IllegalArgumentException("El correo " + correo + " no tiene un formato valido");
            }
            if (!correo.equalsIgnoreCase(n.getDestinatario())) {
                detalle += " · correo corregido de " + ocultar(n.getDestinatario()) + " a " + ocultar(correo);
                n.setDestinatario(correo);
                if (n.getVenta() != null && n.getVenta().getCliente_id() != null) {
                    n.getVenta().getCliente_id().setCorreo(correo); // tambien se corrige en el cliente
                }
            }
        }
        n.setEstado(EstadoNotificacion.PENDIENTE);
        n.setIntentos(0);
        n.setProximoIntento(null);
        n.setUltimoError(null);
        n.setMensajeId(null);
        n.setEnviadaEn(null);
        n.setEntregadaEn(null);
        n.setAbiertaEn(null);
        n.setActualizadaEn(ahora);
        registrar(n, EstadoNotificacion.PENDIENTE, detalle, ahora, null);
        return n;
    }

    @Transactional(readOnly = true)
    public Page<Notificacion> listar(EstadoNotificacion estado, int pagina, int tamano) {
        PageRequest orden = PageRequest.of(Math.max(pagina, 0), tamano, Sort.by(Sort.Direction.DESC, "id"));
        return estado == null ? repositorio.listarTodas(orden) : repositorio.findByEstadoIn(EnumSet.of(estado), orden);
    }

    @Transactional(readOnly = true)
    public Optional<Notificacion> detalle(Long id) {
        return repositorio.buscarConEventos(id);
    }

    @Transactional(readOnly = true)
    public Map<EstadoNotificacion, Long> resumen() {
        Map<EstadoNotificacion, Long> totales = new EnumMap<>(EstadoNotificacion.class);
        for (EstadoNotificacion e : EstadoNotificacion.values()) {
            totales.put(e, 0L);
        }
        for (Object[] fila : repositorio.contarPorEstado()) {
            totales.put((EstadoNotificacion) fila[0], (Long) fila[1]);
        }
        return totales;
    }

    // actualiza los indicadores de Prometheus (cada 15 s; no en cada lectura de metricas)
    public void refrescarMetricas() {
        Map<EstadoNotificacion, Long> totales = resumen();
        synchronized (totalesPorEstado) {
            totalesPorEstado.putAll(totales);
        }
    }

    // ------------------------------------------------------------------ utilidades
    public static boolean esCorreoValido(String correo) {
        return correo != null && correo.length() <= 254 && FORMATO_CORREO.matcher(correo).matches();
    }

    // datos personales: en los logs nunca se escribe el correo completo (ju***@gmail.com)
    public static String ocultar(String correo) {
        if (correo == null || !correo.contains("@")) {
            return "***";
        }
        int arroba = correo.indexOf('@');
        String usuario = correo.substring(0, arroba);
        return (usuario.length() <= 2 ? usuario.charAt(0) + "*" : usuario.substring(0, 2) + "***") + correo.substring(arroba);
    }

    private static void registrar(Notificacion n, EstadoNotificacion estado, String detalle, LocalDateTime fecha,
            String eventoProveedor) {
        NotificacionEvento e = new NotificacionEvento();
        e.setNotificacion(n);
        e.setEstado(estado);
        e.setDetalle(detalle == null ? null : detalle.length() > 500 ? detalle.substring(0, 500) : detalle);
        e.setFecha(fecha);
        e.setEventoProveedor(eventoProveedor);
        n.getEventos().add(e);
    }

    // ------------------------------------------------------------------ plantilla del correo
    static final class PlantillaComprobante {

        private PlantillaComprobante() {
        }

        static String html(Ventas venta, List<DetalleVentas> detalles) {
            StringBuilder filas = new StringBuilder();
            for (DetalleVentas d : detalles) {
                double precio = d.getCantidad() == 0 ? 0 : d.getSubtotal() / d.getCantidad();
                filas.append("<tr>")
                        .append(celda(e(d.getProducto_id().getNombre()), "left"))
                        .append(celda(String.valueOf(d.getCantidad()), "center"))
                        .append(celda(soles(precio), "right"))
                        .append(celda(soles(d.getSubtotal()), "right"))
                        .append("</tr>");
            }
            String fecha = venta.getFecha() == null ? HoraLocal.ahora().format(FORMATO_FECHA)
                    : venta.getFecha().toInstant().atZone(ZoneId.systemDefault()).withZoneSameInstant(HoraLocal.ZONA)
                            .format(FORMATO_FECHA);
            String cliente = venta.getCliente_id() == null ? "" : e(venta.getCliente_id().getNombre());
            String vendedor = venta.getUsuario_id() == null ? "" : e(venta.getUsuario_id().getNombre());
            return """
                    <div style="font-family:Arial,Helvetica,sans-serif;max-width:560px;margin:auto;color:#3B2512">
                      <div style="background:#5A3921;color:#fff;padding:18px 22px;border-radius:12px 12px 0 0">
                        <div style="font-size:20px;font-weight:bold">Panadería Los Andes</div>
                        <div style="color:#F6E7C8;font-size:13px">Comprobante de compra</div>
                      </div>
                      <div style="border:1px solid #eadfce;border-top:0;padding:18px 22px;border-radius:0 0 12px 12px">
                        <p style="margin:0 0 12px">Hola <b>%s</b>, gracias por tu compra. Este es el detalle:</p>
                        <table style="width:100%%;font-size:13px;margin-bottom:10px">
                          <tr><td><b>N.° de venta:</b> %d</td><td style="text-align:right"><b>Fecha:</b> %s</td></tr>
                          <tr><td colspan="2"><b>Atendido por:</b> %s</td></tr>
                        </table>
                        <table style="width:100%%;border-collapse:collapse;font-size:13px">
                          <tr style="background:#F6E7C8">%s%s%s%s</tr>
                          %s
                          <tr><td colspan="3" style="padding:8px;text-align:right;font-weight:bold;border-top:2px solid #5A3921">TOTAL</td>
                              <td style="padding:8px;text-align:right;font-weight:bold;border-top:2px solid #5A3921">%s</td></tr>
                        </table>
                        <p style="font-size:12px;color:#7A6656;margin:16px 0 0">Este correo se generó automáticamente.
                          Si tienes alguna consulta, acércate a nuestra tienda.</p>
                      </div>
                    </div>
                    """.formatted(cliente, venta.getId(), fecha, vendedor,
                    cabecera("Producto", "left"), cabecera("Cant.", "center"), cabecera("Precio", "right"),
                    cabecera("Subtotal", "right"), filas, soles(venta.getTotal()));
        }

        private static String cabecera(String texto, String alineacion) {
            return "<th style=\"padding:8px;text-align:" + alineacion + "\">" + texto + "</th>";
        }

        private static String celda(String texto, String alineacion) {
            return "<td style=\"padding:8px;text-align:" + alineacion + ";border-bottom:1px solid #eee4d8\">" + texto + "</td>";
        }

        private static String soles(double monto) {
            return String.format(Locale.US, "S/ %.2f", monto);
        }

        private static String e(String texto) {
            return texto == null ? "" : HtmlUtils.htmlEscape(texto, "UTF-8");
        }
    }
}
