package com.yachay.controller;

import com.yachay.config.Acceso;
import com.yachay.config.Db;
import com.yachay.config.Util;
import com.yachay.security.Sesion;
import com.yachay.security.UsuarioAuth;
import com.yachay.service.Gamif;
import com.yachay.service.Notificador;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

/** Evaluaciones mixtas (opciones con corrección automática + preguntas abiertas que corrige el docente) y tareas. */
@RestController
public class EvalController {
    record Opcion(String texto, boolean correcta) { }
    record Pregunta(String enunciado, String tipo, List<Opcion> opciones) { }
    record NuevaEval(String titulo, Integer notaMinima, List<Pregunta> preguntas) { }
    record Respuestas(Map<String, Long> respuestas, Map<String, String> abiertas) { }
    record NotaAbierta(Long respuestaId, Double nota, String comentario) { }
    record Correccion(List<NotaAbierta> notas, String comentario) { }
    record NuevaTarea(String titulo, String descripcion, String fechaLimite) { }
    record Entrega(String texto, String enlace) { }
    record Calificacion(Double nota, String comentario) { }

    private final Db db;
    private final Acceso acceso;
    private final Gamif gamif;
    private final Notificador notif;

    public EvalController(Db db, Acceso acceso, Gamif gamif, Notificador notif) {
        this.db = db; this.acceso = acceso; this.gamif = gamif; this.notif = notif;
    }

    // ---------- Docente: crear evaluación con preguntas ----------
    @PostMapping("/api/docente/cursos/{id}/evaluaciones")
    @Transactional
    public Map<String, Object> crearEvaluacion(@PathVariable long id, @RequestBody NuevaEval n, Authentication au) {
        acceso.exigirDuenio(Sesion.exigir(au), id);
        if (n.titulo() == null || n.titulo().isBlank()) throw Util.error(HttpStatus.BAD_REQUEST, "Escribe el título de la evaluación");
        if (n.preguntas() == null || n.preguntas().isEmpty()) throw Util.error(HttpStatus.BAD_REQUEST, "Agrega al menos una pregunta");
        for (Pregunta p : n.preguntas()) {
            if (p.enunciado() == null || p.enunciado().isBlank())
                throw Util.error(HttpStatus.BAD_REQUEST, "Escribe el enunciado de todas las preguntas");
            if (esAbierta(p)) continue;
            if (p.opciones() == null || p.opciones().stream().filter(o -> o.texto() != null && !o.texto().isBlank()).count() < 2
                    || p.opciones().stream().noneMatch(Opcion::correcta))
                throw Util.error(HttpStatus.BAD_REQUEST, "Cada pregunta de opciones necesita 2 o más opciones y una respuesta correcta");
        }
        long eid = db.insertar("INSERT INTO evaluaciones (curso_id,titulo,nota_minima) VALUES (?,?,?)", id, n.titulo().trim(), n.notaMinima() == null ? 11 : n.notaMinima());
        for (Pregunta p : n.preguntas()) {
            long pid = db.insertar("INSERT INTO preguntas (evaluacion_id,enunciado,tipo) VALUES (?,?,?)", eid, p.enunciado().trim(), esAbierta(p) ? "ABIERTA" : "OPCION");
            if (esAbierta(p)) continue;
            for (Opcion o : p.opciones()) if (o.texto() != null && !o.texto().isBlank()) db.act("INSERT INTO opciones (pregunta_id,texto,correcta) VALUES (?,?,?)", pid, o.texto(), o.correcta());
        }
        return Map.of("id", eid, "mensaje", "Evaluación creada con " + n.preguntas().size() + " preguntas");
    }

    private static boolean esAbierta(Pregunta p) { return "ABIERTA".equalsIgnoreCase(p.tipo()); }

    @GetMapping("/api/docente/cursos/{id}/evaluaciones")
    public List<Map<String, Object>> evaluacionesDocente(@PathVariable long id, Authentication au) {
        acceso.exigirDuenio(Sesion.exigir(au), id);
        return db.lista("SELECT e.id,e.titulo,e.nota_minima,(SELECT COUNT(*) FROM preguntas p WHERE p.evaluacion_id=e.id) AS preguntas," +
            " (SELECT COUNT(*) FROM preguntas p WHERE p.evaluacion_id=e.id AND p.tipo='ABIERTA') AS abiertas," +
            " (SELECT COUNT(*) FROM resultados r WHERE r.evaluacion_id=e.id AND r.estado='PENDIENTE') AS por_corregir," +
            " (SELECT COUNT(*) FROM resultados r WHERE r.evaluacion_id=e.id) AS intentos, (SELECT ROUND(AVG(nota),1) FROM resultados r WHERE r.evaluacion_id=e.id) AS promedio" +
            " FROM evaluaciones e WHERE e.curso_id=?", id);
    }

