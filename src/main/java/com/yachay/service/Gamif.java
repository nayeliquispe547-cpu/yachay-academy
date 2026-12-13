package com.yachay.service;

import com.yachay.config.Db;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

/** XP, niveles, rachas, insignias y avance de los cursos. */
@Component
public class Gamif {
    private final Db db;
    private final Notificador notif;

    public Gamif(Db db, Notificador notif) { this.db = db; this.notif = notif; }

    public void sumarXp(long uid, int puntos, String motivo) {
        db.act("UPDATE usuarios SET xp = xp + ? WHERE id=?", puntos, uid);
        db.act("UPDATE usuarios SET nivel = FLOOR(xp / 300) + 1 WHERE id=?", uid);
        db.act("INSERT INTO xp_movimientos (usuario_id,puntos,motivo) VALUES (?,?,?)", uid, puntos, motivo);
        revisarInsignias(uid);
    }

    public void marcarActividad(long uid) {
        Map<String, Object> u = db.uno("SELECT racha, ultima_actividad FROM usuarios WHERE id=?", uid);
        if (u == null) return;
        LocalDate hoy = LocalDate.now();
        Object ult = u.get("ultima_actividad");
        LocalDate d = ult == null ? null : LocalDate.parse(ult.toString());
        long racha = com.yachay.config.Util.num(u.get("racha"));
        if (hoy.equals(d)) return;
        racha = (d != null && d.equals(hoy.minusDays(1))) ? racha + 1 : 1;
        db.act("UPDATE usuarios SET racha=?, ultima_actividad=? WHERE id=?", racha, java.sql.Date.valueOf(hoy), uid);
    }

    /** Avance del curso (solo lectura). */
    public Map<String, Object> calcular(long uid, long cursoId) {
        long total = db.num("SELECT COUNT(*) FROM lecciones WHERE curso_id=?", cursoId);
        long hechas = db.num("SELECT COUNT(*) FROM progreso_lecciones p JOIN lecciones l ON l.id=p.leccion_id WHERE p.estudiante_id=? AND l.curso_id=?", uid, cursoId);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("completadas", hechas);
        m.put("total", total);
        m.put("porcentaje", total == 0 ? 0 : Math.round(hechas * 100.0 / total));
        return m;
    }

    /** Recalcula y guarda el avance del estudiante en el curso. */
    public Map<String, Object> actualizarProgreso(long uid, long cursoId) {
        Map<String, Object> m = calcular(uid, cursoId);
        db.act("UPDATE inscripciones SET progreso=? WHERE estudiante_id=? AND curso_id=?", m.get("porcentaje"), uid, cursoId);
        return m;
    }

    private void revisarInsignias(long uid) {
        Map<String, Object> u = db.uno("SELECT xp, racha FROM usuarios WHERE id=?", uid);
        if (u == null) return;
        if (db.num("SELECT COUNT(*) FROM progreso_lecciones WHERE estudiante_id=?", uid) >= 1) otorgar(uid, 1);
        if (com.yachay.config.Util.num(u.get("racha")) >= 7) otorgar(uid, 2);
        if (com.yachay.config.Util.num(u.get("xp")) >= 1000) otorgar(uid, 3);
        if (db.num("SELECT COUNT(*) FROM inscripciones WHERE estudiante_id=? AND progreso>=100", uid) >= 3) otorgar(uid, 4);
    }

    private void otorgar(long uid, long insigniaId) {
        if (db.act("INSERT IGNORE INTO usuario_insignias (usuario_id,insignia_id) VALUES (?,?)", uid, insigniaId) > 0) {
            Map<String, Object> i = db.uno("SELECT nombre, icono FROM insignias WHERE id=?", insigniaId);
            if (i != null) notif.a(uid, "¡Nueva insignia!", i.get("icono") + " Desbloqueaste la insignia \"" + i.get("nombre") + "\".", false);
        }
    }
}
