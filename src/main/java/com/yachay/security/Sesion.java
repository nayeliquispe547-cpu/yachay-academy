package com.yachay.security;

import com.yachay.config.Util;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;

public final class Sesion {
    private Sesion() { }

    /** Usuario que inició sesión, o null si es visitante. */
    public static UsuarioAuth de(Authentication a) {
        return a != null && a.getPrincipal() instanceof UsuarioAuth u ? u : null;
    }

    public static UsuarioAuth exigir(Authentication a) {
        UsuarioAuth u = de(a);
        if (u == null) throw Util.error(HttpStatus.UNAUTHORIZED, "Inicia sesión");
        return u;
    }
}
