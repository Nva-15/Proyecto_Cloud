package com.proyecto.panaderialosandes.dto;

import java.util.List;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class VentasDto {

    private ReferenciaIdDto cliente_id;
    private ClienteDto cliente;
    private List<DetalleVentaDto> detalles;
    private double total;
    // casilla "Enviar comprobante por correo" de la confirmacion (null = si)
    private Boolean enviarComprobante;
}