    // ---------- Estudiante ----------
    @GetMapping("/api/cursos/{id}/evaluaciones")
    public List<Map<String, Object>> evaluaciones(@PathVariable long id, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        acceso.exigirAcceso(u, id);
        return db.lista("SELECT e.id,e.titulo,e.nota_minima,(SELECT COUNT(*) FROM preguntas p WHERE p.evaluacion_id=e.id) AS preguntas," +
            " (SELECT MAX(r.nota) FROM resultados r WHERE r.evaluacion_id=e.id AND r.estudiante_id=?) AS mi_nota," +
            " (SELECT COUNT(*) FROM resultados r WHERE r.evaluacion_id=e.id AND r.estudiante_id=? AND r.estado='PENDIENTE') AS en_revision FROM evaluaciones e WHERE e.curso_id=?", u.id(), u.id(), id);
    }

    /** Devuelve las preguntas SIN marcar cuál es la correcta. */
    @GetMapping("/api/evaluaciones/{id}")
    public Map<String, Object> evaluacion(@PathVariable long id, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        Map<String, Object> e = db.uno("SELECT id,curso_id,titulo,nota_minima FROM evaluaciones WHERE id=?", id);
        if (e == null) throw Util.error(HttpStatus.NOT_FOUND, "Evaluación no encontrada");
        acceso.exigirAcceso(u, Util.num(e.get("curso_id")));
        List<Map<String, Object>> preguntas = db.lista("SELECT id,enunciado,tipo FROM preguntas WHERE evaluacion_id=? ORDER BY id", id);
        for (Map<String, Object> p : preguntas)
            p.put("opciones", "ABIERTA".equals(String.valueOf(p.get("tipo"))) ? List.of() : db.lista("SELECT id,texto FROM opciones WHERE pregunta_id=? ORDER BY id", p.get("id")));
        Map<String, Object> r = new LinkedHashMap<>(e);
        r.put("preguntas", preguntas);
        return r;
    }

