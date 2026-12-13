package com.yachay.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class JwtService {
    private final SecretKey key;

    private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(JwtService.class);

    public JwtService(@Value("${yachay.jwt-secret}") String secreto, @Value("${yachay.produccion:false}") boolean produccion) {
        if (secreto == null || secreto.length() < 32) throw new IllegalStateException("yachay.jwt-secret debe tener al menos 32 caracteres");
        if (secreto.contains("CAMBIA_ESTA")) {
            if (produccion) throw new IllegalStateException("Cambia yachay.jwt-secret (JWT_SECRET) antes de publicar la página");
            LOG.warn("Estás usando la clave secreta de ejemplo. Cámbiala antes de publicar.");
        }
        this.key = Keys.hmacShaKeyFor(secreto.getBytes(StandardCharsets.UTF_8));
    }

    public String crear(long id, String email, String rol) {
        Date ahora = new Date();
        return Jwts.builder().subject(String.valueOf(id)).claim("email", email).claim("rol", rol)
                .issuedAt(ahora).expiration(new Date(ahora.getTime() + 7L * 24 * 3600 * 1000))
                .signWith(key).compact();
    }

    public UsuarioAuth leer(String token) {
        Claims c = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
        return new UsuarioAuth(Long.parseLong(c.getSubject()), c.get("email", String.class), c.get("rol", String.class));
    }
}
