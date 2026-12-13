package com.yachay.security;

import com.yachay.config.Db;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Lee el token de cada petición. Se crea en SecurityConfig (no es un @Component a propósito). */
public class JwtFilter extends OncePerRequestFilter {
    private final JwtService jwt;
    private final Db db;

    public JwtFilter(JwtService jwt, Db db) { this.jwt = jwt; this.db = db; }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String h = req.getHeader("Authorization");
        if (h != null && h.startsWith("Bearer ")) {
            try {
                UsuarioAuth u = jwt.leer(h.substring(7));
                // El rol y el estado se leen siempre de la base de datos (por si lo bloquean o cambian).
                Map<String, Object> fila = db.uno("SELECT rol, estado FROM usuarios WHERE id=?", u.id());
                if (fila != null && "ACTIVO".equals(String.valueOf(fila.get("estado")))) {
                    String rol = String.valueOf(fila.get("rol"));
                    UsuarioAuth real = new UsuarioAuth(u.id(), u.email(), rol);
                    SecurityContextHolder.getContext().setAuthentication(
                        new UsernamePasswordAuthenticationToken(real, null, List.of(new SimpleGrantedAuthority("ROLE_" + rol))));
                }
            } catch (Exception e) { /* token inválido o vencido: se trata como visitante */ }
        }
        chain.doFilter(req, res);
    }
}
