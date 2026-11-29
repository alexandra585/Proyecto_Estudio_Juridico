package pe.edu.utp.magallanes.web.etapa;

import jakarta.servlet.http.HttpSession;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.sql.DataSource;
import org.bson.Document;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.utp.magallanes.web.config.ReglaNegocioException;
import pe.edu.utp.magallanes.web.config.Sesion;
import pe.edu.utp.magallanes.web.mongo.MongoDocumentos;

/**
 * EXTRA (archivo nuevo, no cambia nada de lo existente) · Avanzar la etapa procesal del caso.
 * Rutas /api/panel/t3/etapa-caso/** → mismos roles que W11–W13 (Roles.java: regla "t3/").
 *
 * TRANSACCIÓN (una sola unidad: COMMIT o ROLLBACK):
 *   1) SELECT caso WITH (UPDLOCK)              → nadie más mueve el mismo caso a la vez
 *   2) UPDATE caso_etapa SET fecha_fin = hoy   → se cierra la etapa actual
 *   3) INSERT caso_etapa (siguiente, hoy)      → se abre la siguiente
 *   El índice único filtrado uq_caso_etapa_abierta garantiza UNA sola etapa abierta por caso.
 *   Después (fuera de la transacción) se anota el cambio en la bitácora de MongoDB «expedientes», si está encendido.
 * No pasa de la etapa anterior a «Cerrado»: el cierre lo sigue haciendo la Secretaría en W21 (Cobranza y cierre).
 */
@RestController
@RequestMapping("/api/panel/t3/etapa-caso")
public class EtapaController {
    private final DataSource ds;
    private final MongoDocumentos mongo;

    public EtapaController(DataSource ds, MongoDocumentos mongo) { this.ds = ds; this.mongo = mongo; }

    private static final String SQL_ACTUAL =
        "SELECT ce.id_caso_etapa, ep.id_etapa, ep.nombre, ep.orden FROM dbo.caso_etapa ce "
      + "JOIN dbo.etapa_procesal ep ON ep.id_etapa = ce.id_etapa WHERE ce.id_caso = ? AND ce.fecha_fin IS NULL";
    private static final String SQL_SIGUIENTE =
        "SELECT TOP 1 id_etapa, nombre FROM dbo.etapa_procesal WHERE orden > ? AND nombre <> N'Cerrado' ORDER BY orden";

    /** Etapa actual y la siguiente (para el texto del botón). */
    @GetMapping("/{idCaso}")
    public Map<String, Object> estado(@PathVariable int idCaso) throws SQLException {
        Map<String, Object> r = new LinkedHashMap<>();
        try (Connection cn = ds.getConnection()) {
            int orden = -1;
            try (PreparedStatement ps = cn.prepareStatement(SQL_ACTUAL)) {
                ps.setInt(1, idCaso);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) { r.put("actual", rs.getString("nombre")); orden = rs.getInt("orden"); }
                }
            }
            if (orden >= 0) {
                try (PreparedStatement ps = cn.prepareStatement(SQL_SIGUIENTE)) {
                    ps.setInt(1, orden);
                    try (ResultSet rs = ps.executeQuery()) { if (rs.next()) r.put("siguiente", rs.getString("nombre")); }
                }
            }
        }
        return r;
    }

    /** Cierra la etapa actual y abre la siguiente, en una transacción. */
    @PostMapping("/{idCaso}/avanzar")
    public Map<String, Object> avanzar(@PathVariable int idCaso, HttpSession s) throws SQLException {
        String usuario = Sesion.usuario(s).nombre();
        String de, a; int idNueva;
        try (Connection cn = ds.getConnection()) {
            cn.setAutoCommit(false);                                    // BEGIN TRANSACTION
            try {
                try (PreparedStatement ps = cn.prepareStatement("SELECT estado FROM dbo.caso WITH (UPDLOCK) WHERE id_caso = ?")) {
                    ps.setInt(1, idCaso);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new ReglaNegocioException("El caso no existe.");
                        if (!"ACTIVO".equals(rs.getString(1))) throw new ReglaNegocioException("El caso no está ACTIVO.");
                    }
                }
                int idCasoEtapa, orden;
                try (PreparedStatement ps = cn.prepareStatement(SQL_ACTUAL)) {
                    ps.setInt(1, idCaso);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new ReglaNegocioException("El caso no tiene una etapa abierta.");
                        idCasoEtapa = rs.getInt("id_caso_etapa"); de = rs.getString("nombre"); orden = rs.getInt("orden");
                    }
                }
                try (PreparedStatement ps = cn.prepareStatement(SQL_SIGUIENTE)) {
                    ps.setInt(1, orden);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new ReglaNegocioException("El caso ya está en la última etapa. El cierre se hace en «Cobranza y cierre».");
                        idNueva = rs.getInt("id_etapa"); a = rs.getString("nombre");
                    }
                }
                try (PreparedStatement ps = cn.prepareStatement("UPDATE dbo.caso_etapa SET fecha_fin = CAST(GETDATE() AS DATE) WHERE id_caso_etapa = ?")) {
                    ps.setInt(1, idCasoEtapa); ps.executeUpdate();
                }
                try (PreparedStatement ps = cn.prepareStatement("INSERT INTO dbo.caso_etapa (id_caso, id_etapa, fecha_inicio) VALUES (?, ?, CAST(GETDATE() AS DATE))")) {
                    ps.setInt(1, idCaso); ps.setInt(2, idNueva); ps.executeUpdate();
                }
                cn.commit();                                            // COMMIT
            } catch (SQLException | RuntimeException e) {
                try { cn.rollback(); } catch (SQLException ignorada) { /* ya revertida */ }   // ROLLBACK
                throw e;
            }
        }
        try { if (mongo.disponible()) mongo.anotarEnExpediente(idCaso, "Etapa: " + de + " → " + a, usuario, new Document("de", de).append("a", a)); }
        catch (RuntimeException e) { System.err.println("MongoDB: no se anotó el cambio de etapa: " + e.getMessage()); }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("de", de); r.put("a", a); r.put("mensaje", "Etapa actualizada: " + de + " → " + a);
        return r;
    }
}
