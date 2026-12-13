package com.yachay.controller;

import com.yachay.config.Acceso;
import com.yachay.config.Db;
import com.yachay.config.Util;
import com.yachay.security.Sesion;
import com.yachay.security.UsuarioAuth;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** El docente crea y edita sus clases (video o teoría con imagen), sube imágenes y materiales. */
@RestController
@RequestMapping("/api/docente")
public class VideoController {
    record Mover(int dir) { }

    private static final List<String> VIDEOS = List.of("mp4", "webm", "ogg", "mov");
    private static final List<String> IMAGENES = List.of("png", "jpg", "jpeg", "jpe", "jfif", "pjpeg", "webp", "gif", "avif", "bmp", "ico", "apng");
    private static final List<String> DOCS = List.of("pdf", "doc", "docx", "ppt", "pptx", "xls", "xlsx", "zip", "rar", "7z", "txt", "csv", "rtf", "odt", "png", "jpg", "jpeg", "jfif", "webp", "gif", "bmp", "avif");
    private final Db db;
    private final Acceso acceso;
    private final Path carpeta;

    public VideoController(Db db, Acceso acceso, @Value("${app.uploads:uploads}") String dir) throws IOException {
        this.db = db; this.acceso = acceso;
        this.carpeta = Path.of(dir).toAbsolutePath();
        Files.createDirectories(carpeta.resolve("materiales"));
    }

    private String guardar(MultipartFile f, List<String> permitidas, String sub, String error) throws IOException {
        String ext = Util.ext(f.getOriginalFilename());
        if (!permitidas.contains(ext)) throw Util.error(HttpStatus.BAD_REQUEST, error);
        String nombre = UUID.randomUUID() + "." + ext;
        f.transferTo((sub.isEmpty() ? carpeta : carpeta.resolve(sub)).resolve(nombre));
        return nombre;
    }

    /** Guarda cualquier imagen (PNG, JPG, JPEG, WEBP, GIF, AVIF, BMP...). Si el nombre no tiene extensión conocida se usa el tipo real del archivo. */
    private String guardarImagen(MultipartFile f) throws IOException {
        String ext = Util.ext(f.getOriginalFilename());
        if (!IMAGENES.contains(ext)) {
            String ct = f.getContentType() == null ? "" : f.getContentType().toLowerCase();
            ext = switch (ct) {
                case "image/png" -> "png";
                case "image/jpeg", "image/pjpeg", "image/jpg" -> "jpg";
                case "image/webp" -> "webp";
                case "image/gif" -> "gif";
                case "image/avif" -> "avif";
                case "image/bmp" -> "bmp";
                default -> "";
            };
        }
        if (ext.isEmpty()) throw Util.error(HttpStatus.BAD_REQUEST, "Ese archivo no es una imagen que el navegador pueda mostrar. Usa PNG, JPG, JPEG, WEBP, GIF, AVIF o BMP.");
        String nombre = UUID.randomUUID() + "." + ext;
        f.transferTo(carpeta.resolve("materiales").resolve(nombre));
        return nombre;
    }

