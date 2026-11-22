package com.proyecto.panaderialosandes.services;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import com.google.genai.types.FunctionDeclaration;
import com.proyecto.panaderialosandes.models.Clientes;
import com.proyecto.panaderialosandes.models.DetalleVentas;
import com.proyecto.panaderialosandes.models.Productos;
import com.proyecto.panaderialosandes.models.Ventas;
import com.proyecto.panaderialosandes.repositorios.ClienteRepository;
import com.proyecto.panaderialosandes.repositorios.DetalleVentaRepository;
import com.proyecto.panaderialosandes.repositorios.NotificacionRepository;
import com.proyecto.panaderialosandes.repositorios.VentaRepository;

// herramientas (tool use) que el asistente de IA puede llamar para consultar datos reales del sistema.
// Todas son de solo lectura: la IA nunca modifica datos ni escribe SQL, solo llama a estos metodos.
@Service
public class HerramientasAsistente {

    public static final String CONSULTAR_VENTAS = "consultar_ventas";
    public static final String CONSULTAR_INVENTARIO = "consultar_inventario";
    // solo ADMIN: historial de compras de un cliente por DNI (datos personales minimos)
    public static final String CONSULTAR_CLIENTE = "consultar_cliente";
    private static final int MAX_VENTAS_DETALLE = 10;

    private final ReporteVentaService reporteVentaService;
    private final ProductoService productoService;

    private final ClienteRepository clienteRepository;
    private final VentaRepository ventaRepository;
    private final DetalleVentaRepository detalleVentaRepository;
    private final NotificacionRepository notificacionRepository;

    public HerramientasAsistente(ReporteVentaService reporteVentaService, ProductoService productoService,
            ClienteRepository clienteRepository, VentaRepository ventaRepository,
            DetalleVentaRepository detalleVentaRepository, NotificacionRepository notificacionRepository) {
        this.reporteVentaService = reporteVentaService;
        this.productoService = productoService;
        this.clienteRepository = clienteRepository;
        this.ventaRepository = ventaRepository;
        this.detalleVentaRepository = detalleVentaRepository;
        this.notificacionRepository = notificacionRepository;
    }

    // descripcion de una herramienta, independiente del proveedor de IA
    public record Herramienta(String nombre, String descripcion, Map<String, Object> parametros) {
    }

