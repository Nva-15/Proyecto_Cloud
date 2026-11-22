package com.proyecto.panaderialosandes.cloud;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

import com.proyecto.panaderialosandes.models.Clientes;
import com.proyecto.panaderialosandes.models.EstadoNotificacion;
import com.proyecto.panaderialosandes.models.Notificacion;
import com.proyecto.panaderialosandes.models.Productos;
import com.proyecto.panaderialosandes.models.Usuarios;
import com.proyecto.panaderialosandes.repositorios.CategoriaRepository;
import com.proyecto.panaderialosandes.repositorios.ClienteRepository;
import com.proyecto.panaderialosandes.repositorios.NotificacionRepository;
import com.proyecto.panaderialosandes.repositorios.ProductoRepository;
import com.proyecto.panaderialosandes.repositorios.UsuarioRepository;
import com.proyecto.panaderialosandes.services.HoraLocal;
import com.proyecto.panaderialosandes.services.correo.NotificacionService;
import com.proyecto.panaderialosandes.services.correo.ProveedorCorreo;

// Comprobantes por correo: outbox en la transaccion de la venta, envio asincrono, reintentos,
// reserva atomica entre replicas, seguimiento de entrega y trazabilidad (con un proveedor simulado).
@SpringBootTest(properties = "app.correo.proveedor=falso")
@AutoConfigureMockMvc
@Import(ComprobantesPorCorreoTest.Configuracion.class)
class ComprobantesPorCorreoTest {

    // proveedor de correo simulado: se le programan las respuestas y registra lo que se le envio
    static class ProveedorFalso implements ProveedorCorreo {
        final Deque<ResultadoEnvio> respuestas = new ArrayDeque<>();
        final List<Correo> enviados = new ArrayList<>();
        List<EventoEntrega> eventos = List.of();

        @Override public String nombre() { return "falso"; }
        @Override public boolean estaConfigurado() { return true; }
        @Override public boolean informaEntrega() { return true; }
        @Override public ResultadoEnvio enviar(Correo correo) {
            enviados.add(correo);
            return respuestas.isEmpty() ? ResultadoEnvio.aceptado("<msg-" + enviados.size() + "@prueba>") : respuestas.poll();
        }
        @Override public List<EventoEntrega> consultarEventos(String mensajeId) { return eventos; }
    }

    @TestConfiguration
    static class Configuracion {
        @Bean
        ProveedorFalso proveedorFalso() {
            return new ProveedorFalso();
        }
    }

    @Autowired private MockMvc mockMvc;
    @Autowired private NotificacionService servicio;
    @Autowired private NotificacionRepository notificaciones;
    @Autowired private ProveedorFalso proveedor;
    @Autowired private ProductoRepository productos;
    @Autowired private CategoriaRepository categorias;
    @Autowired private ClienteRepository clientes;
    @Autowired private UsuarioRepository usuarios;
    @Autowired private PlatformTransactionManager transacciones;

    private Productos pan;

    @BeforeEach
    void preparar() {
        proveedor.respuestas.clear();
        proveedor.enviados.clear();
        proveedor.eventos = List.of();
        notificaciones.deleteAll();
        Productos p = new Productos();
        p.setNombre("Pan <francés>");
        p.setCategoria_id(categorias.findAll().get(0));
        p.setCantidad(500);
        p.setPrecio(0.30);
        p.setUnidad("unidad");
        pan = productos.save(p);
    }

    @AfterEach
    void limpiar() {
        notificaciones.deleteAll();
    }

    private Notificacion vender(String correo, Boolean enviarComprobante) throws Exception {
        return vender(correo, enviarComprobante, usuarios.findByUsername("admin").orElseThrow());
    }

    private Notificacion vender(String correo, Boolean enviarComprobante, Usuarios vendedor) throws Exception {
        Clientes c = new Clientes();
        c.setNombre("Cliente Correo");
        c.setDni(String.valueOf(10000000 + (int) (Math.random() * 8999999)));
        c.setCorreo(correo);
        c = clientes.save(c);
        String venta = """
                {"cliente_id": {"id": %d}, "detalles": [{"producto_id": {"id": %d}, "cantidad": 4, "subtotal": 1.2}],
                 "total": 1.2 %s}
                """.formatted(c.getId(), pan.getId(), enviarComprobante == null ? "" : ", \"enviarComprobante\": " + enviarComprobante);
        mockMvc.perform(post("/venta").with(user(vendedor)).contentType(MediaType.APPLICATION_JSON).content(venta))
                .andExpect(status().isOk());
        return notificaciones.findAll().stream().reduce((a, b) -> b).orElse(null);
    }

    private Notificacion recargar(Long id) {
        return new TransactionTemplate(transacciones).execute(s -> {
            Notificacion n = notificaciones.buscarConEventos(id).orElseThrow();
            n.getEventos().size();
            return n;
        });
    }

