package com.proyecto.panaderialosandes.services;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.TextStyle;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.proyecto.panaderialosandes.repositorios.VentaRepository;

// datos del panel de inicio. El vendedor ve la parte operativa (reponer, alertas, accesos);
// el administrador ademas ve los montos de venta, la comparacion y el grafico de 7 dias.
// Tambien muestra que replica atendio la peticion (demostracion del balanceador de carga).
@Service
public class InicioService {

    private static final Locale ES = Locale.forLanguageTag("es-PE");
    private static final DateTimeFormatter FORMATO_HORA = DateTimeFormatter.ofPattern("HH:mm");

    private final HerramientasAsistente herramientas;
    private final VentaRepository ventaRepository;
    // nombre del contenedor/pod que atiende la peticion: permite ver el balanceo de carga entre replicas
    private final String instancia;

    public InicioService(HerramientasAsistente herramientas, VentaRepository ventaRepository,
            @Value("${HOSTNAME:local}") String instancia) {
        this.herramientas = herramientas;
        this.ventaRepository = ventaRepository;
        this.instancia = instancia;
    }

    public Map<String, Object> panel(boolean esAdmin) {
        LocalDateTime fechaHoraPeru = HoraLocal.ahora();
        LocalDate hoy = fechaHoraPeru.toLocalDate();
        Map<String, Object> panel = new LinkedHashMap<>();
        panel.put("fecha", capitalizar(hoy.getDayOfWeek().getDisplayName(TextStyle.FULL, ES)) + " "
                + hoy.getDayOfMonth() + " de " + hoy.getMonth().getDisplayName(TextStyle.FULL, ES));
        panel.put("hora", fechaHoraPeru.format(FORMATO_HORA));

        Map<String, Object> ventasHoy = herramientas.consultarVentas(hoy.toString(), hoy.toString(), null);
        panel.put("unidadesHoy", ventasHoy.get("unidades_vendidas"));
        panel.put("ventasRegistradas", ventaRepository.contarDelDia(hoy.toString()));
        panel.put("masVendidos", ((List<?>) ventasHoy.get("por_producto")).stream().limit(5).toList());

        if (esAdmin) {
            double totalHoy = (double) ventasHoy.get("total_soles");
            String haceUnaSemana = hoy.minusDays(7).toString();
            double totalSemanaPasada = (double) herramientas.consultarVentas(haceUnaSemana, haceUnaSemana, null).get("total_soles");
            panel.put("totalHoy", totalHoy);
            panel.put("variacion", totalSemanaPasada > 0 ? Math.round((totalHoy - totalSemanaPasada) / totalSemanaPasada * 100) : null);
            panel.put("diaSemanaPasada", hoy.getDayOfWeek().getDisplayName(TextStyle.FULL, ES));
            panel.put("grafico", graficoSieteDias(hoy));
        }

        List<Map<String, Object>> agotados = herramientas.consultarInventario("agotado");
        List<Map<String, Object>> stockBajo = herramientas.consultarInventario("stock_bajo");
        List<Map<String, Object>> porReponer = new ArrayList<>(agotados);
        porReponer.addAll(stockBajo);
        panel.put("porReponer", porReponer.stream().limit(6).toList());
        panel.put("cantidadAgotados", agotados.size());
        panel.put("cantidadStockBajo", stockBajo.size());

        panel.put("instancia", instancia);
        return panel;
    }

    // total vendido por dia en los ultimos 7 dias (barras con su altura en porcentaje)
    private List<Map<String, Object>> graficoSieteDias(LocalDate hoy) {
        Map<String, Object> ventas = herramientas.consultarVentas(hoy.minusDays(6).toString(), hoy.toString(), null);
        Map<?, ?> porDia = (Map<?, ?>) ventas.get("total_por_dia");
        List<Map<String, Object>> dias = new ArrayList<>();
        double maximo = 0;
        for (int i = 6; i >= 0; i--) {
            LocalDate dia = hoy.minusDays(i);
            Object total = porDia.get(dia.toString());
            double valor = total == null ? 0 : ((Number) total).doubleValue();
            maximo = Math.max(maximo, valor);
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("etiqueta", i == 0 ? "Hoy" : capitalizar(dia.getDayOfWeek().getDisplayName(TextStyle.SHORT, ES)).replace(".", ""));
            d.put("total", valor);
            d.put("hoy", i == 0);
            dias.add(d);
        }
        for (Map<String, Object> d : dias) {
            double valor = (double) d.get("total");
            d.put("altura", maximo == 0 ? 2 : Math.max(2, Math.round(valor / maximo * 100)));
        }
        return dias;
    }

    private static String capitalizar(String texto) {
        return texto.isEmpty() ? texto : Character.toUpperCase(texto.charAt(0)) + texto.substring(1);
    }
}
