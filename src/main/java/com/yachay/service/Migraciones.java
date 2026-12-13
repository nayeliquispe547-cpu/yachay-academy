package com.yachay.service;

import com.yachay.config.Db;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/**
 * Al arrancar, deja la base de datos al día (sin que tengas que ejecutar scripts a mano):
 * evaluaciones mixtas (preguntas abiertas), foto de perfil grande. Es seguro ejecutarlo muchas veces.
 */
@Component
@Order(0)
public class Migraciones implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(Migraciones.class);
    private final Db db;

    public Migraciones(Db db) { this.db = db; }

    private boolean existeColumna(String tabla, String columna) {
        return db.num("SELECT COUNT(*) FROM information_schema.COLUMNS WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME=? AND COLUMN_NAME=?", tabla, columna) > 0;
    }

    private void ejecutar(String sql) {
        try { db.act(sql); } catch (Exception e) { log.warn("Migración omitida ({}): {}", sql.length() > 60 ? sql.substring(0, 60) + "…" : sql, e.getMessage()); }
    }

    @Override
    public void run(ApplicationArguments args) {
        ejecutar("ALTER TABLE usuarios MODIFY avatar MEDIUMTEXT NULL");
        ejecutar("ALTER TABLE preguntas MODIFY enunciado VARCHAR(500) NOT NULL");
        if (!existeColumna("preguntas", "tipo"))
            ejecutar("ALTER TABLE preguntas ADD COLUMN tipo ENUM('OPCION','ABIERTA') NOT NULL DEFAULT 'OPCION' AFTER enunciado");
        if (!existeColumna("resultados", "estado"))
            ejecutar("ALTER TABLE resultados ADD COLUMN estado ENUM('CALIFICADO','PENDIENTE') NOT NULL DEFAULT 'CALIFICADO'");
        if (!existeColumna("resultados", "correctas"))
            ejecutar("ALTER TABLE resultados ADD COLUMN correctas INT DEFAULT 0");
        if (!existeColumna("resultados", "comentario"))
            ejecutar("ALTER TABLE resultados ADD COLUMN comentario VARCHAR(255) NULL");
        ejecutar("ALTER TABLE resultados MODIFY nota DECIMAL(4,1) NULL");
        ejecutar("CREATE TABLE IF NOT EXISTS respuestas_abiertas (id INT AUTO_INCREMENT PRIMARY KEY, resultado_id INT NOT NULL, pregunta_id INT NOT NULL, "
               + "texto TEXT, nota DECIMAL(4,1) NULL, comentario VARCHAR(255), UNIQUE (resultado_id, pregunta_id), "
               + "FOREIGN KEY (resultado_id) REFERENCES resultados(id) ON DELETE CASCADE, FOREIGN KEY (pregunta_id) REFERENCES preguntas(id) ON DELETE CASCADE)");
    }
}