    @Test
    void laVentaDejaElComprobantePendienteSinEsperarAlProveedor() throws Exception {
        Notificacion n = vender("cliente@gmail.com", null);
        assertNotNull(n);
        assertEquals(EstadoNotificacion.PENDIENTE, n.getEstado());
        assertTrue(n.getClaveIdempotencia().startsWith("comprobante-venta-"));
        assertTrue(proveedor.enviados.isEmpty(), "la venta no debe llamar al proveedor de correo");
        // el HTML escapa los datos: un nombre de producto no puede inyectar etiquetas
        assertTrue(n.getContenidoHtml().contains("Pan &lt;francés&gt;"));
        assertTrue(n.getContenidoHtml().contains("S/ 1.20"));
    }

    @Test
    void elComprobanteMuestraAlCajeroQueVendioConSuNombreActual() throws Exception {
        Usuarios cajera = usuarios.findByUsername("lucia").orElseGet(() -> {
            Usuarios u = new Usuarios();
            u.setUsername("lucia");
            u.setNombre("Lucía Cajera");
            u.setPassword("x");
            u.setRol("VENDEDOR");
            u.setEstado("activo");
            return usuarios.save(u);
        });
        // el administrador le cambia el nombre mientras ella tiene la sesion abierta (la sesion guarda el viejo)
        Usuarios enBaseDeDatos = usuarios.findById(cajera.getId()).orElseThrow();
        enBaseDeDatos.setNombre("Lucía Ramos");
        usuarios.save(enBaseDeDatos);

        Notificacion n = vender("cliente@gmail.com", true, cajera);
        assertTrue(n.getContenidoHtml().contains("<b>Atendido por:</b> Lucía Ramos"), "debe mostrar a la cajera");
        assertFalse(n.getContenidoHtml().contains("Administrador"));
    }

    @Test
    void sinLaCasillaMarcadaNoSeCreaComprobante() throws Exception {
        assertEquals(null, vender("cliente@gmail.com", false));
    }

    @Test
    void elTrabajadorEnviaYLuegoRegistraEntregaYAperturaSinDuplicarEventos() throws Exception {
        Long id = vender("cliente@gmail.com", true).getId();
        assertEquals(1, servicio.procesarPendientes(10));
        Notificacion n = recargar(id);
        assertEquals(EstadoNotificacion.ENVIADO, n.getEstado());
        assertEquals("<msg-1@prueba>", n.getMensajeId());
        assertEquals(1, n.getIntentos());

        var ahora = HoraLocal.ahora();
        proveedor.eventos = List.of(
                new ProveedorCorreo.EventoEntrega("delivered", EstadoNotificacion.ENTREGADO, ahora, "Entregado"),
                new ProveedorCorreo.EventoEntrega("opened", EstadoNotificacion.ABIERTO, ahora.plusMinutes(3), "Abierto"));
        assertEquals(1, servicio.actualizarEntregas(10));
        assertEquals(0, servicio.actualizarEntregas(10), "los mismos eventos no se registran dos veces");
        n = recargar(id);
        assertEquals(EstadoNotificacion.ABIERTO, n.getEstado());
        assertNotNull(n.getEntregadaEn());
        assertNotNull(n.getAbiertaEn());
        assertEquals(4, n.getEventos().size()); // pendiente, enviado, entregado, abierto
    }

    @Test
    void unRebotedefinitivoQuedaRegistradoConSuMotivo() throws Exception {
        Long id = vender("noexiste123@gmail.com", true).getId();
        servicio.procesarPendientes(10);
        proveedor.eventos = List.of(new ProveedorCorreo.EventoEntrega("hardBounces", EstadoNotificacion.REBOTADO,
                HoraLocal.ahora(), "Rebote definitivo: user unknown"));
        servicio.actualizarEntregas(10);
        Notificacion n = recargar(id);
        assertEquals(EstadoNotificacion.REBOTADO, n.getEstado());
        assertTrue(n.getUltimoError().contains("user unknown"));
    }

    @Test
    void unErrorTemporalSeReintentaMasTardeYAlAgotarIntentosQuedaFallido() throws Exception {
        Long id = vender("cliente@gmail.com", true).getId();
        proveedor.respuestas.add(ProveedorCorreo.ResultadoEnvio.errorTemporal("Brevo HTTP 503"));
        servicio.procesarPendientes(10);
        Notificacion n = recargar(id);
        assertEquals(EstadoNotificacion.ERROR, n.getEstado());
        assertTrue(n.getProximoIntento().isAfter(HoraLocal.ahora()));
        assertEquals(0, servicio.procesarPendientes(10), "no se reintenta antes de tiempo");

        // simula que ya se hicieron 5 intentos y que el reintento ya toca
        Notificacion editada = notificaciones.findById(id).orElseThrow();
        editada.setIntentos(5);
        editada.setProximoIntento(HoraLocal.ahora().minusSeconds(1));
        notificaciones.save(editada);
        proveedor.respuestas.add(ProveedorCorreo.ResultadoEnvio.errorTemporal("Brevo HTTP 503"));
        servicio.procesarPendientes(10);
        assertEquals(EstadoNotificacion.FALLIDO, recargar(id).getEstado());
    }

