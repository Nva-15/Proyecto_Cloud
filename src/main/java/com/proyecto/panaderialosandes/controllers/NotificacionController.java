package com.proyecto.panaderialosandes.controllers;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import com.proyecto.panaderialosandes.models.EstadoNotificacion;
import com.proyecto.panaderialosandes.models.Usuarios;
import com.proyecto.panaderialosandes.services.correo.NotificacionService;

// trazabilidad de los comprobantes enviados por correo (solo ADMIN, ver SecurityConfig)
@Controller
public class NotificacionController {

    private final NotificacionService notificaciones;

    public NotificacionController(NotificacionService notificaciones) {
        this.notificaciones = notificaciones;
    }

    @GetMapping("/principal/notificaciones")
    public String listar(@RequestParam(required = false) String estado,
            @RequestParam(defaultValue = "0") int pagina,
            @RequestParam(required = false) Long ver, Model model) {
        EstadoNotificacion filtro = null;
        if (estado != null && !estado.isBlank()) {
            try {
                filtro = EstadoNotificacion.valueOf(estado);
            } catch (IllegalArgumentException e) {
                filtro = null;
            }
        }
        model.addAttribute("pagina", notificaciones.listar(filtro, pagina, 20));
        java.util.Map<String, Long> resumen = new java.util.LinkedHashMap<>();
        notificaciones.resumen().forEach((estadoN, total) -> resumen.put(estadoN.name(), total));
        model.addAttribute("resumen", resumen);
        model.addAttribute("estados", EstadoNotificacion.values());
        model.addAttribute("filtro", filtro);
        model.addAttribute("proveedor", notificaciones.proveedorActivo().orElse(null));
        if (ver != null) {
            notificaciones.detalle(ver).ifPresent(n -> model.addAttribute("seleccionada", n));
        }
        return "vista/notificaciones";
    }

    @PostMapping("/principal/notificaciones/{id}/reenviar")
    public String reenviar(@PathVariable Long id, @RequestParam(required = false) String correo,
            @AuthenticationPrincipal Usuarios usuario, RedirectAttributes redirect) {
        try {
            notificaciones.reenviar(id, correo, usuario == null ? "sistema" : usuario.getUsername());
            redirect.addFlashAttribute("mensaje", "El comprobante se volvió a poner en la bandeja de salida.");
        } catch (IllegalArgumentException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/principal/notificaciones?ver=" + id;
    }
}
