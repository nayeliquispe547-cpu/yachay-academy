package com.yachay.service;

import com.yachay.config.Db;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/** Datos de contacto y pagos que el administrador puede cambiar sin tocar el código. */
@Service
public class Configuracion {
    public static final Map<String, String> DEFECTO = new LinkedHashMap<>();
    static {
        DEFECTO.put("nombre", "Yachay Academy");
        DEFECTO.put("whatsapp", "51902580062");
        DEFECTO.put("telefono", "+51 902 580 062");
        DEFECTO.put("correo", "hola@yachay.academy");
        DEFECTO.put("direccion", "Huancayo, Perú");
        DEFECTO.put("yape", "902 580 062");
        DEFECTO.put("plin", "902 580 062");
        DEFECTO.put("titular", "Yachay Academy S.A.C.");
    }
    private static final Set<String> CLAVES = DEFECTO.keySet();
    private final Db db;

    public Configuracion(Db db) { this.db = db; }

    public Map<String, String> todo() {
        Map<String, String> m = new LinkedHashMap<>(DEFECTO);
        for (Map<String, Object> f : db.lista("SELECT clave, valor FROM configuracion"))
            if (CLAVES.contains(String.valueOf(f.get("clave"))) && f.get("valor") != null && !String.valueOf(f.get("valor")).isBlank())
                m.put(String.valueOf(f.get("clave")), String.valueOf(f.get("valor")));
        return m;
    }

    /** Valida y guarda solo las claves permitidas. Devuelve un mensaje de error o null si todo salió bien. */
    public String guardar(Map<String, String> datos) {
        for (Map.Entry<String, String> e : datos.entrySet()) {
            if (!CLAVES.contains(e.getKey())) continue;
            String v = e.getValue() == null ? "" : e.getValue().trim();
            if (v.length() > 120) return "El campo \"" + e.getKey() + "\" es muy largo";
            if (e.getKey().equals("whatsapp") && !v.matches("^[0-9]{8,15}$"))
                return "WhatsApp: escribe solo números con código de país, por ejemplo 51902580062";
            if (e.getKey().equals("correo") && !v.matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$"))
                return "Escribe un correo válido";
            if (v.isEmpty()) return "El campo \"" + e.getKey() + "\" no puede estar vacío";
        }
        for (Map.Entry<String, String> e : datos.entrySet()) {
            if (!CLAVES.contains(e.getKey())) continue;
            db.act("INSERT INTO configuracion (clave,valor) VALUES (?,?) ON DUPLICATE KEY UPDATE valor=VALUES(valor)", e.getKey(), e.getValue().trim());
        }
        return null;
    }
}
