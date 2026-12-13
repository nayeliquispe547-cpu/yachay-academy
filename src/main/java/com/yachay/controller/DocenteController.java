package com.yachay.controller;

import com.yachay.config.Acceso;
import com.yachay.config.Db;
import com.yachay.config.Util;
import com.yachay.security.Sesion;
import com.yachay.security.UsuarioAuth;
import com.yachay.service.CursoServicio;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/docente")
public class DocenteController {
    record NuevoCurso(String titulo, String descripcion, Long categoriaId, String nivel, Double precio, boolean gratis) { }
    record NuevoModulo(String titulo) { }
    record EditarCurso(String titulo, String descripcion, Long categoriaId, String nivel, Double precio, boolean gratis, String imagen) { }

    private final Db db;
    private final Acceso acceso;
    private final CursoServicio cursosSrv;

    public DocenteController(Db db, Acceso acceso, CursoServicio cursosSrv) { this.db = db; this.acceso = acceso; this.cursosSrv = cursosSrv; }

    private static int admin(UsuarioAuth u) { return "ADMIN".equals(u.rol()) ? 1 : 0; }

    @GetMapping("/resumen")
    public Map<String, Object> resumen(Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("cursos", db.num("SELECT COUNT(*) FROM cursos WHERE docente_id=? OR ?=1", u.id(), admin(u)));
        m.put("estudiantes", db.num("SELECT COUNT(DISTINCT i.estudiante_id) FROM inscripciones i JOIN cursos c ON c.id=i.curso_id WHERE c.docente_id=? OR ?=1", u.id(), admin(u)));
        m.put("ingresos", db.dbl("SELECT COALESCE(SUM(p.monto),0) FROM pagos p JOIN cursos c ON c.id=p.curso_id WHERE p.estado='PAGADO' AND (c.docente_id=? OR ?=1)", u.id(), admin(u)));
        m.put("valoracion", db.dbl("SELECT COALESCE(AVG(rating),0) FROM cursos WHERE rating>0 AND (docente_id=? OR ?=1)", u.id(), admin(u)));
        return m;
    }

    @GetMapping("/cursos")
    public List<Map<String, Object>> misCursos(Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        return db.lista("SELECT c.id,c.titulo,c.estado,c.precio,c.gratis,c.nivel,c.imagen,ca.nombre AS categoria," +
            " (SELECT COUNT(*) FROM inscripciones i WHERE i.curso_id=c.id) AS estudiantes," +
            " (SELECT COUNT(*) FROM lecciones l WHERE l.curso_id=c.id) AS lecciones" +
            " FROM cursos c JOIN categorias ca ON ca.id=c.categoria_id WHERE c.docente_id=? OR ?=1 ORDER BY c.id DESC", u.id(), admin(u));
    }

    /** Crea un curso: queda PENDIENTE hasta que el administrador lo apruebe (el administrador lo publica directo). */
    @PostMapping("/cursos")
    public Map<String, Object> crear(@RequestBody NuevoCurso n, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        if (n.titulo() == null || n.titulo().isBlank()) throw Util.error(HttpStatus.BAD_REQUEST, "Falta el título del curso");
        double precio = n.gratis() ? 0 : (n.precio() == null ? 0 : n.precio());
        if (!n.gratis() && precio <= 0) throw Util.error(HttpStatus.BAD_REQUEST, "Escribe el precio o marca el curso como gratuito");
        String nivel = List.of("PRINCIPIANTE", "INTERMEDIO", "AVANZADO").contains(n.nivel()) ? n.nivel() : "PRINCIPIANTE";
        long id = db.insertar("INSERT INTO cursos (titulo,descripcion,categoria_id,docente_id,nivel,precio,gratis,imagen,estado) VALUES (?,?,?,?,?,?,?,?,?)",
                n.titulo().trim(), n.descripcion(), n.categoriaId() == null ? 1 : n.categoriaId(), u.id(), nivel, precio, n.gratis(),
                "photo-1498050108023-c5249f4df085", admin(u) == 1 ? "APROBADO" : "PENDIENTE");
        db.act("INSERT INTO modulos (curso_id,titulo,orden) VALUES (?,?,1)", id, "Módulo 1");
        db.act("INSERT INTO registro_actividad (usuario_id,accion,detalle) VALUES (?,?,?)", u.id(), "CURSO_CREADO", n.titulo());
        db.lista("SELECT id FROM usuarios WHERE rol='ADMIN' AND estado='ACTIVO'").forEach(a ->
            db.act("INSERT INTO notificaciones (usuario_id,titulo,texto) VALUES (?,?,?)", a.get("id"), "Curso pendiente", "El curso \"" + n.titulo() + "\" espera tu aprobación."));
        return Map.of("id", id, "mensaje", admin(u) == 1 ? "Curso publicado" : "Curso enviado. El administrador lo revisará para publicarlo.");
    }

    @GetMapping("/cursos/{id}/modulos")
    public List<Map<String, Object>> modulos(@PathVariable long id, Authentication au) {
        acceso.exigirDuenio(Sesion.exigir(au), id);
        return db.lista("SELECT id,titulo,orden FROM modulos WHERE curso_id=? ORDER BY orden", id);
    }

