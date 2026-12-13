package com.yachay.controller;

import com.yachay.config.Acceso;
import com.yachay.config.Db;
import com.yachay.config.Util;
import com.yachay.security.Sesion;
import com.yachay.security.UsuarioAuth;
import com.yachay.service.Gamif;
import com.yachay.service.Notificador;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Aula virtual: acceso a las clases, inscripción, pagos (demo) y progreso real. */
@RestController
public class AulaController {
    private final Db db;
    private final Acceso acceso;
    private final Gamif gamif;
    private final Notificador notif;

    public AulaController(Db db, Acceso acceso, Gamif gamif, Notificador notif) {
        this.db = db; this.acceso = acceso; this.gamif = gamif; this.notif = notif;
    }

    /** Lista de clases. Las clases de pago NO entregan la dirección del video a quien no tiene acceso. */
    @GetMapping("/api/cursos/{id}/lecciones")
    public Map<String, Object> lecciones(@PathVariable long id, Authentication au) {
        UsuarioAuth u = Sesion.de(au);
        Map<String, Object> curso = db.uno("SELECT id,titulo,precio,gratis,docente_id,estado FROM cursos WHERE id=?", id);
        if (curso == null) throw Util.error(HttpStatus.NOT_FOUND, "Curso no encontrado");
        boolean acc = acceso.puedeVer(u, id);
        List<Map<String, Object>> ls = db.lista(
            "SELECT l.id,l.titulo,l.tipo,l.orden,l.gratis,l.duracion_min,l.video_url,l.contenido,l.imagen,l.modulo_id,m.titulo AS modulo," +
            " (SELECT COUNT(*) FROM progreso_lecciones p WHERE p.leccion_id=l.id AND p.estudiante_id=?) AS completada" +
            " FROM lecciones l LEFT JOIN modulos m ON m.id=l.modulo_id WHERE l.curso_id=? ORDER BY COALESCE(m.orden,0), l.orden",
            u == null ? 0 : u.id(), id);
        for (Map<String, Object> l : ls) {
            boolean libre = acc || Util.bool(l.get("gratis"));
            l.put("bloqueada", !libre);
            if (!libre) { l.put("video_url", null); l.put("contenido", null); l.put("imagen", null); }
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("curso", curso);
        r.put("inscrito", acceso.inscrito(u, id));
        r.put("acceso", acc);
        r.put("lecciones", ls);
        r.put("materiales", acc ? db.lista("SELECT id,titulo,archivo_url,tipo FROM materiales WHERE curso_id=? ORDER BY id", id) : List.of());
        r.put("progreso", u != null && acceso.inscrito(u, id) ? gamif.calcular(u.id(), id)
                : Map.of("completadas", 0, "total", ls.size(), "porcentaje", 0));
        return r;
    }

    @PostMapping("/api/inscripciones/{cursoId}")
    public Map<String, Object> inscribir(@PathVariable long cursoId, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        Map<String, Object> c = db.uno("SELECT gratis, estado FROM cursos WHERE id=?", cursoId);
        if (c == null || !"APROBADO".equals(String.valueOf(c.get("estado")))) throw Util.error(HttpStatus.NOT_FOUND, "Curso no disponible");
        if (!Util.bool(c.get("gratis"))) throw Util.error(HttpStatus.PAYMENT_REQUIRED, "Este curso requiere pago");
        db.act("INSERT IGNORE INTO inscripciones (estudiante_id,curso_id) VALUES (?,?)", u.id(), cursoId);
        return Map.of("mensaje", "Inscripción realizada");
    }

    record PagoReq(String metodo, String banco, String referencia) { }

    private static final List<String> METODOS = List.of("TARJETA", "YAPE", "PLIN", "TRANSFERENCIA");
    private static final List<String> BANCOS = List.of("BCP", "BBVA", "Interbank", "Scotiabank", "Banco de la Nación");

    /**
     * Pagos. TARJETA funciona en MODO DEMOSTRACIÓN (se aprueba al instante, no se guarda ningún dato de tarjeta).
     * YAPE, PLIN y TRANSFERENCIA quedan PENDIENTES hasta que el administrador confirme el pago.
     */
    @PostMapping("/api/pagos/{cursoId}")
    public Map<String, Object> pagar(@PathVariable long cursoId, @RequestBody(required = false) PagoReq req, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        Map<String, Object> c = db.uno("SELECT titulo, precio, gratis, estado, docente_id FROM cursos WHERE id=?", cursoId);
        if (c == null || !"APROBADO".equals(String.valueOf(c.get("estado")))) throw Util.error(HttpStatus.NOT_FOUND, "Curso no disponible");
        if (Util.bool(c.get("gratis"))) return inscribir(cursoId, au);
        if (acceso.inscrito(u, cursoId)) throw Util.error(HttpStatus.CONFLICT, "Ya tienes este curso");
        String metodo = req == null || req.metodo() == null ? "TARJETA" : req.metodo().toUpperCase();
        if (!METODOS.contains(metodo)) throw Util.error(HttpStatus.BAD_REQUEST, "Medio de pago no válido");
        if (db.num("SELECT COUNT(*) FROM pagos WHERE estudiante_id=? AND curso_id=? AND estado='PENDIENTE'", u.id(), cursoId) > 0)
            throw Util.error(HttpStatus.CONFLICT, "Ya tienes un pago en revisión para este curso");
        String etiqueta = metodo;
        String ref = req == null || req.referencia() == null ? "" : req.referencia().trim();
        if ("TARJETA".equals(metodo)) {
            etiqueta = "TARJETA (demo)";
        } else {
            if (ref.length() < 6) throw Util.error(HttpStatus.BAD_REQUEST, "Escribe el número de operación (mínimo 6 caracteres)");
            if ("TRANSFERENCIA".equals(metodo)) {
                if (req.banco() == null || !BANCOS.contains(req.banco())) throw Util.error(HttpStatus.BAD_REQUEST, "Elige el banco desde donde transferiste");
                etiqueta = "TRANSFERENCIA - " + req.banco();
            }
        }
        boolean aprobado = "TARJETA".equals(metodo);
        long pid = db.insertar("INSERT INTO pagos (estudiante_id,curso_id,monto,metodo,referencia,estado) VALUES (?,?,?,?,?,?)",
                u.id(), cursoId, c.get("precio"), etiqueta, ref.isEmpty() ? null : ref, aprobado ? "PAGADO" : "PENDIENTE");
        if (aprobado) {
            db.act("UPDATE pagos SET comprobante=? WHERE id=?", String.format("B001-%06d", pid), pid);
            db.act("INSERT IGNORE INTO inscripciones (estudiante_id,curso_id) VALUES (?,?)", u.id(), cursoId);
            notif.a(u.id(), "Compra confirmada", "Ya puedes ver todas las clases de \"" + c.get("titulo") + "\".", true);
            notif.a(Util.num(c.get("docente_id")), "Nueva inscripción", "Un estudiante compró tu curso \"" + c.get("titulo") + "\".", false);
        } else {
            notif.a(u.id(), "Pago en revisión", "Recibimos tu pago por " + etiqueta + ". Te avisaremos cuando sea confirmado.", true);
            db.lista("SELECT id FROM usuarios WHERE rol='ADMIN' AND estado='ACTIVO'").forEach(a ->
                notif.a(Util.num(a.get("id")), "Pago por confirmar", "Hay un pago pendiente del curso \"" + c.get("titulo") + "\".", false));
        }
        return Map.of("estado", aprobado ? "PAGADO" : "PENDIENTE",
                      "mensaje", aprobado ? "Pago registrado" : "Pago recibido: lo confirmaremos en breve");
    }

    @PostMapping("/api/lecciones/{id}/completar")
    public Map<String, Object> completar(@PathVariable long id, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        Map<String, Object> l = db.uno("SELECT l.curso_id, l.gratis AS leccion_gratis, c.gratis AS curso_gratis FROM lecciones l JOIN cursos c ON c.id=l.curso_id WHERE l.id=?", id);
        if (l == null) throw Util.error(HttpStatus.NOT_FOUND, "Lección no encontrada");
        long cursoId = Util.num(l.get("curso_id"));
        if (!acceso.inscrito(u, cursoId)) {
            if (Util.bool(l.get("curso_gratis"))) db.act("INSERT IGNORE INTO inscripciones (estudiante_id,curso_id) VALUES (?,?)", u.id(), cursoId);
            else throw Util.error(HttpStatus.FORBIDDEN, "Compra el curso para registrar tu avance");
        }
        int nuevo = db.act("INSERT IGNORE INTO progreso_lecciones (estudiante_id,leccion_id) VALUES (?,?)", u.id(), id);
        if (nuevo > 0) { gamif.marcarActividad(u.id()); gamif.sumarXp(u.id(), 50, "Lección completada"); }
        Map<String, Object> p = gamif.actualizarProgreso(u.id(), cursoId);
        if (nuevo > 0 && Util.num(p.get("porcentaje")) == 100)
            notif.a(u.id(), "¡Curso completado!", "Revisa las evaluaciones pendientes y solicita tu certificado.", true);
        return Map.of("progreso", p, "xpGanado", nuevo > 0 ? 50 : 0);
    }
}