    @Test
    void unRechazoDelProveedorNoSeReintenta() throws Exception {
        Long id = vender("cliente@gmail.com", true).getId();
        proveedor.respuestas.add(ProveedorCorreo.ResultadoEnvio.rechazado("Brevo HTTP 400: email is not valid"));
        servicio.procesarPendientes(10);
        assertEquals(EstadoNotificacion.RECHAZADO, recargar(id).getEstado());
        assertEquals(0, servicio.procesarPendientes(10));
    }

    @Test
    void unCorreoConFormatoInvalidoSeDescartaSinGastarUnEnvio() throws Exception {
        Long id = vender("cliente@@gmail", true).getId();
        assertEquals(EstadoNotificacion.DESCARTADO, recargar(id).getEstado());
        servicio.procesarPendientes(10);
        assertTrue(proveedor.enviados.isEmpty());
    }

    @Test
    void soloUnaReplicaLograReservarCadaCorreo() throws Exception {
        Long id = vender("cliente@gmail.com", true).getId();
        // dos replicas intentan reservar el mismo correo: solo la primera lo consigue
        assertEquals(1, reservar(id));
        assertEquals(0, reservar(id));
    }

    private int reservar(Long id) {
        var ahora = HoraLocal.ahora();
        return new TransactionTemplate(transacciones).execute(s -> notificaciones.reservar(id,
                java.util.EnumSet.of(EstadoNotificacion.PENDIENTE, EstadoNotificacion.ERROR), "replica-x", ahora,
                ahora.plusMinutes(2)));
    }

    @Test
    void laMismaVentaNuncaGeneraDosComprobantes() throws Exception {
        Notificacion n = vender("cliente@gmail.com", true);
        var segunda = new TransactionTemplate(transacciones).execute(s -> servicio.crearComprobante(
                notificaciones.buscarConEventos(n.getId()).orElseThrow().getVenta(), List.of()));
        assertEquals(n.getId(), segunda.orElseThrow().getId());
        assertEquals(1, notificaciones.count());
    }

    @Test
    void reenviarConCorreoCorregidoVuelveAPendienteYConservaElHistorial() throws Exception {
        Long id = vender("mal@gmial.com", true).getId();
        servicio.procesarPendientes(10);
        assertThrows(IllegalArgumentException.class, () -> servicio.reenviar(id, "sin-arroba", "admin"));
        servicio.reenviar(id, "bien@gmail.com", "admin");
        Notificacion n = recargar(id);
        assertEquals(EstadoNotificacion.PENDIENTE, n.getEstado());
        assertEquals("bien@gmail.com", n.getDestinatario());
        assertEquals(0, n.getIntentos());
        assertTrue(n.getEventos().size() >= 3);
        assertTrue(n.getEventos().get(n.getEventos().size() - 1).getDetalle().contains("correo corregido"));
        servicio.procesarPendientes(10);
        assertEquals("bien@gmail.com", proveedor.enviados.get(proveedor.enviados.size() - 1).destinatario());
    }

    @Test
    void laPantallaDeNotificacionesEsSoloParaElAdministrador() throws Exception {
        Long id = vender("cliente@gmail.com", true).getId();
        mockMvc.perform(get("/principal/notificaciones").param("ver", String.valueOf(id)).with(user("admin").roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Línea de tiempo")))
                .andExpect(content().string(containsString("cliente@gmail.com")))
                .andExpect(content().string(containsString("Proveedor: falso")));
        mockMvc.perform(get("/principal/notificaciones").with(user("vende").roles("VENDEDOR")))
                .andExpect(status().isForbidden());
    }

    @Test
    void utilidades() {
        assertEquals(Duration.ofSeconds(30), NotificacionService.esperaReintento(1));
        assertEquals(Duration.ofSeconds(60), NotificacionService.esperaReintento(2));
        assertEquals(Duration.ofMinutes(30), NotificacionService.esperaReintento(20));
        assertEquals("cl***@gmail.com", NotificacionService.ocultar("cliente@gmail.com"));
        assertTrue(NotificacionService.esCorreoValido("ana.perez+tienda@utp.edu.pe"));
        assertFalse(NotificacionService.esCorreoValido("ana@gmail"));
        assertFalse(NotificacionService.esCorreoValido("ana@@gmail.com"));
    }
}
