package com.proyecto.panaderialosandes.services.correo;

import java.util.UUID;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailParseException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;

// SMTP (en el entorno simulado: Mailpit, bandeja de prueba en http://localhost:8025).
// El servidor SMTP local acepta y entrega en el acto, por eso aceptar = entregado.
@Component
public class SmtpProveedorCorreo implements ProveedorCorreo {

    private final ObjectProvider<JavaMailSender> mailSender;
    private final String host;
    private final String remitente;
    private final String nombreRemitente;

    public SmtpProveedorCorreo(ObjectProvider<JavaMailSender> mailSender,
            @Value("${spring.mail.host:}") String host,
            @Value("${app.correo.remitente:}") String remitente,
            @Value("${app.correo.nombre-remitente:Panaderia Los Andes}") String nombreRemitente) {
        this.mailSender = mailSender;
        this.host = host == null ? "" : host.trim();
        this.remitente = remitente == null || remitente.isBlank() ? "no-responder@panaderialosandes.local" : remitente.trim();
        this.nombreRemitente = nombreRemitente;
    }

    @Override
    public String nombre() {
        return "smtp";
    }

    @Override
    public boolean estaConfigurado() {
        return !host.isEmpty() && mailSender.getIfAvailable() != null;
    }

    @Override
    public ResultadoEnvio enviar(Correo correo) {
        JavaMailSender sender = mailSender.getIfAvailable();
        if (sender == null) {
            return ResultadoEnvio.errorTemporal("SMTP no configurado");
        }
        try {
            MimeMessage mensaje = sender.createMimeMessage();
            MimeMessageHelper ayuda = new MimeMessageHelper(mensaje, true, "UTF-8");
            ayuda.setFrom(remitente, nombreRemitente);
            ayuda.setTo(correo.destinatario());
            ayuda.setSubject(correo.asunto());
            ayuda.setText(correo.html(), true);
            String id = "<" + UUID.randomUUID() + "@panaderialosandes.local>";
            mensaje.setHeader("Message-ID", id);
            mensaje.setHeader("X-Referencia", correo.referencia());
            sender.send(mensaje);
            return ResultadoEnvio.aceptado(id);
        } catch (MailParseException e) {
            return ResultadoEnvio.rechazado("Direccion o contenido invalido: " + e.getMessage());
        } catch (MailAuthenticationException e) {
            return ResultadoEnvio.errorTemporal("Credenciales SMTP invalidas: " + e.getMessage());
        } catch (MailException | MessagingException | java.io.UnsupportedEncodingException e) {
            return ResultadoEnvio.errorTemporal("Servidor SMTP no disponible: " + e.getMessage());
        }
    }
}
