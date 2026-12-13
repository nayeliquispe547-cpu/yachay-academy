package com.yachay.config;

import com.yachay.security.UsuarioAuth;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Reglas de acceso a los cursos. */
@Component
public class Acceso {
    private final Db db;

    public Acceso(Db db) { this.db = db; }

    public boolean esDuenio(UsuarioAuth u, long cursoId) {
        if (u == null) return false;
        if ("ADMIN".equals(u.rol())) return true;
        return db.num("SELECT COUNT(*) FROM cursos WHERE id=? AND docente_id=?", cursoId, u.id()) > 0;
    }

    public boolean inscrito(UsuarioAuth u, long cursoId) {
        return u != null && db.num("SELECT COUNT(*) FROM inscripciones WHERE estudiante_id=? AND curso_id=?", u.id(), cursoId) > 0;
    }

    public boolean puedeVer(UsuarioAuth u, long cursoId) { return esDuenio(u, cursoId) || inscrito(u, cursoId); }

    public void exigirDuenio(UsuarioAuth u, long cursoId) {
        if (!esDuenio(u, cursoId)) throw Util.error(HttpStatus.FORBIDDEN, "Este curso no es tuyo");
    }

    public void exigirAcceso(UsuarioAuth u, long cursoId) {
        if (!puedeVer(u, cursoId)) throw Util.error(HttpStatus.FORBIDDEN, "Debes inscribirte en el curso");
    }
}
