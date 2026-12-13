package com.yachay.service;

import com.yachay.config.Db;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/** Crea notificaciones dentro de la plataforma y, si está activado, envía alertas por correo. */
@Component
public class Notificador {
    private final Db db;
    private final ObjectProvider<JavaMailSender> correo;
    @Value("${yachay.correo-activo:false}") private boolean activo;
    @Value("${spring.mail.username:}") private String remitente;

    public Notificador(Db db, ObjectProvider<JavaMailSender> correo) { this.db = db; this.correo = correo; }

    public void a(long usuarioId, String titulo, String texto, boolean porCorreo) {
        db.act("INSERT INTO notificaciones (usuario_id,titulo,texto) VALUES (?,?,?)", usuarioId, titulo, texto);
        if (porCorreo && activo) enviar(usuarioId, titulo, texto);
    }

    private void enviar(long usuarioId, String titulo, String texto) {
        try {
            JavaMailSender m = correo.getIfAvailable();
            Map<String, Object> u = db.uno("SELECT email FROM usuarios WHERE id=?", usuarioId);
            if (m == null || u == null) return;
            SimpleMailMessage s = new SimpleMailMessage();
            s.setTo(String.valueOf(u.get("email")));
            s.setSubject("Yachay Academy: " + titulo);
            s.setText(texto + "\n\n— Yachay Academy");
            if (!remitente.isBlank()) s.setFrom(remitente);
            m.send(s);
        } catch (Exception e) { /* un fallo de correo no debe romper la operación */ }
    }
}