    @PostMapping("/api/evaluaciones/{id}/responder")
    @Transactional
    public Map<String, Object> responder(@PathVariable long id, @RequestBody Respuestas rs, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        Map<String, Object> e = db.uno("SELECT curso_id,titulo,nota_minima FROM evaluaciones WHERE id=?", id);
        if (e == null) throw Util.error(HttpStatus.NOT_FOUND, "Evaluación no encontrada");
        acceso.exigirAcceso(u, Util.num(e.get("curso_id")));
        if (db.num("SELECT COUNT(*) FROM resultados WHERE evaluacion_id=? AND estudiante_id=? AND estado='PENDIENTE'", id, u.id()) > 0)
            throw Util.error(HttpStatus.CONFLICT, "Ya enviaste esta evaluación y el docente aún la está corrigiendo");
        List<Map<String, Object>> preguntas = db.lista("SELECT id,tipo FROM preguntas WHERE evaluacion_id=?", id);
        int total = preguntas.size(), buenas = 0, abiertas = 0;
        List<Map<String, Object>> detalle = new ArrayList<>();
        Map<Long, String> textos = new LinkedHashMap<>();
        for (Map<String, Object> p : preguntas) {
            Map<String, Object> d = new LinkedHashMap<>();
            d.put("pregunta_id", p.get("id"));
            if ("ABIERTA".equals(String.valueOf(p.get("tipo")))) {
                abiertas++;
                String t = rs.abiertas() == null ? null : rs.abiertas().get(String.valueOf(p.get("id")));
                if (t == null || t.isBlank()) throw Util.error(HttpStatus.BAD_REQUEST, "Responde todas las preguntas abiertas");
                if (t.length() > 5000) throw Util.error(HttpStatus.BAD_REQUEST, "Una respuesta abierta no puede pasar de 5000 caracteres");
                textos.put(Util.num(p.get("id")), t.trim());
                d.put("abierta", true);
            } else {
                Map<String, Object> ok = db.uno("SELECT id FROM opciones WHERE pregunta_id=? AND correcta=TRUE LIMIT 1", p.get("id"));
                Long elegida = rs.respuestas() == null ? null : rs.respuestas().get(String.valueOf(p.get("id")));
                boolean acierto = ok != null && elegida != null && elegida == Util.num(ok.get("id"));
                if (acierto) buenas++;
                d.put("acierto", acierto); d.put("correcta_id", ok == null ? null : ok.get("id"));
            }
            detalle.add(d);
        }
        long minima = Util.num(e.get("nota_minima"));
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("total", total); r.put("correctas", buenas); r.put("minima", minima); r.put("detalle", detalle);
        if (abiertas > 0) {
            long rid = db.insertar("INSERT INTO resultados (evaluacion_id,estudiante_id,nota,estado,correctas) VALUES (?,?,NULL,'PENDIENTE',?)", id, u.id(), buenas);
            for (Map.Entry<Long, String> t : textos.entrySet())
                db.act("INSERT INTO respuestas_abiertas (resultado_id,pregunta_id,texto) VALUES (?,?,?)", rid, t.getKey(), t.getValue());
            Map<String, Object> curso = db.uno("SELECT docente_id FROM cursos WHERE id=?", e.get("curso_id"));
            if (curso != null && curso.get("docente_id") != null)
                notif.a(Util.num(curso.get("docente_id")), "Evaluación por corregir", "Un estudiante envió \"" + e.get("titulo") + "\" con preguntas abiertas.", true);
            notif.a(u.id(), "Evaluación enviada", "Tu docente corregirá las preguntas abiertas de \"" + e.get("titulo") + "\". Te avisaremos con tu nota.", false);
            r.put("pendiente", true); r.put("aprobado", false); r.put("nota", null);
            return r;
        }
        double nota = total == 0 ? 0 : Math.round(buenas * 200.0 / total) / 10.0;   // escala 0 a 20
        boolean aprobado = nota >= minima;
        boolean yaAprobada = db.num("SELECT COUNT(*) FROM resultados WHERE evaluacion_id=? AND estudiante_id=? AND nota>=?", id, u.id(), minima) > 0;
        db.act("INSERT INTO resultados (evaluacion_id,estudiante_id,nota,estado,correctas) VALUES (?,?,?,'CALIFICADO',?)", id, u.id(), nota, buenas);
        if (aprobado && !yaAprobada) {
            gamif.marcarActividad(u.id());
            gamif.sumarXp(u.id(), 100, "Evaluación aprobada");
        }
        notif.a(u.id(), "Resultado de evaluación", "Sacaste " + nota + "/20 en \"" + e.get("titulo") + "\" (" + (aprobado ? "aprobado" : "desaprobado") + ").", false);
        r.put("nota", nota); r.put("aprobado", aprobado); r.put("pendiente", false);
        return r;
    }

    // ---------- Docente: corregir preguntas abiertas ----------
    /** Envíos con preguntas abiertas del curso (los pendientes primero), con las respuestas de cada estudiante. */
    @GetMapping("/api/docente/cursos/{id}/revisiones")
    public List<Map<String, Object>> revisiones(@PathVariable long id, Authentication au) {
        acceso.exigirDuenio(Sesion.exigir(au), id);
        List<Map<String, Object>> rs = db.lista("SELECT r.id,r.estado,r.nota,r.correctas,r.comentario,r.fecha,e.titulo AS evaluacion,e.nota_minima,u.nombre AS estudiante," +
            " (SELECT COUNT(*) FROM preguntas p WHERE p.evaluacion_id=e.id) AS total_preguntas" +
            " FROM resultados r JOIN evaluaciones e ON e.id=r.evaluacion_id JOIN usuarios u ON u.id=r.estudiante_id" +
            " WHERE e.curso_id=? AND EXISTS (SELECT 1 FROM respuestas_abiertas a WHERE a.resultado_id=r.id)" +
            " ORDER BY r.estado='PENDIENTE' DESC, r.fecha DESC LIMIT 100", id);
        for (Map<String, Object> r : rs)
            r.put("respuestas", db.lista("SELECT a.id,p.enunciado,a.texto,a.nota,a.comentario FROM respuestas_abiertas a JOIN preguntas p ON p.id=a.pregunta_id WHERE a.resultado_id=? ORDER BY p.id", r.get("id")));
        return rs;
    }

