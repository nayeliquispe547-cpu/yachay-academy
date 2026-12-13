package com.yachay.controller;

import com.yachay.config.Db;
import com.yachay.config.Util;
import com.yachay.security.Sesion;
import com.yachay.security.UsuarioAuth;
import com.yachay.service.CursoServicio;
import com.yachay.service.Configuracion;
import com.yachay.service.Notificador;
import org.springframework.transaction.annotation.Transactional;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin")
public class AdminController {
    record Estado(String estado) { }
    record Rol(String rol) { }
    record AsignarDocente(Long docenteId) { }
    record Aviso(String titulo, String texto) { }
    record Categoria(String nombre, String icono, String color) { }

    private final Db db;
    private final Notificador notif;
    private final CursoServicio cursosSrv;
    private final Configuracion config;

    public AdminController(Db db, Notificador notif, CursoServicio cursosSrv, Configuracion config) { this.db = db; this.notif = notif; this.cursosSrv = cursosSrv; this.config = config; }

    @GetMapping("/resumen")
    public Map<String, Object> resumen() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("usuarios", db.num("SELECT COUNT(*) FROM usuarios"));
        m.put("estudiantes", db.num("SELECT COUNT(*) FROM usuarios WHERE rol='ESTUDIANTE'"));
        m.put("docentes", db.num("SELECT COUNT(*) FROM usuarios WHERE rol='DOCENTE'"));
        m.put("cursos", db.num("SELECT COUNT(*) FROM cursos WHERE estado='APROBADO'"));
        m.put("pendientes", db.num("SELECT COUNT(*) FROM cursos WHERE estado='PENDIENTE'"));
        m.put("ingresos", db.dbl("SELECT COALESCE(SUM(monto),0) FROM pagos WHERE estado='PAGADO'"));
        m.put("actividad", db.lista("SELECT COALESCE(u.nombre,'Sistema') AS usuario,r.accion,r.detalle,r.fecha FROM registro_actividad r LEFT JOIN usuarios u ON u.id=r.usuario_id ORDER BY r.id DESC LIMIT 10"));
        return m;
    }

    @GetMapping("/usuarios")
    public List<Map<String, Object>> usuarios() {
        return db.lista("SELECT id,nombre,email,rol,estado,proveedor,xp,creado FROM usuarios ORDER BY id");
    }

    @PostMapping("/usuarios/{id}/estado")
    public Map<String, Object> estado(@PathVariable long id, @RequestBody Estado e, Authentication au) {
        UsuarioAuth yo = Sesion.exigir(au);
        if (!List.of("ACTIVO", "BLOQUEADO").contains(e.estado())) throw Util.error(HttpStatus.BAD_REQUEST, "Estado no válido");
        if (id == yo.id()) throw Util.error(HttpStatus.BAD_REQUEST, "No puedes bloquear tu propia cuenta");
        db.act("UPDATE usuarios SET estado=? WHERE id=?", e.estado(), id);
        db.act("INSERT INTO registro_actividad (usuario_id,accion,detalle) VALUES (?,?,?)", yo.id(), "USUARIO_" + e.estado(), "Usuario " + id);
        return Map.of("ok", true);
    }

    @PostMapping("/usuarios/{id}/rol")
    public Map<String, Object> rol(@PathVariable long id, @RequestBody Rol r, Authentication au) {
        UsuarioAuth yo = Sesion.exigir(au);
        if (!List.of("ESTUDIANTE", "DOCENTE", "ADMIN").contains(r.rol())) throw Util.error(HttpStatus.BAD_REQUEST, "Rol no válido");
        if (id == yo.id()) throw Util.error(HttpStatus.BAD_REQUEST, "No puedes cambiar tu propio rol");
        db.act("UPDATE usuarios SET rol=? WHERE id=?", r.rol(), id);
        db.act("INSERT INTO registro_actividad (usuario_id,accion,detalle) VALUES (?,?,?)", yo.id(), "ROL_CAMBIADO", "Usuario " + id + " ahora es " + r.rol());
        notif.a(id, "Tu rol cambió", "Ahora tu cuenta es de " + r.rol().toLowerCase() + ".", true);
        return Map.of("ok", true);
    }

    @GetMapping("/cursos")
    public List<Map<String, Object>> cursos() {
        return db.lista("SELECT c.id,c.titulo,c.estado,c.precio,c.gratis,c.docente_id,u.nombre AS docente,ca.nombre AS categoria," +
            " (SELECT COUNT(*) FROM inscripciones i WHERE i.curso_id=c.id) AS estudiantes FROM cursos c JOIN usuarios u ON u.id=c.docente_id JOIN categorias ca ON ca.id=c.categoria_id ORDER BY FIELD(c.estado,'PENDIENTE','APROBADO','RECHAZADO'), c.id");
    }

    @PostMapping("/cursos/{id}/estado")
    public Map<String, Object> estadoCurso(@PathVariable long id, @RequestBody Estado e, Authentication au) {
        UsuarioAuth yo = Sesion.exigir(au);
        if (!List.of("APROBADO", "RECHAZADO", "PENDIENTE").contains(e.estado())) throw Util.error(HttpStatus.BAD_REQUEST, "Estado no válido");
        Map<String, Object> c = db.uno("SELECT titulo, docente_id FROM cursos WHERE id=?", id);
        if (c == null) throw Util.error(HttpStatus.NOT_FOUND, "Curso no encontrado");
        db.act("UPDATE cursos SET estado=? WHERE id=?", e.estado(), id);
        db.act("INSERT INTO registro_actividad (usuario_id,accion,detalle) VALUES (?,?,?)", yo.id(), "CURSO_" + e.estado(), String.valueOf(c.get("titulo")));
        notif.a(Util.num(c.get("docente_id")), "Tu curso fue " + e.estado().toLowerCase(), "Curso: " + c.get("titulo"), true);
        return Map.of("ok", true);
    }

    @GetMapping("/pagos")
    public List<Map<String, Object>> pagos() {
        return db.lista("SELECT p.id,u.nombre AS estudiante,c.titulo AS curso,p.monto,p.metodo,p.referencia,p.estado,p.comprobante,p.fecha FROM pagos p JOIN usuarios u ON u.id=p.estudiante_id JOIN cursos c ON c.id=p.curso_id ORDER BY p.fecha DESC");
    }

    @PostMapping("/pagos/{id}/reembolsar")
    public Map<String, Object> reembolsar(@PathVariable long id, Authentication au) {
        UsuarioAuth yo = Sesion.exigir(au);
        Map<String, Object> p = db.uno("SELECT estudiante_id, curso_id, estado FROM pagos WHERE id=?", id);
        if (p == null) throw Util.error(HttpStatus.NOT_FOUND, "Pago no encontrado");
        if (!"PAGADO".equals(String.valueOf(p.get("estado")))) throw Util.error(HttpStatus.BAD_REQUEST, "Solo se reembolsan pagos aprobados");
        db.act("UPDATE pagos SET estado='REEMBOLSADO' WHERE id=?", id);
        db.act("DELETE FROM inscripciones WHERE estudiante_id=? AND curso_id=?", p.get("estudiante_id"), p.get("curso_id"));
        db.act("INSERT INTO registro_actividad (usuario_id,accion,detalle) VALUES (?,?,?)", yo.id(), "PAGO_REEMBOLSADO", "Pago " + id);
        notif.a(Util.num(p.get("estudiante_id")), "Reembolso procesado", "Se reembolsó tu pago y se quitó el acceso al curso.", true);
        return Map.of("ok", true);
    }

    // ---------- Categorías ----------
    @GetMapping("/categorias")
    public List<Map<String, Object>> categorias() {
        return db.lista("SELECT c.id,c.nombre,c.icono,c.color,(SELECT COUNT(*) FROM cursos k WHERE k.categoria_id=c.id) AS cursos FROM categorias c ORDER BY c.id");
    }

    @PostMapping("/categorias")
    public Map<String, Object> crearCategoria(@RequestBody Categoria c) {
        String nombre = c.nombre() == null ? "" : c.nombre().trim();
        if (nombre.length() < 2 || nombre.length() > 60) throw Util.error(HttpStatus.BAD_REQUEST, "Escribe un nombre de categoría (2 a 60 letras)");
        if (db.uno("SELECT id FROM categorias WHERE LOWER(nombre)=LOWER(?)", nombre) != null)
            throw Util.error(HttpStatus.CONFLICT, "Ya existe una categoría con ese nombre");
        long id = db.insertar("INSERT INTO categorias (nombre,icono,color) VALUES (?,?,?)", nombre, icono(c.icono), color(c.color));
        return Map.of("id", id, "mensaje", "Categoría creada");
    }

    @PostMapping("/categorias/{id}/editar")
    public Map<String, Object> editarCategoria(@PathVariable long id, @RequestBody Categoria c) {
        String nombre = c.nombre() == null ? "" : c.nombre().trim();
        if (nombre.length() < 2 || nombre.length() > 60) throw Util.error(HttpStatus.BAD_REQUEST, "Escribe un nombre de categoría (2 a 60 letras)");
        if (db.uno("SELECT id FROM categorias WHERE LOWER(nombre)=LOWER(?) AND id<>?", nombre, id) != null)
            throw Util.error(HttpStatus.CONFLICT, "Ya existe una categoría con ese nombre");
        db.act("UPDATE categorias SET nombre=?, icono=?, color=? WHERE id=?", nombre, icono(c.icono), color(c.color), id);
        return Map.of("mensaje", "Categoría actualizada");
    }

    @PostMapping("/categorias/{id}/eliminar")
    public Map<String, Object> eliminarCategoria(@PathVariable long id) {
        if (db.num("SELECT COUNT(*) FROM cursos WHERE categoria_id=?", id) > 0)
            throw Util.error(HttpStatus.CONFLICT, "No se puede eliminar: tiene cursos. Mueve esos cursos a otra categoría primero.");
        db.act("DELETE FROM categorias WHERE id=?", id);
        return Map.of("mensaje", "Categoría eliminada");
    }

    private static String icono(String i) { return i == null || i.isBlank() ? "📚" : i.trim().substring(0, Math.min(i.trim().length(), 8)); }
    private static String color(String c) { return c != null && c.matches("^#[0-9a-fA-F]{6}$") ? c : "#6a4fd6"; }

    /** Asigna (o cambia) el docente responsable de un curso. */
    @PostMapping("/cursos/{id}/docente")
    public Map<String, Object> asignarDocente(@PathVariable long id, @RequestBody AsignarDocente a, Authentication au) {
        UsuarioAuth yo = Sesion.exigir(au);
        if (a == null || a.docenteId() == null) throw Util.error(HttpStatus.BAD_REQUEST, "Elige un docente");
        Map<String, Object> d = db.uno("SELECT id, nombre FROM usuarios WHERE id=? AND rol='DOCENTE' AND estado='ACTIVO'", a.docenteId());
        if (d == null) throw Util.error(HttpStatus.BAD_REQUEST, "Ese usuario no es un docente activo");
        Map<String, Object> c = db.uno("SELECT titulo FROM cursos WHERE id=?", id);
        if (c == null) throw Util.error(HttpStatus.NOT_FOUND, "Curso no encontrado");
        db.act("UPDATE cursos SET docente_id=? WHERE id=?", a.docenteId(), id);
        db.act("INSERT INTO registro_actividad (usuario_id,accion,detalle) VALUES (?,?,?)", yo.id(), "CURSO_ASIGNADO", "Curso " + id + " asignado a " + d.get("nombre"));
        notif.a(a.docenteId(), "Se te asignó un curso", "Ahora eres docente de: " + c.get("titulo"), true);
        return Map.of("mensaje", "Curso asignado a " + d.get("nombre"));
    }

    // ---------- Módulos y lecciones (supervisión) ----------
    @GetMapping("/estructura")
    public List<Map<String, Object>> estructura() {
        return db.lista("SELECT l.id,l.titulo,l.tipo,l.duracion_min,l.gratis,c.id AS curso_id,c.titulo AS curso,m.titulo AS modulo" +
            " FROM lecciones l JOIN cursos c ON c.id=l.curso_id LEFT JOIN modulos m ON m.id=l.modulo_id" +
            " ORDER BY c.id, COALESCE(m.orden,9999), m.id, l.orden, l.id");
    }

    @PostMapping("/lecciones/{id}/eliminar")
    public Map<String, Object> eliminarLeccion(@PathVariable long id, Authentication au) {
        UsuarioAuth yo = Sesion.exigir(au);
        if (db.act("DELETE FROM lecciones WHERE id=?", id) == 0) throw Util.error(HttpStatus.NOT_FOUND, "Lección no encontrada");
        db.act("INSERT INTO registro_actividad (usuario_id,accion,detalle) VALUES (?,?,?)", yo.id(), "LECCION_ELIMINADA", "Lección " + id);
        return Map.of("mensaje", "Lección eliminada");
    }

    // ---------- Evaluaciones ----------
    @GetMapping("/evaluaciones")
    public List<Map<String, Object>> evaluaciones() {
        return db.lista("SELECT e.id,e.titulo,e.nota_minima,c.titulo AS curso," +
            " (SELECT COUNT(*) FROM preguntas p WHERE p.evaluacion_id=e.id) AS preguntas," +
            " (SELECT COUNT(*) FROM resultados r WHERE r.evaluacion_id=e.id) AS intentos," +
            " (SELECT COALESCE(ROUND(AVG(r.nota),1),0) FROM resultados r WHERE r.evaluacion_id=e.id) AS promedio," +
            " (SELECT COUNT(*) FROM resultados r WHERE r.evaluacion_id=e.id AND r.nota>=e.nota_minima) AS aprobados" +
            " FROM evaluaciones e JOIN cursos c ON c.id=e.curso_id ORDER BY c.id, e.id");
    }

    @GetMapping("/evaluaciones/{id}/resultados")
    public List<Map<String, Object>> resultadosEvaluacion(@PathVariable long id) {
        return db.lista("SELECT u.nombre,u.email,r.nota,r.estado,r.fecha FROM resultados r JOIN usuarios u ON u.id=r.estudiante_id WHERE r.evaluacion_id=? ORDER BY r.fecha DESC", id);
    }

    @PostMapping("/evaluaciones/{id}/eliminar")
    @Transactional
    public Map<String, Object> eliminarEvaluacion(@PathVariable long id, Authentication au) {
        UsuarioAuth yo = Sesion.exigir(au);
        db.act("DELETE FROM resultados WHERE evaluacion_id=?", id);
        if (db.act("DELETE FROM evaluaciones WHERE id=?", id) == 0) throw Util.error(HttpStatus.NOT_FOUND, "Evaluación no encontrada");
        db.act("INSERT INTO registro_actividad (usuario_id,accion,detalle) VALUES (?,?,?)", yo.id(), "EVALUACION_ELIMINADA", "Evaluación " + id);
        return Map.of("mensaje", "Evaluación eliminada");
    }

    // ---------- Reportes ----------
    @GetMapping("/reportes")
    public Map<String, Object> reportes() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("ventas", db.lista("SELECT c.titulo AS curso, COUNT(*) AS pagos, SUM(p.monto) AS total FROM pagos p JOIN cursos c ON c.id=p.curso_id WHERE p.estado='PAGADO' GROUP BY c.id, c.titulo ORDER BY total DESC"));
        m.put("matriculas", db.lista("SELECT c.titulo AS curso, COUNT(i.id) AS matriculas, COALESCE(ROUND(AVG(i.progreso)),0) AS progreso FROM cursos c LEFT JOIN inscripciones i ON i.curso_id=c.id WHERE c.estado='APROBADO' GROUP BY c.id, c.titulo ORDER BY matriculas DESC"));
        m.put("certificados", db.lista("SELECT c.titulo AS curso, COUNT(ce.id) AS emitidos FROM cursos c JOIN certificados ce ON ce.curso_id=c.id GROUP BY c.id, c.titulo ORDER BY emitidos DESC"));
        return m;
    }

    // ---------- Configuración ----------
    @GetMapping("/configuracion")
    public Map<String, String> configuracion() { return config.todo(); }

    @PostMapping("/configuracion")
    public Map<String, Object> guardarConfiguracion(@RequestBody Map<String, String> datos, Authentication au) {
        UsuarioAuth yo = Sesion.exigir(au);
        String error = config.guardar(datos);
        if (error != null) throw Util.error(HttpStatus.BAD_REQUEST, error);
        db.act("INSERT INTO registro_actividad (usuario_id,accion,detalle) VALUES (?,?,?)", yo.id(), "CONFIGURACION", "Datos de la academia actualizados");
        return Map.of("mensaje", "Configuración guardada");
    }

    /** Aviso para todos los usuarios activos. */
    @PostMapping("/notificaciones")
    public Map<String, Object> aviso(@RequestBody Aviso a) {
        if (a.titulo() == null || a.titulo().isBlank()) throw Util.error(HttpStatus.BAD_REQUEST, "Escribe el título del aviso");
        List<Map<String, Object>> todos = db.lista("SELECT id FROM usuarios WHERE estado='ACTIVO' AND (password_hash IS NULL OR password_hash<>'!')");
        todos.forEach(u -> notif.a(Util.num(u.get("id")), a.titulo().trim(), a.texto(), true));
        return Map.of("mensaje", "Aviso enviado a " + todos.size() + " usuarios");
    }

    @PostMapping("/comunidad/{id}/ocultar")
    public Map<String, Object> ocultar(@PathVariable long id) {
        db.act("UPDATE publicaciones SET estado='OCULTA' WHERE id=?", id);
        return Map.of("ok", true);
    }

    /** Elimina un usuario y todo lo que le pertenece (avance, pagos, mensajes, publicaciones…). */
    @PostMapping("/usuarios/{id}/eliminar")
    @Transactional
    public Map<String, Object> eliminarUsuario(@PathVariable long id, Authentication au) {
        UsuarioAuth yo = Sesion.exigir(au);
        if (id == yo.id()) throw Util.error(HttpStatus.BAD_REQUEST, "No puedes eliminar tu propia cuenta");
        Map<String, Object> u = db.uno("SELECT nombre, rol FROM usuarios WHERE id=?", id);
        if (u == null) throw Util.error(HttpStatus.NOT_FOUND, "Usuario no encontrado");
        if ("ADMIN".equals(String.valueOf(u.get("rol"))) && db.num("SELECT COUNT(*) FROM usuarios WHERE rol='ADMIN'") <= 1)
            throw Util.error(HttpStatus.BAD_REQUEST, "Debe quedar al menos un administrador");
        if (db.num("SELECT COUNT(*) FROM cursos WHERE docente_id=?", id) > 0)
            throw Util.error(HttpStatus.CONFLICT, "Este docente tiene cursos. Elimina o reasigna sus cursos primero.");
        db.act("DELETE FROM likes_publicaciones WHERE usuario_id=?", id);
        db.act("DELETE FROM comentarios WHERE usuario_id=?", id);
        db.act("DELETE FROM publicaciones WHERE usuario_id=?", id);
        for (String t : List.of("progreso_lecciones", "favoritos", "inscripciones", "pagos", "certificados", "resenas", "resultados", "entregas"))
            db.act("DELETE FROM " + t + " WHERE estudiante_id=?", id);
        db.act("DELETE FROM mensajes WHERE de_id=? OR para_id=?", id, id);
        for (String t : List.of("notificaciones", "xp_movimientos", "usuario_insignias", "reto_participaciones"))
            db.act("DELETE FROM " + t + " WHERE usuario_id=?", id);
        db.act("UPDATE registro_actividad SET usuario_id=NULL WHERE usuario_id=?", id);
        db.act("DELETE FROM usuarios WHERE id=?", id);
        db.act("INSERT INTO registro_actividad (usuario_id,accion,detalle) VALUES (?,?,?)", yo.id(), "USUARIO_ELIMINADO", String.valueOf(u.get("nombre")));
        return Map.of("ok", true);
    }

    @PostMapping("/cursos/{id}/eliminar")
    public Map<String, Object> eliminarCurso(@PathVariable long id, Authentication au) {
        UsuarioAuth yo = Sesion.exigir(au);
        Map<String, Object> c = db.uno("SELECT titulo FROM cursos WHERE id=?", id);
        if (c == null) throw Util.error(HttpStatus.NOT_FOUND, "Curso no encontrado");
        cursosSrv.eliminar(id);
        db.act("INSERT INTO registro_actividad (usuario_id,accion,detalle) VALUES (?,?,?)", yo.id(), "CURSO_ELIMINADO", String.valueOf(c.get("titulo")));
        return Map.of("ok", true);
    }

    /** Confirma un pago por Yape, Plin o transferencia y da acceso al curso. */
    @PostMapping("/pagos/{id}/confirmar")
    public Map<String, Object> confirmarPago(@PathVariable long id) {
        Map<String, Object> p = db.uno("SELECT p.estudiante_id, p.curso_id, p.estado, c.titulo FROM pagos p JOIN cursos c ON c.id=p.curso_id WHERE p.id=?", id);
        if (p == null) throw Util.error(HttpStatus.NOT_FOUND, "Pago no encontrado");
        if (!"PENDIENTE".equals(String.valueOf(p.get("estado")))) throw Util.error(HttpStatus.BAD_REQUEST, "Este pago no está pendiente");
        db.act("UPDATE pagos SET estado='PAGADO', comprobante=? WHERE id=?", String.format("B001-%06d", id), id);
        db.act("INSERT IGNORE INTO inscripciones (estudiante_id,curso_id) VALUES (?,?)", p.get("estudiante_id"), p.get("curso_id"));
        notif.a(Util.num(p.get("estudiante_id")), "Pago confirmado", "Ya puedes ver todas las clases de \"" + p.get("titulo") + "\".", true);
        return Map.of("ok", true);
    }

    @PostMapping("/pagos/{id}/rechazar")
    public Map<String, Object> rechazarPago(@PathVariable long id) {
        Map<String, Object> p = db.uno("SELECT p.estudiante_id, p.estado, c.titulo FROM pagos p JOIN cursos c ON c.id=p.curso_id WHERE p.id=?", id);
        if (p == null) throw Util.error(HttpStatus.NOT_FOUND, "Pago no encontrado");
        if (!"PENDIENTE".equals(String.valueOf(p.get("estado")))) throw Util.error(HttpStatus.BAD_REQUEST, "Este pago no está pendiente");
        db.act("UPDATE pagos SET estado='FALLIDO' WHERE id=?", id);
        notif.a(Util.num(p.get("estudiante_id")), "Pago rechazado", "No pudimos verificar tu pago de \"" + p.get("titulo") + "\". Revisa el número de operación e inténtalo de nuevo.", true);
        return Map.of("ok", true);
    }
}
