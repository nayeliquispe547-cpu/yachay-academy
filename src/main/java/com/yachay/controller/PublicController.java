package com.yachay.controller;

import com.yachay.config.Db;
import com.yachay.service.Configuracion;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** Datos públicos para la página principal (visitantes). */
@RestController
@RequestMapping("/api/publico")
public class PublicController {
    private final Db db;
    private final Configuracion config;

    public PublicController(Db db, Configuracion config) { this.db = db; this.config = config; }

    @GetMapping("/configuracion")
    public Map<String, String> configuracion() { return config.todo(); }

    @GetMapping("/estadisticas")
    public Map<String, Object> estadisticas() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("estudiantes", db.num("SELECT COUNT(*) FROM usuarios WHERE rol='ESTUDIANTE'"));
        m.put("cursos", db.num("SELECT COUNT(*) FROM cursos WHERE estado='APROBADO'"));
        m.put("docentes", db.num("SELECT COUNT(*) FROM usuarios WHERE rol='DOCENTE'"));
        m.put("certificados", db.num("SELECT COUNT(*) FROM certificados"));
        m.put("categorias", db.num("SELECT COUNT(*) FROM categorias"));
        m.put("horas", Math.round(db.dbl("SELECT COALESCE(SUM(duracion_min),0)/60 FROM lecciones")));
        return m;
    }

    @GetMapping("/categorias")
    public List<Map<String, Object>> categorias() {
        return db.lista("SELECT id,nombre,icono,color FROM categorias ORDER BY id");
    }

    @GetMapping("/ranking")
    public List<Map<String, Object>> ranking() {
        return db.lista("SELECT nombre,xp,nivel,racha FROM usuarios WHERE rol='ESTUDIANTE' AND estado='ACTIVO' ORDER BY xp DESC LIMIT 10");
    }
}