    @PostMapping("/api/docente/revisiones/{id}/calificar")
    @Transactional
    public Map<String, Object> corregir(@PathVariable long id, @RequestBody Correccion c, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        Map<String, Object> r = db.uno("SELECT r.estudiante_id,r.evaluacion_id,r.correctas,e.curso_id,e.titulo,e.nota_minima FROM resultados r JOIN evaluaciones e ON e.id=r.evaluacion_id WHERE r.id=?", id);
        if (r == null) throw Util.error(HttpStatus.NOT_FOUND, "Envío no encontrado");
        acceso.exigirDuenio(u, Util.num(r.get("curso_id")));
        if (c.notas() == null || c.notas().isEmpty()) throw Util.error(HttpStatus.BAD_REQUEST, "Escribe la nota de las respuestas");
        for (NotaAbierta n : c.notas()) {
            if (n.respuestaId() == null || n.nota() == null || n.nota() < 0 || n.nota() > 20) throw Util.error(HttpStatus.BAD_REQUEST, "Cada nota va de 0 a 20");
            int f = db.act("UPDATE respuestas_abiertas SET nota=?, comentario=? WHERE id=? AND resultado_id=?", n.nota(), n.comentario(), n.respuestaId(), id);
            if (f == 0) throw Util.error(HttpStatus.BAD_REQUEST, "Respuesta no encontrada en este envío");
        }
        long sinNota = db.num("SELECT COUNT(*) FROM respuestas_abiertas WHERE resultado_id=? AND nota IS NULL", id);
        if (sinNota > 0) return Map.of("mensaje", "Notas guardadas: aún faltan " + sinNota + " respuesta(s) por calificar", "completo", false);
        long total = db.num("SELECT COUNT(*) FROM preguntas WHERE evaluacion_id=?", r.get("evaluacion_id"));
        double sumaAbiertas = db.lista("SELECT nota FROM respuestas_abiertas WHERE resultado_id=?", id).stream().mapToDouble(x -> ((Number) x.get("nota")).doubleValue() / 20.0).sum();
        double nota = total == 0 ? 0 : Math.round((Util.num(r.get("correctas")) + sumaAbiertas) * 200.0 / total) / 10.0;
        long est = Util.num(r.get("estudiante_id")), minima = Util.num(r.get("nota_minima"));
        boolean yaAprobada = db.num("SELECT COUNT(*) FROM resultados WHERE evaluacion_id=? AND estudiante_id=? AND id<>? AND nota>=?", r.get("evaluacion_id"), est, id, minima) > 0;
        db.act("UPDATE resultados SET nota=?, estado='CALIFICADO', comentario=? WHERE id=?", nota, c.comentario(), id);
        boolean aprobado = nota >= minima;
        if (aprobado && !yaAprobada) { gamif.marcarActividad(est); gamif.sumarXp(est, 100, "Evaluación aprobada"); }
        notif.a(est, "Evaluación corregida", "Tu docente corrigió \"" + r.get("titulo") + "\": " + nota + "/20 (" + (aprobado ? "aprobado" : "desaprobado") + ").", true);
        return Map.of("mensaje", "Evaluación corregida: nota final " + nota + "/20", "completo", true, "nota", nota);
    }

    // ---------- Tareas ----------
    @PostMapping("/api/docente/cursos/{id}/tareas")
    public Map<String, Object> crearTarea(@PathVariable long id, @RequestBody NuevaTarea t, Authentication au) {
        acceso.exigirDuenio(Sesion.exigir(au), id);
        if (t.titulo() == null || t.titulo().isBlank()) throw Util.error(HttpStatus.BAD_REQUEST, "Escribe el título de la tarea");
        long tid = db.insertar("INSERT INTO tareas (curso_id,titulo,descripcion,fecha_limite) VALUES (?,?,?,?)",
                id, t.titulo().trim(), t.descripcion(), t.fechaLimite() == null || t.fechaLimite().isBlank() ? null : t.fechaLimite());
        db.lista("SELECT estudiante_id FROM inscripciones WHERE curso_id=?", id).forEach(i ->
            notif.a(Util.num(i.get("estudiante_id")), "Nueva tarea", "Se publicó la tarea \"" + t.titulo() + "\".", true));
        return Map.of("id", tid, "mensaje", "Tarea publicada");
    }

    @GetMapping("/api/cursos/{id}/tareas")
    public List<Map<String, Object>> tareas(@PathVariable long id, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        acceso.exigirAcceso(u, id);
        return db.lista("SELECT t.id,t.titulo,t.descripcion,t.fecha_limite,e.id AS entrega_id,e.texto,e.enlace,e.nota,e.comentario_docente" +
            " FROM tareas t LEFT JOIN entregas e ON e.tarea_id=t.id AND e.estudiante_id=? WHERE t.curso_id=? ORDER BY t.id", u.id(), id);
    }

