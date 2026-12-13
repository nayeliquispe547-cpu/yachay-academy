package com.yachay.service;

import com.yachay.config.Db;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** Al arrancar, asigna la contraseña inicial a las cuentas ya registradas (las que tienen password_hash NULL). */
@Component
public class CuentasIniciales implements ApplicationRunner {
    private final Db db;
    private final PasswordEncoder enc;
    @Value("${yachay.cuentas.admin}") private String admin;
    @Value("${yachay.cuentas.docente}") private String docente;
    @Value("${yachay.cuentas.estudiante}") private String estudiante;
    @Value("${yachay.produccion:false}") private boolean produccion;

    public CuentasIniciales(Db db, PasswordEncoder enc) { this.db = db; this.enc = enc; }

    @Override
    public void run(ApplicationArguments args) {
        if (produccion && ("Admin2026!".equals(admin) || "Docente2026!".equals(docente) || "Estudiante2026!".equals(estudiante)))
            throw new IllegalStateException("Cambia las contraseñas iniciales (CLAVE_ADMIN, CLAVE_DOCENTE, CLAVE_ESTUDIANTE) antes de publicar");
        asignar("ADMIN", admin);
        asignar("DOCENTE", docente);
        asignar("ESTUDIANTE", estudiante);
    }

    private void asignar(String rol, String clave) {
        db.act("UPDATE usuarios SET password_hash=? WHERE rol=? AND password_hash IS NULL", enc.encode(clave), rol);
    }
}
