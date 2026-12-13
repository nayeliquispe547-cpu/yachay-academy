package com.yachay.service;

import com.yachay.config.Db;
import com.yachay.config.Util;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class CursoServicio {
    private final Db db;

    public CursoServicio(Db db) { this.db = db; }

    /** Solo se puede eliminar un curso que no tenga estudiantes ni pagos. */
    @Transactional
    public void eliminar(long id) {
        if (db.num("SELECT COUNT(*) FROM inscripciones WHERE curso_id=?", id) > 0 || db.num("SELECT COUNT(*) FROM pagos WHERE curso_id=?", id) > 0)
            throw Util.error(HttpStatus.CONFLICT, "El curso tiene estudiantes o pagos registrados, no se puede eliminar.");
        db.act("DELETE FROM favoritos WHERE curso_id=?", id);
        db.act("DELETE FROM resenas WHERE curso_id=?", id);
        db.act("DELETE FROM certificados WHERE curso_id=?", id);
        db.act("DELETE FROM ruta_cursos WHERE curso_id=?", id);
        db.act("UPDATE publicaciones SET curso_id=NULL WHERE curso_id=?", id);
        db.act("DELETE FROM cursos WHERE id=?", id);   // módulos, clases, materiales, evaluaciones y tareas se borran en cascada
    }
}