    // definicion de las herramientas que se envian al modelo (nombre, descripcion y esquema JSON de entrada)
    public List<Herramienta> herramientas() {
        Herramienta ventas = new Herramienta(CONSULTAR_VENTAS,
                "Consulta las ventas registradas en el sistema entre dos fechas (inclusive). "
                        + "Devuelve el total vendido en soles, las unidades y el monto por producto, y el detalle por dia. "
                        + "Usala para preguntas sobre ventas, productos mas vendidos o para estimar la produccion.",
                Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "fecha_desde", Map.of("type", "string", "description", "Fecha inicial en formato AAAA-MM-DD"),
                                "fecha_hasta", Map.of("type", "string", "description", "Fecha final en formato AAAA-MM-DD"),
                                "producto", Map.of("type", "string",
                                        "description", "Opcional: parte del nombre de un producto para filtrar, ej. 'pan frances'")),
                        "required", List.of("fecha_desde", "fecha_hasta")));

        Herramienta inventario = new Herramienta(CONSULTAR_INVENTARIO,
                "Consulta el inventario actual de productos terminados: nombre, categoria, stock, precio y estado. "
                        + "Un producto tiene stock bajo si le quedan 10 unidades o menos.",
                Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "filtro", Map.of("type", "string",
                                        "enum", List.of("todos", "stock_bajo", "agotado", "inactivos"),
                                        "description", "Que productos devolver")),
                        "required", List.of("filtro")));

        // la herramienta de clientes solo existe para el ADMIN: al vendedor ni siquiera se le ofrece al modelo
        if (!esAdmin()) {
            return List.of(ventas, inventario);
        }
        Herramienta cliente = new Herramienta(CONSULTAR_CLIENTE,
                "Consulta el historial de compras de UN cliente identificado por su DNI exacto (8 digitos): "
                        + "cantidad de compras, monto total, productos que mas compra y sus ultimas compras con fecha, "
                        + "productos, montos y el estado del comprobante enviado por correo (entregado, rebotado, etc.). "
                        + "Si el usuario da el nombre y no el DNI, pidele el DNI. Por privacidad no devuelve telefono, "
                        + "direccion ni correo.",
                Map.of(
                        "type", "object",
                        "properties", Map.of(
                                "dni", Map.of("type", "string", "description", "DNI del cliente, 8 digitos"),
                                "fecha_desde", Map.of("type", "string", "description", "Opcional: fecha inicial AAAA-MM-DD"),
                                "fecha_hasta", Map.of("type", "string", "description", "Opcional: fecha final AAAA-MM-DD")),
                        "required", List.of("dni")));
        return List.of(ventas, inventario, cliente);
    }

    // formato de Google Gemini
    public List<FunctionDeclaration> definicionesGemini() {
        return herramientas().stream()
                .map(h -> FunctionDeclaration.builder()
                        .name(h.nombre())
                        .description(h.descripcion())
                        .parametersJsonSchema(h.parametros())
                        .build())
                .toList();
    }

    // formato compatible con OpenAI (Groq)
    public List<Map<String, Object>> definicionesOpenAI() {
        return herramientas().stream()
                .map(h -> Map.<String, Object>of(
                        "type", "function",
                        "function", Map.of(
                                "name", h.nombre(),
                                "description", h.descripcion(),
                                "parameters", h.parametros())))
                .toList();
    }

    // ejecuta la herramienta pedida por el modelo y devuelve el resultado como datos (se serializan a JSON)
    public Object ejecutar(String nombre, Map<String, Object> entrada) {
        return switch (nombre) {
            case CONSULTAR_VENTAS -> consultarVentas(
                    texto(entrada.get("fecha_desde")), texto(entrada.get("fecha_hasta")), texto(entrada.get("producto")));
            case CONSULTAR_INVENTARIO -> consultarInventario(texto(entrada.get("filtro")));
            case CONSULTAR_CLIENTE -> consultarCliente(texto(entrada.get("dni")),
                    texto(entrada.get("fecha_desde")), texto(entrada.get("fecha_hasta")));
            default -> throw new IllegalArgumentException("Herramienta desconocida: " + nombre);
        };
    }

    public Map<String, Object> consultarVentas(String fechaDesde, String fechaHasta, String producto) {
        validarFecha(fechaDesde);
        validarFecha(fechaHasta);

        // columnas: venta, fecha, vendedor, cliente, DNI, producto, categoria, cantidad, precio, subtotal
        List<Object[]> filas = reporteVentaService.obtenerDatosVentas(fechaDesde, fechaHasta, null, null, null);

        double total = 0;
        long unidades = 0;
        Map<String, double[]> porProducto = new LinkedHashMap<>();
        Map<String, Double> porDia = new TreeMap<>();

        for (Object[] fila : filas) {
            String nombreProducto = String.valueOf(fila[5]);
            if (producto != null && !producto.isBlank()
                    && !nombreProducto.toLowerCase().contains(producto.toLowerCase())) {
                continue;
            }
            long cantidad = ((Number) fila[7]).longValue();
            double subtotal = ((Number) fila[9]).doubleValue();
            String dia = String.valueOf(fila[1]).substring(0, 10);

            total += subtotal;
            unidades += cantidad;
            double[] acumulado = porProducto.computeIfAbsent(nombreProducto, k -> new double[2]);
            acumulado[0] += cantidad;
            acumulado[1] += subtotal;
            porDia.put(dia, porDia.getOrDefault(dia, 0.0) + subtotal);
        }

        List<Map<String, Object>> productos = new ArrayList<>();
        porProducto.entrySet().stream()
                .sorted((a, b) -> Double.compare(b.getValue()[0], a.getValue()[0]))
                .forEach(e -> productos.add(Map.of(
                        "producto", e.getKey(),
                        "unidades", (long) e.getValue()[0],
                        "monto_soles", redondear(e.getValue()[1]))));

        Map<String, Object> resultado = new LinkedHashMap<>();
        resultado.put("fecha_desde", fechaDesde);
        resultado.put("fecha_hasta", fechaHasta);
        resultado.put("total_soles", redondear(total));
        resultado.put("unidades_vendidas", unidades);
        resultado.put("por_producto", productos);
        porDia.replaceAll((k, v) -> redondear(v));
        resultado.put("total_por_dia", porDia);
        return resultado;
    }

    public List<Map<String, Object>> consultarInventario(String filtro) {
        List<Map<String, Object>> resultado = new ArrayList<>();
        for (Productos p : productoService.obtenerTodosLosProductos()) {
            boolean incluir = switch (filtro == null ? "todos" : filtro) {
                case "stock_bajo" -> p.getCantidad() > 0 && p.getCantidad() <= 10;
                case "agotado" -> p.getCantidad() <= 0;
                case "inactivos" -> "inactivo".equals(p.getEstado());
                default -> true;
            };
            if (incluir) {
                Map<String, Object> fila = new LinkedHashMap<>();
                fila.put("producto", p.getNombre());
                fila.put("categoria", p.getCategoria_id() != null ? p.getCategoria_id().getNombre() : "");
                fila.put("stock", p.getCantidad());
                fila.put("unidad", p.getUnidad());
                fila.put("precio_soles", p.getPrecio());
                fila.put("estado", p.getEstado());
                resultado.add(fila);
            }
        }
        return resultado;
    }

    // historial de compras de un cliente. Defensa en profundidad: aunque el modelo la invocara sin estar
    // ofrecida, se vuelve a comprobar el rol aqui. Solo lectura y datos personales minimos.
    public Map<String, Object> consultarCliente(String dni, String fechaDesde, String fechaHasta) {
        Map<String, Object> resultado = new LinkedHashMap<>();
        if (!esAdmin()) {
            resultado.put("error", "Solo el administrador puede consultar el historial de compras de un cliente.");
            return resultado;
        }
        String documento = dni == null ? "" : dni.replaceAll("\\D", "");
        if (!documento.matches("\\d{8}")) {
            resultado.put("error", "El DNI debe tener exactamente 8 digitos.");
            return resultado;
        }
        LocalDate desde = fechaDesde == null || fechaDesde.isBlank() ? null : fechaValida(fechaDesde);
        LocalDate hasta = fechaHasta == null || fechaHasta.isBlank() ? null : fechaValida(fechaHasta);

        Clientes cliente = clienteRepository.findByDni(documento);
        if (cliente == null) {
            resultado.put("encontrado", false);
            resultado.put("mensaje", "No hay un cliente registrado con el DNI " + ocultarDni(documento) + ".");
            return resultado;
        }
        List<Ventas> compras = ventaRepository.comprasDelCliente(cliente.getId()).stream()
                .filter(v -> dentroDelRango(v, desde, hasta))
                .toList();

        resultado.put("encontrado", true);
        resultado.put("cliente", Map.of("nombre", cliente.getNombre() == null ? "" : cliente.getNombre(),
                "dni", ocultarDni(documento)));
        if (desde != null || hasta != null) {
            resultado.put("periodo", (desde == null ? "inicio" : desde.toString()) + " a " + (hasta == null ? "hoy" : hasta.toString()));
        }
        resultado.put("cantidad_compras", compras.size());
        resultado.put("monto_total_soles", redondear(compras.stream().mapToDouble(Ventas::getTotal).sum()));
        if (compras.isEmpty()) {
            return resultado;
        }

        List<Integer> ids = compras.stream().map(Ventas::getId).toList();
        Map<Integer, List<DetalleVentas>> detallesPorVenta = new LinkedHashMap<>();
        Map<String, double[]> porProducto = new LinkedHashMap<>();
        for (DetalleVentas d : detalleVentaRepository.deLasVentas(ids)) {
            detallesPorVenta.computeIfAbsent(d.getVenta_id().getId(), k -> new ArrayList<>()).add(d);
            double[] acumulado = porProducto.computeIfAbsent(d.getProducto_id().getNombre(), k -> new double[2]);
            acumulado[0] += d.getCantidad();
            acumulado[1] += d.getSubtotal();
        }
        List<Map<String, Object>> masComprados = new ArrayList<>();
        porProducto.entrySet().stream()
                .sorted((a, b) -> Double.compare(b.getValue()[0], a.getValue()[0]))
                .limit(5)
                .forEach(e -> masComprados.add(Map.of("producto", e.getKey(), "unidades", (long) e.getValue()[0],
                        "monto_soles", redondear(e.getValue()[1]))));
        resultado.put("productos_mas_comprados", masComprados);

        List<Map<String, Object>> ultimas = new ArrayList<>();
        for (Ventas v : compras.stream().limit(MAX_VENTAS_DETALLE).toList()) {
            Map<String, Object> fila = new LinkedHashMap<>();
            fila.put("venta", v.getId());
            fila.put("fecha", v.getFecha() == null ? "" : java.time.Instant.ofEpochMilli(v.getFecha().getTime())
                    .atZone(HoraLocal.ZONA).format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));
            fila.put("total_soles", redondear(v.getTotal()));
            fila.put("productos", detallesPorVenta.getOrDefault(v.getId(), List.of()).stream()
                    .map(d -> d.getCantidad() + " x " + d.getProducto_id().getNombre()).toList());
            fila.put("comprobante_correo", notificacionRepository.findByClaveIdempotencia("comprobante-venta-" + v.getId())
                    .map(n -> n.getEstado().getEtiqueta()).orElse("No se envio"));
            ultimas.add(fila);
        }
        resultado.put("ultimas_compras", ultimas);
        if (compras.size() > MAX_VENTAS_DETALLE) {
            resultado.put("nota", "Se muestran las " + MAX_VENTAS_DETALLE + " compras mas recientes de " + compras.size() + ".");
        }
        return resultado;
    }

    private static boolean dentroDelRango(Ventas v, LocalDate desde, LocalDate hasta) {
        if (v.getFecha() == null) {
            return desde == null && hasta == null;
        }
        LocalDate dia = java.time.Instant.ofEpochMilli(v.getFecha().getTime()).atZone(HoraLocal.ZONA).toLocalDate();
        return (desde == null || !dia.isBefore(desde)) && (hasta == null || !dia.isAfter(hasta));
    }

    private static LocalDate fechaValida(String fecha) {
        validarFecha(fecha);
        return LocalDate.parse(fecha);
    }

    // DNI parcialmente oculto para no exponer el documento completo: 70000001 -> 700***01
    static String ocultarDni(String dni) {
        return dni.length() < 6 ? "***" : dni.substring(0, 3) + "***" + dni.substring(dni.length() - 2);
    }

    private static boolean esAdmin() {
        Authentication autenticacion = SecurityContextHolder.getContext().getAuthentication();
        return autenticacion != null && autenticacion.getAuthorities().stream()
                .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }

    private static void validarFecha(String fecha) {
        try {
            LocalDate.parse(fecha);
        } catch (DateTimeParseException | NullPointerException e) {
            throw new IllegalArgumentException("Fecha invalida, use el formato AAAA-MM-DD: " + fecha);
        }
    }

    private static String texto(Object valor) {
        return valor == null ? null : valor.toString();
    }

    private static double redondear(double valor) {
        return Math.round(valor * 100.0) / 100.0;
    }
}
