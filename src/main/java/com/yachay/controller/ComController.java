package com.yachay.controller;

import com.yachay.config.Db;
import com.yachay.config.Util;
import com.yachay.security.Sesion;
import com.yachay.security.UsuarioAuth;
import com.yachay.service.Notificador;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Comunicación: mensajes, notificaciones y comunidad (publicaciones, comentarios y respuestas). */
@RestController
public class ComController {
    record NuevoMensaje(Long paraId, String texto) { }
    record NuevaPublicacion(String tipo, String titulo, String contenido, Long cursoId) { }
    record NuevoComentario(String texto, Long padreId) { }

    private final Db db;
    private final Notificador notif;

    public ComController(Db db, Notificador notif) { this.db = db; this.notif = notif; }

    // ---------- Mensajes ----------
    @GetMapping("/api/mis/contactos")
    public List<Map<String, Object>> contactos(Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        return switch (u.rol()) {
            case "DOCENTE" -> db.lista("SELECT DISTINCT us.id,us.nombre,us.rol FROM inscripciones i JOIN cursos c ON c.id=i.curso_id JOIN usuarios us ON us.id=i.estudiante_id WHERE c.docente_id=? ORDER BY us.nombre", u.id());
            case "ADMIN" -> db.lista("SELECT id,nombre,rol FROM usuarios WHERE id<>? AND estado='ACTIVO' AND password_hash<>'!' ORDER BY nombre", u.id());
            default -> db.lista("SELECT id,nombre,rol FROM usuarios WHERE rol IN ('DOCENTE','ADMIN') AND estado='ACTIVO' ORDER BY nombre");
        };
    }

    @GetMapping("/api/mensajes")
    public List<Map<String, Object>> mensajes(Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        return db.lista("SELECT m.id,m.de_id,m.para_id,m.texto,m.leido,m.fecha,ud.nombre AS de_nombre,up.nombre AS para_nombre FROM mensajes m" +
            " JOIN usuarios ud ON ud.id=m.de_id JOIN usuarios up ON up.id=m.para_id WHERE m.de_id=? OR m.para_id=? ORDER BY m.fecha DESC LIMIT 100", u.id(), u.id());
    }

    @PostMapping("/api/mensajes")
    public Map<String, Object> enviar(@RequestBody NuevoMensaje m, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        if (m.paraId() == null || m.texto() == null || m.texto().isBlank()) throw Util.error(HttpStatus.BAD_REQUEST, "Elige a quién escribir y redacta el mensaje");
        if (m.paraId() == u.id()) throw Util.error(HttpStatus.BAD_REQUEST, "No puedes escribirte a ti mismo");
        if (db.uno("SELECT id FROM usuarios WHERE id=? AND estado='ACTIVO'", m.paraId()) == null) throw Util.error(HttpStatus.NOT_FOUND, "Destinatario no encontrado");
        db.act("INSERT INTO mensajes (de_id,para_id,texto) VALUES (?,?,?)", u.id(), m.paraId(), m.texto().trim());
        Map<String, Object> yo = db.uno("SELECT nombre FROM usuarios WHERE id=?", u.id());
        notif.a(m.paraId(), "Nuevo mensaje de " + yo.get("nombre"), m.texto().trim(), true);
        return Map.of("mensaje", "Mensaje enviado");
    }

    @PostMapping("/api/mensajes/leer")
    public Map<String, Object> leerMensajes(Authentication au) {
        db.act("UPDATE mensajes SET leido=TRUE WHERE para_id=?", Sesion.exigir(au).id());
        return Map.of("ok", true);
    }

    // ---------- Notificaciones ----------
    @GetMapping("/api/notificaciones")
    public List<Map<String, Object>> notificaciones(Authentication au) {
        return db.lista("SELECT id,titulo,texto,leida,fecha FROM notificaciones WHERE usuario_id=? ORDER BY fecha DESC, id DESC LIMIT 50", Sesion.exigir(au).id());
    }

    @GetMapping("/api/notificaciones/sin-leer")
    public Map<String, Object> sinLeer(Authentication au) {
        long id = Sesion.exigir(au).id();
        return Map.of("notificaciones", db.num("SELECT COUNT(*) FROM notificaciones WHERE usuario_id=? AND leida=FALSE", id),
                      "mensajes", db.num("SELECT COUNT(*) FROM mensajes WHERE para_id=? AND leido=FALSE", id));
    }