    /** Crea o actualiza una clase. tipo = VIDEO o TEORIA. Si viene leccionId se actualiza. */
    @PostMapping(value = "/cursos/{id}/lecciones", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> guardarLeccion(Authentication au, @PathVariable long id,
            @RequestParam(required = false) Long leccionId, @RequestParam String titulo,
            @RequestParam(defaultValue = "VIDEO") String tipo, @RequestParam(required = false) Long moduloId,
            @RequestParam(defaultValue = "false") boolean gratis, @RequestParam(defaultValue = "0") int minutos,
            @RequestParam(required = false) String contenido, @RequestParam(required = false) String imagen,
            @RequestParam(defaultValue = "false") boolean quitarImagen,
            @RequestParam(required = false) MultipartFile archivo, @RequestParam(required = false) MultipartFile imagenArchivo) throws IOException {
        UsuarioAuth u = Sesion.exigir(au);
        acceso.exigirDuenio(u, id);
        if (titulo.isBlank()) throw Util.error(HttpStatus.BAD_REQUEST, "Escribe el título de la clase");
        String t = "TEORIA".equalsIgnoreCase(tipo) ? "TEORIA" : "VIDEO";
        Map<String, Object> curso = db.uno("SELECT gratis FROM cursos WHERE id=?", id);
        boolean libre = gratis || (curso != null && Util.bool(curso.get("gratis")));
        String videoUrl = null;
        if (archivo != null && !archivo.isEmpty()) videoUrl = "/videos/" + guardar(archivo, VIDEOS, "", "Formato de video no permitido (usa MP4, WebM, OGG o MOV)");
        String img = imagen == null ? "" : imagen.trim();
        if (imagenArchivo != null && !imagenArchivo.isEmpty()) img = "/materiales/" + guardarImagen(imagenArchivo);
        if (leccionId == null) {
            if ("VIDEO".equals(t) && videoUrl == null) throw Util.error(HttpStatus.BAD_REQUEST, "Elige el video de la clase");
            if ("TEORIA".equals(t) && (contenido == null || contenido.isBlank())) throw Util.error(HttpStatus.BAD_REQUEST, "Escribe el contenido del tema");
            long orden = db.num("SELECT COALESCE(MAX(orden),0) FROM lecciones WHERE curso_id=?", id) + 1;
            long nid = db.insertar("INSERT INTO lecciones (curso_id,modulo_id,titulo,tipo,video_url,contenido,imagen,orden,gratis,duracion_min) VALUES (?,?,?,?,?,?,?,?,?,?)",
                    id, moduloId, titulo.trim(), t, videoUrl, contenido, img.isEmpty() ? null : img, orden, libre, minutos);
            return Map.of("id", nid, "mensaje", libre ? "Clase creada (gratis)" : "Clase creada");
        }
        Map<String, Object> ex = db.uno("SELECT curso_id FROM lecciones WHERE id=?", leccionId);
        if (ex == null || Util.num(ex.get("curso_id")) != id) throw Util.error(HttpStatus.NOT_FOUND, "Clase no encontrada");
        if (quitarImagen && img.isEmpty()) db.act("UPDATE lecciones SET imagen=NULL WHERE id=?", leccionId);
        db.act("UPDATE lecciones SET modulo_id=?, titulo=?, tipo=?, video_url=COALESCE(?, video_url), contenido=?, imagen=COALESCE(NULLIF(?, ''), imagen), gratis=?, duracion_min=? WHERE id=?",
                moduloId, titulo.trim(), t, videoUrl, contenido, img, libre, minutos, leccionId);
        return Map.of("id", leccionId, "mensaje", "Clase guardada");
    }

    @PostMapping("/lecciones/{id}/eliminar")
    public Map<String, Object> eliminarLeccion(@PathVariable long id, Authentication au) {
        Map<String, Object> l = db.uno("SELECT curso_id FROM lecciones WHERE id=?", id);
        if (l == null) throw Util.error(HttpStatus.NOT_FOUND, "Clase no encontrada");
        acceso.exigirDuenio(Sesion.exigir(au), Util.num(l.get("curso_id")));
        db.act("DELETE FROM lecciones WHERE id=?", id);
        return Map.of("ok", true);
    }

    @PostMapping("/lecciones/{id}/mover")
    public Map<String, Object> mover(@PathVariable long id, @RequestBody Mover m, Authentication au) {
        Map<String, Object> l = db.uno("SELECT curso_id, modulo_id, orden FROM lecciones WHERE id=?", id);
        if (l == null) throw Util.error(HttpStatus.NOT_FOUND, "Clase no encontrada");
        acceso.exigirDuenio(Sesion.exigir(au), Util.num(l.get("curso_id")));
        boolean arriba = m.dir() < 0;
        Map<String, Object> v = db.uno("SELECT id, orden FROM lecciones WHERE curso_id=? AND modulo_id <=> ? AND orden " + (arriba ? "<" : ">") + " ? ORDER BY orden " + (arriba ? "DESC" : "ASC") + " LIMIT 1",
                l.get("curso_id"), l.get("modulo_id"), l.get("orden"));
        if (v != null) {
            db.act("UPDATE lecciones SET orden=? WHERE id=?", v.get("orden"), id);
            db.act("UPDATE lecciones SET orden=? WHERE id=?", l.get("orden"), v.get("id"));
        }
        return Map.of("ok", true);
    }

    /** Sube una imagen (portada del curso o imagen de un tema) y devuelve su dirección. */
    @PostMapping(value = "/imagen", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> imagen(@RequestParam MultipartFile archivo, Authentication au) throws IOException {
        Sesion.exigir(au);
        return Map.of("url", "/materiales/" + guardarImagen(archivo));
    }

    @PostMapping(value = "/cursos/{id}/materiales", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> subirMaterial(Authentication au, @PathVariable long id, @RequestParam String titulo,
            @RequestParam MultipartFile archivo) throws IOException {
        acceso.exigirDuenio(Sesion.exigir(au), id);
        String nombre = guardar(archivo, DOCS, "materiales", "Formato no permitido (PDF, Word, PowerPoint, Excel, ZIP, TXT, PNG, JPG)");
        long mid = db.insertar("INSERT INTO materiales (curso_id,titulo,archivo_url,tipo) VALUES (?,?,?,?)", id, titulo.trim(), "/materiales/" + nombre, Util.ext(nombre));
        return Map.of("id", mid, "mensaje", "Material publicado");
    }

    @PostMapping("/materiales/{id}/eliminar")
    public Map<String, Object> eliminarMaterial(@PathVariable long id, Authentication au) {
        Map<String, Object> m = db.uno("SELECT curso_id FROM materiales WHERE id=?", id);
        if (m == null) throw Util.error(HttpStatus.NOT_FOUND, "Material no encontrado");
        acceso.exigirDuenio(Sesion.exigir(au), Util.num(m.get("curso_id")));
        db.act("DELETE FROM materiales WHERE id=?", id);
        return Map.of("ok", true);
    }
}
