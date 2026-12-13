package com.yachay.controller;

import com.yachay.config.Db;
import com.yachay.config.Util;
import com.yachay.security.JwtService;
import com.yachay.security.LimiteIntentos;
import jakarta.servlet.http.HttpServletRequest;
import com.yachay.security.Sesion;
import com.yachay.security.UsuarioAuth;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    record Registro(String nombre, String email, String password) { }
    record Login(String email, String password) { }
    record Google(String credential) { }
    record Microsoft(String token) { }
    record CambioClave(String actual, String nueva) { }

    private final Db db;
    private final PasswordEncoder enc;
    private final JwtService jwt;
    @Value("${yachay.google-client-id:}") private String googleId;
    @Value("${yachay.microsoft-client-id:}") private String msId;

    private final LimiteIntentos limite;

    public AuthController(Db db, PasswordEncoder enc, JwtService jwt, LimiteIntentos limite) { this.db = db; this.enc = enc; this.jwt = jwt; this.limite = limite; }

    private static final long VENTANA = 10 * 60 * 1000L;
    private static String ip(HttpServletRequest rq) { return rq.getRemoteAddr(); }

    private static String limpiar(String e) { return e == null ? "" : e.trim().toLowerCase(); }

    /** Todo el que se registra entra como ESTUDIANTE. Los roles de docente y administrador los asigna el administrador. */
    @PostMapping("/register")
    public Map<String, Object> registrar(@RequestBody Registro r, HttpServletRequest rq) {
        limite.exigir("registro|" + ip(rq), 10, 60 * 60 * 1000L);
        limite.anotar("registro|" + ip(rq), 60 * 60 * 1000L);
        String email = limpiar(r.email());
        if (!email.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) throw Util.error(HttpStatus.BAD_REQUEST, "Escribe un correo válido");
        if (r.nombre() == null || r.nombre().trim().length() < 2) throw Util.error(HttpStatus.BAD_REQUEST, "Escribe tu nombre");
        if (r.password() == null || r.password().length() < 8) throw Util.error(HttpStatus.BAD_REQUEST, "La contraseña debe tener al menos 8 caracteres");
        if (db.uno("SELECT id FROM usuarios WHERE email=?", email) != null)
            throw Util.error(HttpStatus.CONFLICT, "Ese correo ya tiene una cuenta. Inicia sesión.");
        long id = db.insertar("INSERT INTO usuarios (nombre,email,password_hash,rol) VALUES (?,?,?, 'ESTUDIANTE')",
                r.nombre().trim(), email, enc.encode(r.password()));
        db.act("INSERT INTO registro_actividad (usuario_id,accion,detalle) VALUES (?,?,?)", id, "REGISTRO", "Nueva cuenta de estudiante");
        return sesion(id);
    }

    @PostMapping("/login")
    public Map<String, Object> entrar(@RequestBody Login l, HttpServletRequest rq) {
        String email = limpiar(l.email());
        String kc = "login|" + email + "|" + ip(rq), ki = "login-ip|" + ip(rq);
        limite.exigir(kc, 5, VENTANA);
        limite.exigir(ki, 30, VENTANA);
        Map<String, Object> u = db.uno("SELECT id, password_hash, estado FROM usuarios WHERE email=?", email);
        String hash = u == null ? null : (String) u.get("password_hash");
        if (u == null || hash == null || l.password() == null || !enc.matches(l.password(), hash)) {
            limite.anotar(kc, VENTANA); limite.anotar(ki, VENTANA);
            throw Util.error(HttpStatus.UNAUTHORIZED, "Correo o contraseña incorrectos");
        }
        if (!"ACTIVO".equals(String.valueOf(u.get("estado")))) throw Util.error(HttpStatus.FORBIDDEN, "Tu cuenta está bloqueada. Contacta a la academia.");
        limite.borrar(kc);
        return sesion(Util.num(u.get("id")));
    }

    /** Inicio de sesión con Google: el correo lo verifica Google; si no existe, se crea como ESTUDIANTE. */
    @PostMapping("/google")
    public Map<String, Object> google(@RequestBody Google g) {
        if (googleId == null || googleId.isBlank()) throw Util.error(HttpStatus.SERVICE_UNAVAILABLE, "Google aún no está configurado en el servidor");
        Map<?, ?> d;
        try {
            d = RestClient.create().get().uri("https://oauth2.googleapis.com/tokeninfo?id_token={t}", g.credential()).retrieve().body(Map.class);
        } catch (Exception e) { throw Util.error(HttpStatus.UNAUTHORIZED, "No se pudo verificar tu cuenta de Google"); }
        if (d == null || !googleId.equals(d.get("aud")) || !"true".equals(String.valueOf(d.get("email_verified"))))
            throw Util.error(HttpStatus.UNAUTHORIZED, "Cuenta de Google no válida");
        String email = limpiar(String.valueOf(d.get("email")));
        String nombre = d.get("name") == null ? email.substring(0, email.indexOf('@')) : String.valueOf(d.get("name"));
        Map<String, Object> u = db.uno("SELECT id, estado, proveedor FROM usuarios WHERE email=?", email);
        long id;
        if (u == null) {
            id = db.insertar("INSERT INTO usuarios (nombre,email,rol,proveedor) VALUES (?,?, 'ESTUDIANTE','GOOGLE')", nombre, email);
        } else {
            id = Util.num(u.get("id"));
            if (!"ACTIVO".equals(String.valueOf(u.get("estado")))) throw Util.error(HttpStatus.FORBIDDEN, "Tu cuenta está bloqueada");
            if ("LOCAL".equals(String.valueOf(u.get("proveedor")))) db.act("UPDATE usuarios SET proveedor='GOOGLE', nombre=? WHERE id=?", nombre, id);
        }
        Object foto = d.get("picture");
        if (foto != null) fotoDeCuenta(id, String.valueOf(foto).replaceAll("=s\\d+(-c)?$", "=s200-c"), null);
        return sesion(id);
    }

    /** Inicio de sesión con Microsoft: se valida el token consultando Microsoft Graph; si no existe, se crea como ESTUDIANTE. */
    @PostMapping("/microsoft")
    public Map<String, Object> microsoft(@RequestBody Microsoft m) {
        if (msId == null || msId.isBlank()) throw Util.error(HttpStatus.SERVICE_UNAVAILABLE, "Microsoft aún no está configurado en el servidor");
        if (m == null || m.token() == null || m.token().isBlank()) throw Util.error(HttpStatus.BAD_REQUEST, "Falta el token de Microsoft");
        Map<?, ?> d;
        try {
            d = RestClient.create().get().uri("https://graph.microsoft.com/v1.0/me")
                    .header("Authorization", "Bearer " + m.token()).retrieve().body(Map.class);
        } catch (Exception e) { throw Util.error(HttpStatus.UNAUTHORIZED, "No se pudo verificar tu cuenta de Microsoft"); }
        Object c = d == null ? null : (d.get("mail") != null ? d.get("mail") : d.get("userPrincipalName"));
        if (c == null || !String.valueOf(c).contains("@")) throw Util.error(HttpStatus.UNAUTHORIZED, "Tu cuenta de Microsoft no tiene correo");
        String email = limpiar(String.valueOf(c));
        String nombre = d.get("displayName") == null ? email.substring(0, email.indexOf('@')) : String.valueOf(d.get("displayName"));
        Map<String, Object> u = db.uno("SELECT id, estado, rol, proveedor FROM usuarios WHERE email=?", email);
        long id;
        if (u == null) {
            id = db.insertar("INSERT INTO usuarios (nombre,email,rol,proveedor) VALUES (?,?, 'ESTUDIANTE','MICROSOFT')", nombre, email);
        } else {
            // Seguridad: Microsoft no garantiza que el correo esté verificado, así que no puede entrar a cuentas de docente/admin.
            if (!"ESTUDIANTE".equals(String.valueOf(u.get("rol")))) throw Util.error(HttpStatus.FORBIDDEN, "Esta cuenta entra con correo y contraseña");
            id = Util.num(u.get("id"));
            if (!"ACTIVO".equals(String.valueOf(u.get("estado")))) throw Util.error(HttpStatus.FORBIDDEN, "Tu cuenta está bloqueada");
        }
        fotoDeCuenta(id, "https://graph.microsoft.com/v1.0/me/photo/$value", m.token());
        return sesion(id);
    }

    /** Usa como foto de perfil la foto de la cuenta de Google/Microsoft, solo si la persona aún no tiene una foto propia. */
    private void fotoDeCuenta(long id, String url, String bearer) { fotoDeCuenta(id, url, bearer, false); }

    private boolean fotoDeCuenta(long id, String url, String bearer, boolean sobrescribir) {
        try {
            var req = RestClient.create().get().uri(java.net.URI.create(url));
            if (bearer != null) req = req.header("Authorization", "Bearer " + bearer);
            var resp = req.retrieve().toEntity(byte[].class);
            byte[] b = resp.getBody();
            var tipo = resp.getHeaders().getContentType();
            if (b == null || b.length < 100 || b.length > 150_000 || tipo == null) return false;
            String mime = tipo.getSubtype().toLowerCase();
            if (!mime.equals("png") && !mime.equals("jpeg") && !mime.equals("webp")) return false;
            return db.act("UPDATE usuarios SET avatar=? WHERE id=?" + (sobrescribir ? "" : " AND (avatar IS NULL OR avatar='')"),
                    "data:image/" + mime + ";base64," + java.util.Base64.getEncoder().encodeToString(b), id) > 0;
        } catch (Exception e) { org.slf4j.LoggerFactory.getLogger(AuthController.class).warn("No se pudo guardar la foto de la cuenta: {}", e.getMessage()); return false; }
    }

    /** Un usuario que entra con correo y contraseña trae la foto de SU cuenta de Google (debe ser el mismo correo). */
    @PostMapping("/avatar-google")
    public Map<String, Object> avatarGoogle(@RequestBody Google g, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        if (googleId == null || googleId.isBlank()) throw Util.error(HttpStatus.SERVICE_UNAVAILABLE, "Google aún no está configurado en el servidor");
        Map<?, ?> d;
        try {
            d = RestClient.create().get().uri("https://oauth2.googleapis.com/tokeninfo?id_token={t}", g.credential()).retrieve().body(Map.class);
        } catch (Exception e) { throw Util.error(HttpStatus.UNAUTHORIZED, "No se pudo verificar tu cuenta de Google"); }
        if (d == null || !googleId.equals(d.get("aud")) || !"true".equals(String.valueOf(d.get("email_verified"))))
            throw Util.error(HttpStatus.UNAUTHORIZED, "Cuenta de Google no válida");
        Map<String, Object> yo = db.uno("SELECT email FROM usuarios WHERE id=?", u.id());
        if (yo == null || !limpiar(String.valueOf(d.get("email"))).equals(limpiar(String.valueOf(yo.get("email")))))
            throw Util.error(HttpStatus.FORBIDDEN, "Esa cuenta de Google (" + d.get("email") + ") no es el correo de tu cuenta de Yachay (" + (yo == null ? "" : yo.get("email")) + ")");
        Object foto = d.get("picture");
        if (foto == null || !fotoDeCuenta(u.id(), String.valueOf(foto).replaceAll("=s\\d+(-c)?$", "=s200-c"), null, true))
            throw Util.error(HttpStatus.NOT_FOUND, "Tu cuenta de Google no tiene foto de perfil");
        Map<String, Object> r = new java.util.HashMap<>();
        r.put("mensaje", "Foto de Google aplicada");
        r.put("avatar", db.uno("SELECT avatar FROM usuarios WHERE id=?", u.id()).get("avatar"));
        return r;
    }

    @GetMapping("/yo")
    public Map<String, Object> yo(Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        return db.uno("SELECT id,nombre,email,rol,xp,nivel,racha,especialidad,experiencia,proveedor,avatar FROM usuarios WHERE id=?", u.id());
    }

    @PostMapping("/cambiar-password")
    public Map<String, Object> cambiar(@RequestBody CambioClave c, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        Map<String, Object> f = db.uno("SELECT password_hash FROM usuarios WHERE id=?", u.id());
        String hash = f == null ? null : (String) f.get("password_hash");
        if (hash != null && (c.actual() == null || !enc.matches(c.actual(), hash))) throw Util.error(HttpStatus.BAD_REQUEST, "La contraseña actual no coincide");
        if (c.nueva() == null || c.nueva().length() < 8) throw Util.error(HttpStatus.BAD_REQUEST, "La nueva contraseña debe tener al menos 8 caracteres");
        db.act("UPDATE usuarios SET password_hash=? WHERE id=?", enc.encode(c.nueva()), u.id());
        return Map.of("mensaje", "Contraseña actualizada");
    }

    record Avatar(String imagen) { }

    /** Foto de perfil propia de la cuenta (imagen pequeña en base64). Vacío = quitar la foto y volver al icono por defecto. */
    @PostMapping("/avatar")
    public Map<String, Object> avatar(@RequestBody Avatar a, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        String img = a.imagen() == null ? "" : a.imagen().trim();
        if (!img.isEmpty() && (!img.matches("^data:image/(png|jpeg|webp);base64,[A-Za-z0-9+/=]+$") || img.length() > 250_000))
            throw Util.error(HttpStatus.BAD_REQUEST, "La imagen debe ser PNG, JPG o WEBP y pesar poco");
        db.act("UPDATE usuarios SET avatar=? WHERE id=?", img.isEmpty() ? null : img, u.id());
        Map<String, Object> r = new java.util.HashMap<>();
        r.put("mensaje", img.isEmpty() ? "Foto de perfil quitada" : "Foto de perfil actualizada");
        r.put("avatar", img.isEmpty() ? null : img);
        return r;
    }

    private Map<String, Object> sesion(long id) {
        Map<String, Object> u = db.uno("SELECT id,nombre,email,rol,xp,nivel,racha,avatar FROM usuarios WHERE id=?", id);
        return Map.of("token", jwt.crear(id, String.valueOf(u.get("email")), String.valueOf(u.get("rol"))), "usuario", u);
    }
}