    @PostMapping("/api/notificaciones/leer")
    public Map<String, Object> leerNotificaciones(Authentication au) {
        db.act("UPDATE notificaciones SET leida=TRUE WHERE usuario_id=?", Sesion.exigir(au).id());
        return Map.of("ok", true);
    }

    // ---------- Comunidad ----------
    @GetMapping("/api/comunidad")
    public List<Map<String, Object>> comunidad(Authentication au) {
        UsuarioAuth u = Sesion.de(au);
        List<Map<String, Object>> posts = db.lista(
            "SELECT p.id,p.tipo,p.titulo,p.contenido,p.fecha,p.curso_id,u.nombre AS autor,u.rol AS autor_rol,c.titulo AS grupo," +
            " (SELECT COUNT(*) FROM likes_publicaciones l WHERE l.publicacion_id=p.id) AS likes," +
            " (SELECT COUNT(*) FROM likes_publicaciones l WHERE l.publicacion_id=p.id AND l.usuario_id=?) AS yo_like" +
            " FROM publicaciones p JOIN usuarios u ON u.id=p.usuario_id LEFT JOIN cursos c ON c.id=p.curso_id WHERE p.estado='VISIBLE' ORDER BY p.fecha DESC LIMIT 50", u == null ? 0 : u.id());
        for (Map<String, Object> p : posts) {
            p.put("comentarios", db.lista("SELECT c.id,c.padre_id,c.texto,c.fecha,u.nombre AS autor FROM comentarios c JOIN usuarios u ON u.id=c.usuario_id WHERE c.publicacion_id=? ORDER BY c.fecha, c.id", p.get("id")));
        }
        return posts;
    }

    @PostMapping("/api/comunidad")
    public Map<String, Object> publicar(@RequestBody NuevaPublicacion p, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        if (p.contenido() == null || p.contenido().isBlank()) throw Util.error(HttpStatus.BAD_REQUEST, "Escribe algo para publicar");
        String tipo = List.of("PUBLICACION", "PREGUNTA", "PROYECTO").contains(p.tipo()) ? p.tipo() : "PUBLICACION";
        long id = db.insertar("INSERT INTO publicaciones (usuario_id,curso_id,tipo,titulo,contenido) VALUES (?,?,?,?,?)", u.id(), p.cursoId(), tipo, p.titulo(), p.contenido().trim());
        return Map.of("id", id);
    }

    @PostMapping("/api/comunidad/{id}/like")
    public Map<String, Object> like(@PathVariable long id, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        if (db.act("INSERT IGNORE INTO likes_publicaciones (publicacion_id,usuario_id) VALUES (?,?)", id, u.id()) == 0)
            db.act("DELETE FROM likes_publicaciones WHERE publicacion_id=? AND usuario_id=?", id, u.id());
        return Map.of("likes", db.num("SELECT COUNT(*) FROM likes_publicaciones WHERE publicacion_id=?", id));
    }

    /** Comentario o respuesta (si trae padreId). Avisa al autor de la publicación y al del comentario respondido. */
    @PostMapping("/api/comunidad/{id}/comentarios")
    public Map<String, Object> comentar(@PathVariable long id, @RequestBody NuevoComentario c, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        if (c.texto() == null || c.texto().isBlank()) throw Util.error(HttpStatus.BAD_REQUEST, "Escribe tu comentario");
        Map<String, Object> post = db.uno("SELECT usuario_id FROM publicaciones WHERE id=? AND estado='VISIBLE'", id);
        if (post == null) throw Util.error(HttpStatus.NOT_FOUND, "Publicación no encontrada");
        long cid = db.insertar("INSERT INTO comentarios (publicacion_id,usuario_id,padre_id,texto) VALUES (?,?,?,?)", id, u.id(), c.padreId(), c.texto().trim());
        Map<String, Object> yo = db.uno("SELECT nombre FROM usuarios WHERE id=?", u.id());
        List<Long> avisar = new ArrayList<>();
        avisar.add(Util.num(post.get("usuario_id")));
        if (c.padreId() != null) {
            Map<String, Object> padre = db.uno("SELECT usuario_id FROM comentarios WHERE id=?", c.padreId());
            if (padre != null) avisar.add(Util.num(padre.get("usuario_id")));
        }
        avisar.stream().distinct().filter(x -> x != u.id()).forEach(x ->
            notif.a(x, c.padreId() == null ? "Nuevo comentario" : "Te respondieron", yo.get("nombre") + ": " + c.texto().trim(), true));
        return Map.of("id", cid);
    }
}