    @PostMapping("/cursos/{id}/modulos")
    public Map<String, Object> nuevoModulo(@PathVariable long id, @RequestBody NuevoModulo m, Authentication au) {
        acceso.exigirDuenio(Sesion.exigir(au), id);
        if (m.titulo() == null || m.titulo().isBlank()) throw Util.error(HttpStatus.BAD_REQUEST, "Escribe el título del módulo");
        long orden = db.num("SELECT COUNT(*) FROM modulos WHERE curso_id=?", id) + 1;
        return Map.of("id", db.insertar("INSERT INTO modulos (curso_id,titulo,orden) VALUES (?,?,?)", id, m.titulo().trim(), orden));
    }

    @GetMapping("/estudiantes")
    public List<Map<String, Object>> estudiantes(Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        return db.lista("SELECT u.id,u.nombre,u.email,c.titulo AS curso,i.progreso FROM inscripciones i JOIN usuarios u ON u.id=i.estudiante_id" +
            " JOIN cursos c ON c.id=i.curso_id WHERE c.docente_id=? OR ?=1 ORDER BY c.titulo,u.nombre", u.id(), admin(u));
    }

    /** Todo el contenido del curso para el editor del docente. */
    @GetMapping("/cursos/{id}/contenido")
    public Map<String, Object> contenido(@PathVariable long id, Authentication au) {
        acceso.exigirDuenio(Sesion.exigir(au), id);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("curso", db.uno("SELECT id,titulo,descripcion,categoria_id,nivel,precio,gratis,imagen,estado FROM cursos WHERE id=?", id));
        m.put("modulos", db.lista("SELECT id,titulo,orden FROM modulos WHERE curso_id=? ORDER BY orden, id", id));
        m.put("lecciones", db.lista("SELECT id,modulo_id,titulo,tipo,video_url,contenido,imagen,orden,gratis,duracion_min FROM lecciones WHERE curso_id=? ORDER BY orden, id", id));
        m.put("materiales", db.lista("SELECT id,titulo,archivo_url,tipo FROM materiales WHERE curso_id=? ORDER BY id", id));
        return m;
    }

    @PostMapping("/cursos/{id}/editar")
    public Map<String, Object> editar(@PathVariable long id, @RequestBody EditarCurso e, Authentication au) {
        acceso.exigirDuenio(Sesion.exigir(au), id);
        if (e.titulo() == null || e.titulo().isBlank()) throw Util.error(HttpStatus.BAD_REQUEST, "Falta el título del curso");
        double precio = e.gratis() ? 0 : (e.precio() == null ? 0 : e.precio());
        if (!e.gratis() && precio <= 0) throw Util.error(HttpStatus.BAD_REQUEST, "Escribe el precio o marca el curso como gratuito");
        String nivel = List.of("PRINCIPIANTE", "INTERMEDIO", "AVANZADO").contains(e.nivel()) ? e.nivel() : "PRINCIPIANTE";
        db.act("UPDATE cursos SET titulo=?, descripcion=?, categoria_id=?, nivel=?, precio=?, gratis=?, imagen=COALESCE(NULLIF(?, ''), imagen) WHERE id=?",
                e.titulo().trim(), e.descripcion(), e.categoriaId() == null ? 1 : e.categoriaId(), nivel, precio, e.gratis(), e.imagen(), id);
        if (e.gratis()) db.act("UPDATE lecciones SET gratis=TRUE WHERE curso_id=?", id);   // en un curso gratis todas las clases son abiertas
        return Map.of("mensaje", "Curso actualizado");
    }

    @PostMapping("/cursos/{id}/eliminar")
    public Map<String, Object> eliminar(@PathVariable long id, Authentication au) {
        acceso.exigirDuenio(Sesion.exigir(au), id);
        cursosSrv.eliminar(id);
        return Map.of("mensaje", "Curso eliminado");
    }

    @PostMapping("/modulos/{id}/renombrar")
    public Map<String, Object> renombrarModulo(@PathVariable long id, @RequestBody NuevoModulo m, Authentication au) {
        Map<String, Object> mod = db.uno("SELECT curso_id FROM modulos WHERE id=?", id);
        if (mod == null) throw Util.error(HttpStatus.NOT_FOUND, "Módulo no encontrado");
        acceso.exigirDuenio(Sesion.exigir(au), Util.num(mod.get("curso_id")));
        if (m.titulo() == null || m.titulo().isBlank()) throw Util.error(HttpStatus.BAD_REQUEST, "Escribe el título del módulo");
        db.act("UPDATE modulos SET titulo=? WHERE id=?", m.titulo().trim(), id);
        return Map.of("ok", true);
    }

    @PostMapping("/modulos/{id}/eliminar")
    public Map<String, Object> eliminarModulo(@PathVariable long id, Authentication au) {
        Map<String, Object> mod = db.uno("SELECT curso_id FROM modulos WHERE id=?", id);
        if (mod == null) throw Util.error(HttpStatus.NOT_FOUND, "Módulo no encontrado");
        acceso.exigirDuenio(Sesion.exigir(au), Util.num(mod.get("curso_id")));
        if (db.num("SELECT COUNT(*) FROM lecciones WHERE modulo_id=?", id) > 0) throw Util.error(HttpStatus.CONFLICT, "Elimina o mueve primero las clases de este módulo");
        db.act("DELETE FROM modulos WHERE id=?", id);
        return Map.of("ok", true);
    }
}
