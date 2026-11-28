package pe.edu.utp.magallanes.web.correccion;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.sql.DataSource;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.utp.magallanes.web.config.ReglaNegocioException;
import pe.edu.utp.magallanes.web.repositorio.CitaRepositorio;

/**
 * EXTRA (archivo nuevo, no cambia nada de lo existente) · Corregir un error sin borrar nada.
 * En el estudio no se hace DELETE: se cambia el ESTADO y queda el historial.
 * Los estados ya existen en la BD (CHECK ck_cita_estado y ck_propuesta_estado).
 *
 *   POST /api/panel/citas/{id}/cancelar                          → cita.estado = 'CANCELADA'
 *   POST /api/panel/citas/{id}/reprogramar  {fecha, hora}        → cita.fecha_hora = nueva, estado = 'REPROGRAMADA'
 *   POST /api/panel/t2/propuestas-por-responder/{id}/rechazar    → propuesta.estado = 'RECHAZADA'
 *
 * Permisos (Roles.java, sin cambios): las rutas «citas/...» son de W06 (ADMIN, SECRETARIA, ABOGADO)
 * y «t2/propuestas-por-responder...» de W08 (ADMIN, SECRETARIA), igual que «Aceptó ✓».
 */
@RestController
@RequestMapping("/api/panel")
public class CorreccionController {
    private final DataSource ds;
    private final CitaRepositorio citas;

    public CorreccionController(DataSource ds, CitaRepositorio citas) { this.ds = ds; this.citas = citas; }

    public record NuevaFecha(String fecha, String hora) { }

    /** Solo se corrige una cita que todavía no ocurrió (no ASISTIO / NO_ASISTIO / CANCELADA). */
    private static final String ACTIVAS = "('PROGRAMADA','CONFIRMADA','REPROGRAMADA')";

    @PostMapping("/citas/{id}/cancelar")
    public Map<String, Object> cancelarCita(@PathVariable int id) throws SQLException {
        try (Connection cn = ds.getConnection(); PreparedStatement ps = cn.prepareStatement(
                "UPDATE dbo.cita SET estado = 'CANCELADA' WHERE id_cita = ? AND estado IN " + ACTIVAS)) {
            ps.setInt(1, id);
            if (ps.executeUpdate() == 0) throw new ReglaNegocioException("La cita " + id + " ya no se puede cancelar (ya pasó o ya estaba cancelada).");
        }
        return respuesta("Cita " + id + " cancelada. No se borró: queda en el historial con estado CANCELADA.");
    }

    /** TRANSACCIÓN: bloquea la cita, valida la nueva fecha (domingo, feriado, hora ocupada) y la actualiza. */
    @PostMapping("/citas/{id}/reprogramar")
    public Map<String, Object> reprogramarCita(@PathVariable int id, @RequestBody NuevaFecha n) throws SQLException {
        LocalDate fecha; LocalTime hora;
        try { fecha = LocalDate.parse(n.fecha()); hora = LocalTime.parse(n.hora()); }
        catch (Exception e) { throw new ReglaNegocioException("Fecha u hora no válidas."); }
        if (!CitaRepositorio.HORAS.contains(n.hora())) throw new ReglaNegocioException("La hora debe estar en el horario de atención.");
        LocalDateTime nueva = LocalDateTime.of(fecha, hora);
        if (!nueva.isAfter(LocalDateTime.now())) throw new ReglaNegocioException("La nueva fecha debe ser futura.");
        if (fecha.getDayOfWeek() == DayOfWeek.SUNDAY) throw new ReglaNegocioException("El estudio no atiende los domingos.");

        try (Connection cn = ds.getConnection()) {
            cn.setAutoCommit(false);                                          // BEGIN TRANSACTION
            try {
                int idAbogado;
                try (PreparedStatement ps = cn.prepareStatement(
                        "SELECT estado, id_abogado FROM dbo.cita WITH (UPDLOCK) WHERE id_cita = ?")) {
                    ps.setInt(1, id);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new ReglaNegocioException("No existe la cita " + id + ".");
                        String estado = rs.getString(1);
                        if (!ACTIVAS.contains("'" + estado + "'"))
                            throw new ReglaNegocioException("La cita " + id + " está " + estado + ": ya no se puede reprogramar.");
                        idAbogado = rs.getInt(2);
                    }
                }
                var disp = citas.disponibilidad(idAbogado, fecha);           // feriado (tabla FERIADO)
                if (disp.feriado() != null) throw new ReglaNegocioException("El " + fecha + " es feriado: " + disp.feriado() + ".");
                try (PreparedStatement ps = cn.prepareStatement(
                        "SELECT COUNT(*) FROM dbo.cita WITH (UPDLOCK, HOLDLOCK) WHERE id_abogado = ? AND fecha_hora = ? "
                      + "AND id_cita <> ? AND estado IN " + ACTIVAS)) {
                    ps.setInt(1, idAbogado); ps.setTimestamp(2, Timestamp.valueOf(nueva)); ps.setInt(3, id);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        if (rs.getInt(1) > 0) throw new ReglaNegocioException("El abogado ya tiene otra cita ese día a las " + n.hora() + ".");
                    }
                }
                try (PreparedStatement ps = cn.prepareStatement(
                        "UPDATE dbo.cita SET fecha_hora = ?, estado = 'REPROGRAMADA', recordatorio_enviado = 0 WHERE id_cita = ?")) {
                    ps.setTimestamp(1, Timestamp.valueOf(nueva)); ps.setInt(2, id);
                    ps.executeUpdate();
                }
                cn.commit();                                                  // COMMIT
            } catch (SQLException | RuntimeException e) {
                cn.rollback();                                                // ROLLBACK: la cita queda como estaba
                throw e;
            }
        }
        return respuesta("Cita " + id + " reprogramada para el " + fecha + " a las " + n.hora() + " (estado REPROGRAMADA).");
    }

    @PostMapping("/t2/propuestas-por-responder/{id}/rechazar")
    public Map<String, Object> rechazarPropuesta(@PathVariable int id) throws SQLException {
        try (Connection cn = ds.getConnection(); PreparedStatement ps = cn.prepareStatement(
                "UPDATE dbo.propuesta SET estado = 'RECHAZADA', fecha_respuesta = CAST(GETDATE() AS DATE) "
              + "WHERE id_propuesta = ? AND estado IN ('ENVIADA', 'EN_NEGOCIACION')")) {
            ps.setInt(1, id);
            if (ps.executeUpdate() == 0) throw new ReglaNegocioException("La propuesta " + id + " ya no está pendiente de respuesta.");
        }
        return respuesta("Propuesta " + id + " marcada como RECHAZADA. Si hubo un error, el abogado registra una nueva versión.");
    }

    private static Map<String, Object> respuesta(String mensaje) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("ok", true);
        r.put("mensaje", mensaje);
        return r;
    }
}
