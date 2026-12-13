package com.yachay.security;

import com.yachay.config.Util;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Frena los ataques de fuerza bruta: pocos intentos fallidos por correo/IP en una ventana de tiempo. */
@Component
public class LimiteIntentos {
    private final Map<String, Deque<Long>> registro = new ConcurrentHashMap<>();

    private void limpiar(Deque<Long> d, long ventanaMs) {
        long limite = System.currentTimeMillis() - ventanaMs;
        while (!d.isEmpty() && d.peekFirst() < limite) d.pollFirst();
    }

    /** Lanza 429 si ya se alcanzó el máximo de intentos en la ventana. */
    public void exigir(String clave, int max, long ventanaMs) {
        Deque<Long> d = registro.get(clave);
        if (d == null) return;
        synchronized (d) {
            limpiar(d, ventanaMs);
            if (d.size() >= max) throw Util.error(HttpStatus.TOO_MANY_REQUESTS, "Demasiados intentos. Espera unos minutos e inténtalo de nuevo.");
        }
    }

    public void anotar(String clave, long ventanaMs) {
        if (registro.size() > 20000) registro.values().removeIf(d -> { synchronized (d) { limpiar(d, ventanaMs); return d.isEmpty(); } });
        Deque<Long> d = registro.computeIfAbsent(clave, k -> new ArrayDeque<>());
        synchronized (d) { d.addLast(System.currentTimeMillis()); }
    }

    public void borrar(String clave) { registro.remove(clave); }
}