    @PostMapping("/api/tareas/{id}/entregar")
    public Map<String, Object> entregar(@PathVariable long id, @RequestBody Entrega e, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        Map<String, Object> t = db.uno("SELECT t.titulo, t.curso_id, c.docente_id FROM tareas t JOIN cursos c ON c.id=t.curso_id WHERE t.id=?", id);
        if (t == null) throw Util.error(HttpStatus.NOT_FOUND, "Tarea no encontrada");
        acceso.exigirAcceso(u, Util.num(t.get("curso_id")));
        if ((e.texto() == null || e.texto().isBlank()) && (e.enlace() == null || e.enlace().isBlank()))
            throw Util.error(HttpStatus.BAD_REQUEST, "Escribe tu respuesta o pega un enlace a tu trabajo");
        Map<String, Object> prev = db.uno("SELECT nota FROM entregas WHERE tarea_id=? AND estudiante_id=?", id, u.id());
        if (prev != null && prev.get("nota") != null) throw Util.error(HttpStatus.CONFLICT, "Esta entrega ya fue calificada");
        db.act("INSERT INTO entregas (tarea_id,estudiante_id,texto,enlace) VALUES (?,?,?,?) ON DUPLICATE KEY UPDATE texto=VALUES(texto), enlace=VALUES(enlace), fecha=NOW()",
                id, u.id(), e.texto(), e.enlace());
        notif.a(Util.num(t.get("docente_id")), "Nueva entrega", "Un estudiante entregó la tarea \"" + t.get("titulo") + "\".", true);
        return Map.of("mensaje", "Tarea entregada");
    }

    @GetMapping("/api/docente/cursos/{id}/entregas")
    public List<Map<String, Object>> entregas(@PathVariable long id, Authentication au) {
        acceso.exigirDuenio(Sesion.exigir(au), id);
        return db.lista("SELECT e.id,t.titulo AS tarea,u.nombre AS estudiante,e.texto,e.enlace,e.nota,e.comentario_docente,e.fecha" +
            " FROM entregas e JOIN tareas t ON t.id=e.tarea_id JOIN usuarios u ON u.id=e.estudiante_id WHERE t.curso_id=? ORDER BY e.nota IS NOT NULL, e.fecha DESC", id);
    }

    @PostMapping("/api/docente/entregas/{id}/calificar")
    public Map<String, Object> calificar(@PathVariable long id, @RequestBody Calificacion c, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        Map<String, Object> e = db.uno("SELECT e.estudiante_id, t.curso_id, t.titulo FROM entregas e JOIN tareas t ON t.id=e.tarea_id WHERE e.id=?", id);
        if (e == null) throw Util.error(HttpStatus.NOT_FOUND, "Entrega no encontrada");
        acceso.exigirDuenio(u, Util.num(e.get("curso_id")));
        if (c.nota() == null || c.nota() < 0 || c.nota() > 20) throw Util.error(HttpStatus.BAD_REQUEST, "La nota va de 0 a 20");
        db.act("UPDATE entregas SET nota=?, comentario_docente=? WHERE id=?", c.nota(), c.comentario(), id);
        long est = Util.num(e.get("estudiante_id"));
        gamif.sumarXp(est, 30, "Tarea calificada");
        notif.a(est, "Tarea calificada", "Tu tarea \"" + e.get("titulo") + "\" tiene nota " + c.nota() + "/20.", true);
        return Map.of("mensaje", "Calificación guardada");
    }

    // ---------- Resultados del estudiante ----------
    @GetMapping("/api/mis/resultados")
    public Map<String, Object> misResultados(Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("evaluaciones", db.lista("SELECT e.titulo,c.titulo AS curso,r.nota,r.estado,r.comentario,e.nota_minima,r.fecha FROM resultados r JOIN evaluaciones e ON e.id=r.evaluacion_id JOIN cursos c ON c.id=e.curso_id WHERE r.estudiante_id=? ORDER BY r.fecha DESC", u.id()));
        r.put("tareas", db.lista("SELECT t.titulo,c.titulo AS curso,e.nota,e.comentario_docente FROM entregas e JOIN tareas t ON t.id=e.tarea_id JOIN cursos c ON c.id=t.curso_id WHERE e.estudiante_id=? ORDER BY e.fecha DESC", u.id()));
        return r;
    }
}
