package com.yachay.chatbot;

import com.yachay.config.Db;
import com.yachay.security.UsuarioAuth;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;

/** Arma, con datos reales de MySQL, el texto de contexto que se entrega a Gemini (consultas con parámetros, sin concatenar SQL). */
@Component
public class ContextoUsuario {
    private final Db db;

    public ContextoUsuario(Db db) { this.db = db; }

    private static String t(Object o) { return o == null ? "—" : String.valueOf(o); }

    /** Contexto del usuario autenticado (o null si es invitado). */
    public String deUsuario(UsuarioAuth u, Long cursoId) {
        StringBuilder s = new StringBuilder();
        if (u == null) {
            s.append("USUARIO: invitado (no ha iniciado sesión). No conoces sus datos personales ni su progreso; ")
             .append("si pregunta por ellos, invítalo a iniciar sesión en Yachay Academy.\n");
        } else {
            Map<String, Object> p = db.uno("SELECT nombre,email,rol,xp,nivel,racha FROM usuarios WHERE id=?", u.id());
            if (p == null) return deUsuario(null, cursoId);
            s.append("USUARIO AUTENTICADO: ").append(t(p.get("nombre"))).append(" (").append(t(p.get("email"))).append(")\n")
             .append("ROL: ").append(t(p.get("rol"))).append("\n");
            if ("DOCENTE".equals(p.get("rol")) || "ADMIN".equals(p.get("rol"))) docente(s, u);
            else estudiante(s, u, p);
        }
        if (cursoId != null) curso(s, u, cursoId);
        catalogo(s);
        return s.toString();
    }

    private void estudiante(StringBuilder s, UsuarioAuth u, Map<String, Object> p) {
        s.append("PUNTOS XP: ").append(t(p.get("xp"))).append(" · NIVEL: ").append(t(p.get("nivel"))).append(" · RACHA: ").append(t(p.get("racha"))).append(" días\n");
        List<Map<String, Object>> cs = db.lista(
            "SELECT c.titulo, i.progreso FROM inscripciones i JOIN cursos c ON c.id=i.curso_id WHERE i.estudiante_id=? ORDER BY i.progreso DESC LIMIT 20", u.id());
        s.append("CURSOS EN LOS QUE ESTÁ INSCRITO (").append(cs.size()).append("):\n");
        if (cs.isEmpty()) s.append("  (ninguno todavía)\n");
        for (Map<String, Object> c : cs) {
            long pr = ((Number) c.get("progreso")).longValue();
            s.append("  - ").append(t(c.get("titulo"))).append(": ").append(pr).append("% de avance, estado ").append(pr >= 100 ? "COMPLETADO" : "EN_PROGRESO").append("\n");
        }
        List<Map<String, Object>> ev = db.lista(
            "SELECT e.titulo, c.titulo AS curso, r.nota, r.estado, e.nota_minima FROM resultados r JOIN evaluaciones e ON e.id=r.evaluacion_id " +
            "JOIN cursos c ON c.id=e.curso_id WHERE r.estudiante_id=? ORDER BY r.fecha DESC LIMIT 8", u.id());
        s.append("EVALUACIONES RECIENTES:\n");
        if (ev.isEmpty()) s.append("  (aún no ha rendido evaluaciones)\n");
        for (Map<String, Object> e : ev)
            s.append("  - ").append(t(e.get("titulo"))).append(" (").append(t(e.get("curso"))).append("): ")
             .append(e.get("nota") == null ? "en revisión del docente" : e.get("nota") + "/20, mínimo " + e.get("nota_minima")).append("\n");
        List<Map<String, Object>> ce = db.lista(
            "SELECT c.titulo, f.codigo FROM certificados f JOIN cursos c ON c.id=f.curso_id WHERE f.estudiante_id=? ORDER BY f.emitido DESC LIMIT 10", u.id());
        s.append("CERTIFICADOS EMITIDOS: ").append(ce.isEmpty() ? "ninguno todavía" : "").append("\n");
        for (Map<String, Object> c : ce) s.append("  - ").append(t(c.get("titulo"))).append(" (código ").append(t(c.get("codigo"))).append(")\n");
        long pend = db.num("SELECT COUNT(*) FROM pagos WHERE estudiante_id=? AND estado='PENDIENTE'", u.id());
        if (pend > 0) s.append("PAGOS PENDIENTES DE VALIDAR: ").append(pend).append("\n");
    }

    private void docente(StringBuilder s, UsuarioAuth u) {
        List<Map<String, Object>> cs = db.lista(
            "SELECT c.titulo, c.estado, (SELECT COUNT(*) FROM inscripciones i WHERE i.curso_id=c.id) AS estudiantes, " +
            "(SELECT COUNT(*) FROM resultados r JOIN evaluaciones e ON e.id=r.evaluacion_id WHERE e.curso_id=c.id AND r.estado='PENDIENTE') AS por_corregir " +
            "FROM cursos c WHERE c.docente_id=? ORDER BY c.titulo LIMIT 20", u.id());
        s.append("CURSOS QUE DICTA (").append(cs.size()).append("):\n");
        for (Map<String, Object> c : cs)
            s.append("  - ").append(t(c.get("titulo"))).append(": ").append(t(c.get("estudiantes"))).append(" estudiantes, estado ").append(t(c.get("estado")))
             .append(", evaluaciones por corregir: ").append(t(c.get("por_corregir"))).append("\n");
    }

    private void curso(StringBuilder s, UsuarioAuth u, long cursoId) {
        Map<String, Object> c = db.uno("SELECT c.titulo,c.descripcion,c.nivel,c.precio,c.gratis,u.nombre AS docente FROM cursos c JOIN usuarios u ON u.id=c.docente_id WHERE c.id=? AND c.estado='APROBADO'", cursoId);
        if (c == null) return;
        s.append("CURSO QUE EL USUARIO ESTÁ VIENDO AHORA: ").append(t(c.get("titulo"))).append(" · nivel ").append(t(c.get("nivel")))
         .append(" · docente ").append(t(c.get("docente"))).append(" · ").append(Boolean.TRUE.equals(c.get("gratis")) || "1".equals(String.valueOf(c.get("gratis"))) ? "GRATIS" : "S/ " + c.get("precio")).append("\n")
         .append("  Descripción: ").append(t(c.get("descripcion"))).append("\n");
        List<Map<String, Object>> ls = db.lista("SELECT titulo FROM lecciones WHERE curso_id=? ORDER BY orden,id LIMIT 25", cursoId);
        if (!ls.isEmpty()) {
            s.append("  Clases: ");
            for (int i = 0; i < ls.size(); i++) s.append(i == 0 ? "" : "; ").append(t(ls.get(i).get("titulo")));
            s.append("\n");
        }
    }

    private void catalogo(StringBuilder s) {
        List<Map<String, Object>> cs = db.lista("SELECT titulo,precio,gratis,nivel FROM cursos WHERE estado='APROBADO' ORDER BY gratis DESC, titulo LIMIT 25");
        s.append("CATÁLOGO PÚBLICO DE CURSOS:\n");
        for (Map<String, Object> c : cs)
            s.append("  - ").append(t(c.get("titulo"))).append(" (").append(t(c.get("nivel"))).append(", ")
             .append(Boolean.TRUE.equals(c.get("gratis")) || "1".equals(String.valueOf(c.get("gratis"))) ? "gratis" : "S/ " + c.get("precio")).append(")\n");
    }
}
