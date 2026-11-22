package com.proyecto.panaderialosandes.services;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.proyecto.panaderialosandes.models.Clientes;
import com.proyecto.panaderialosandes.models.DetalleVentas;
import com.proyecto.panaderialosandes.models.EstadoNotificacion;
import com.proyecto.panaderialosandes.models.Notificacion;
import com.proyecto.panaderialosandes.models.Productos;
import com.proyecto.panaderialosandes.models.Ventas;
import com.proyecto.panaderialosandes.repositorios.CategoriaRepository;
import com.proyecto.panaderialosandes.repositorios.ClienteRepository;
import com.proyecto.panaderialosandes.repositorios.DetalleVentaRepository;
import com.proyecto.panaderialosandes.repositorios.NotificacionRepository;
import com.proyecto.panaderialosandes.repositorios.ProductoRepository;
import com.proyecto.panaderialosandes.repositorios.UsuarioRepository;
import com.proyecto.panaderialosandes.repositorios.VentaRepository;

// herramienta consultar_cliente del asistente: solo ADMIN, por DNI exacto y con datos personales minimos
@SpringBootTest
class ConsultaClienteAsistenteTest {

    @Autowired private HerramientasAsistente herramientas;
    @Autowired private ClienteRepository clientes;
    @Autowired private VentaRepository ventas;
    @Autowired private DetalleVentaRepository detalles;
    @Autowired private ProductoRepository productos;
    @Autowired private CategoriaRepository categorias;
    @Autowired private UsuarioRepository usuarios;
    @Autowired private NotificacionRepository notificaciones;

    private Clientes cliente;

    @BeforeEach
    void preparar() {
        notificaciones.deleteAll();
        detalles.deleteAll();
        ventas.deleteAll();
        clientes.deleteAll();
        Productos pan = producto("Pan de yema consulta", 0.50);
        Productos torta = producto("Torta helada consulta", 40.0);
        Clientes c = new Clientes();
        c.setNombre("Rosa Huamán");
        c.setDni("70000001");
        c.setCorreo("rosa.privado@gmail.com");
        c.setTelefono("987654321");
        c.setDireccion("Jr. Secreto 456");
        cliente = clientes.save(c);
        Ventas hoy = venta(LocalDate.now(HoraLocal.ZONA), 45.0, new Object[] { pan, 10 }, new Object[] { torta, 1 });
        venta(LocalDate.now(HoraLocal.ZONA).minusDays(40), 2.5, new Object[] { pan, 5 });
        Notificacion n = new Notificacion();
        n.setClaveIdempotencia("comprobante-venta-" + hoy.getId());
        n.setVenta(hoy);
        n.setTipo("COMPROBANTE");
        n.setDestinatario("rosa.privado@gmail.com");
        n.setAsunto("Comprobante");
        n.setContenidoHtml("<p/>");
        n.setEstado(EstadoNotificacion.ENTREGADO);
        n.setCreadaEn(HoraLocal.ahora());
        notificaciones.save(n);
    }

    @AfterEach
    void limpiar() {
        SecurityContextHolder.clearContext();
        notificaciones.deleteAll();
        detalles.deleteAll();
        ventas.deleteAll();
        clientes.deleteAll();
    }

    private Productos producto(String nombre, double precio) {
        Productos p = new Productos();
        p.setNombre(nombre);
        p.setCategoria_id(categorias.findAll().get(0));
        p.setCantidad(100);
        p.setPrecio(precio);
        p.setUnidad("unidad");
        return productos.save(p);
    }

    private Ventas venta(LocalDate dia, double total, Object[]... items) {
        Ventas v = new Ventas();
        v.setCliente_id(cliente);
        v.setUsuario_id(usuarios.findByUsername("admin").orElseThrow());
        v.setFecha(Date.from(dia.atTime(10, 30).atZone(HoraLocal.ZONA).toInstant()));
        v.setTotal(total);
        v = ventas.save(v);
        for (Object[] item : items) {
            Productos p = (Productos) item[0];
            int cantidad = (int) item[1];
            DetalleVentas d = new DetalleVentas();
            d.setVenta_id(v);
            d.setProducto_id(p);
            d.setCantidad(cantidad);
            d.setSubtotal(p.getPrecio() * cantidad);
            detalles.save(d);
        }
        return v;
    }

    private static void comoRol(String rol) {
        SecurityContextHolder.getContext().setAuthentication(new TestingAuthenticationToken("u", "x", "ROLE_" + rol));
    }

    private List<String> nombresHerramientas() {
        return herramientas.herramientas().stream().map(HerramientasAsistente.Herramienta::nombre).toList();
    }

    @Test
    @SuppressWarnings("unchecked")
    void elAdministradorConsultaLasComprasDeUnClientePorDni() {
        comoRol("ADMIN");
        assertTrue(nombresHerramientas().contains("consultar_cliente"));

        Map<String, Object> r = (Map<String, Object>) herramientas.ejecutar("consultar_cliente", Map.of("dni", "70000001"));
        assertEquals(true, r.get("encontrado"));
        assertEquals(2, r.get("cantidad_compras"));
        assertEquals(47.5, r.get("monto_total_soles"));
        Map<String, Object> datos = (Map<String, Object>) r.get("cliente");
        assertEquals("Rosa Huamán", datos.get("nombre"));
        assertEquals("700***01", datos.get("dni"));
        List<Map<String, Object>> mas = (List<Map<String, Object>>) r.get("productos_mas_comprados");
        assertEquals("Pan de yema consulta", mas.get(0).get("producto"));
        assertEquals(15L, mas.get(0).get("unidades"));
        List<Map<String, Object>> ultimas = (List<Map<String, Object>>) r.get("ultimas_compras");
        assertEquals("Entregado", ultimas.get(0).get("comprobante_correo"));
        assertEquals("No se envio", ultimas.get(1).get("comprobante_correo"));
        assertTrue(((List<String>) ultimas.get(0).get("productos")).contains("1 x Torta helada consulta"));

        // privacidad: nunca sale el telefono, la direccion, el correo ni el DNI completo
        String todo = r.toString();
        assertFalse(todo.contains("987654321"));
        assertFalse(todo.contains("Secreto"));
        assertFalse(todo.contains("rosa.privado"));
        assertFalse(todo.contains("70000001"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void filtraPorRangoDeFechas() {
        comoRol("ADMIN");
        String hoy = LocalDate.now(HoraLocal.ZONA).toString();
        Map<String, Object> r = (Map<String, Object>) herramientas.ejecutar("consultar_cliente",
                Map.of("dni", "70000001", "fecha_desde", hoy, "fecha_hasta", hoy));
        assertEquals(1, r.get("cantidad_compras"));
        assertEquals(45.0, r.get("monto_total_soles"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void elVendedorNoTieneLaHerramientaNiPuedeUsarla() {
        comoRol("VENDEDOR");
        assertFalse(nombresHerramientas().contains("consultar_cliente"));
        Map<String, Object> r = (Map<String, Object>) herramientas.ejecutar("consultar_cliente", Map.of("dni", "70000001"));
        assertTrue(r.get("error").toString().contains("Solo el administrador"));
        assertFalse(r.toString().contains("Rosa"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void dniInvalidoOInexistente() {
        comoRol("ADMIN");
        assertTrue(((Map<String, Object>) herramientas.ejecutar("consultar_cliente", Map.of("dni", "123")))
                .get("error").toString().contains("8 digitos"));
        Map<String, Object> r = (Map<String, Object>) herramientas.ejecutar("consultar_cliente", Map.of("dni", "99999999"));
        assertEquals(false, r.get("encontrado"));
    }
}
