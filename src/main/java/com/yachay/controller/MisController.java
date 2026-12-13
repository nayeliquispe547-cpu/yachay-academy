package com.yachay.controller;

import com.yachay.config.Db;
import com.yachay.config.Util;
import com.yachay.security.Sesion;
import com.yachay.security.UsuarioAuth;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Datos del estudiante que inició sesión. */
@RestController
@RequestMapping("/api/mis")
public class MisController {
    private final Db db;

    public MisController(Db db) { this.db = db; }

    @GetMapping("/resumen")
    public Map<String, Object> resumen(Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        Map<String, Object> m = new LinkedHashMap<>(db.uno("SELECT nombre,xp,nivel,racha FROM usuarios WHERE id=?", u.id()));
        m.put("posicion", db.num("SELECT COUNT(*)+1 FROM usuarios WHERE rol='ESTUDIANTE' AND xp > (SELECT xp FROM usuarios WHERE id=?)", u.id()));
        m.put("cursos", db.num("SELECT COUNT(*) FROM inscripciones WHERE estudiante_id=?", u.id()));
        m.put("completados", db.num("SELECT COUNT(*) FROM inscripciones WHERE estudiante_id=? AND progreso>=100", u.id()));
        m.put("lecciones", db.num("SELECT COUNT(*) FROM progreso_lecciones WHERE estudiante_id=?", u.id()));
        m.put("insignias", db.num("SELECT COUNT(*) FROM usuario_insignias WHERE usuario_id=?", u.id()));
        return m;
    }

    @GetMapping("/cursos")
    public List<Map<String, Object>> cursos(Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        return db.lista("SELECT c.id,c.titulo,c.imagen,c.gratis,c.horas,c.nivel,ca.nombre AS categoria,us.nombre AS docente,i.progreso," +
            " (SELECT COUNT(*) FROM lecciones l WHERE l.curso_id=c.id) AS lecciones," +
            " (SELECT COUNT(*) FROM certificados ce WHERE ce.estudiante_id=i.estudiante_id AND ce.curso_id=c.id) AS certificado" +
            " FROM inscripciones i JOIN cursos c ON c.id=i.curso_id JOIN usuarios us ON us.id=c.docente_id JOIN categorias ca ON ca.id=c.categoria_id WHERE i.estudiante_id=? ORDER BY i.fecha DESC", u.id());
    }

    @GetMapping("/pagos")
    public List<Map<String, Object>> pagos(Authentication au) {
        return db.lista("SELECT p.id,c.titulo AS curso,p.monto,p.metodo,p.estado,p.comprobante,p.fecha FROM pagos p JOIN cursos c ON c.id=p.curso_id WHERE p.estudiante_id=? ORDER BY p.fecha DESC", Sesion.exigir(au).id());
    }

    @GetMapping("/insignias")
    public List<Map<String, Object>> insignias(Authentication au) {
        return db.lista("SELECT i.id,i.nombre,i.descripcion,i.icono," +
            " (SELECT COUNT(*) FROM usuario_insignias ui WHERE ui.insignia_id=i.id AND ui.usuario_id=?) AS obtenida FROM insignias i ORDER BY i.id", Sesion.exigir(au).id());
    }

    @GetMapping("/favoritos")
    public List<Long> favoritos(Authentication au) {
        return db.lista("SELECT curso_id FROM favoritos WHERE estudiante_id=?", Sesion.exigir(au).id()).stream().map(m -> Util.num(m.get("curso_id"))).toList();
    }

    @PostMapping("/favoritos/{cursoId}")
    public Map<String, Object> favorito(@PathVariable long cursoId, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        boolean nuevo = db.act("INSERT IGNORE INTO favoritos (estudiante_id,curso_id) VALUES (?,?)", u.id(), cursoId) > 0;
        if (!nuevo) db.act("DELETE FROM favoritos WHERE estudiante_id=? AND curso_id=?", u.id(), cursoId);
        return Map.of("favorito", nuevo);
    }
}
