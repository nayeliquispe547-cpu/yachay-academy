package com.yachay.config;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class Util {
    private Util() { }

    public static boolean bool(Object o) {
        if (o instanceof Boolean b) return b;
        return o instanceof Number n && n.intValue() != 0;
    }

    public static long num(Object o) { return o instanceof Number n ? n.longValue() : 0L; }

    public static ResponseStatusException error(HttpStatus s, String m) { return new ResponseStatusException(s, m); }

    public static String ext(String nombre) {
        String n = nombre == null ? "" : nombre.toLowerCase();
        int i = n.lastIndexOf('.');
        return i < 0 ? "" : n.substring(i + 1);
    }
}
