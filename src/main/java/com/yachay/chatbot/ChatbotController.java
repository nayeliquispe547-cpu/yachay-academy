package com.yachay.chatbot;

import com.yachay.chatbot.ChatbotDtos.ChatRequest;
import com.yachay.chatbot.ChatbotDtos.ChatResponse;
import com.yachay.config.Util;
import com.yachay.security.LimiteIntentos;
import com.yachay.security.Sesion;
import com.yachay.security.UsuarioAuth;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/**
 * POST /api/chatbot/message
 * Es público (permite invitados), pero si llega un token válido, SecurityContext ya trae al usuario real:
 * el backend NUNCA usa un userId enviado por el frontend. El login con Google/Microsoft también termina en este mismo token.
 */
@RestController
@RequestMapping("/api/chatbot")
public class ChatbotController {
    private static final long VENTANA = 60_000;
    private final ChatbotService servicio;
    private final LimiteIntentos limite;

    public ChatbotController(ChatbotService servicio, LimiteIntentos limite) { this.servicio = servicio; this.limite = limite; }

    @PostMapping("/message")
    public ChatResponse mensaje(@RequestBody ChatRequest req, Authentication au, HttpServletRequest http) {
        UsuarioAuth u = Sesion.de(au);                                   // null = invitado
        if (req == null || req.message() == null || req.message().isBlank()) throw Util.error(HttpStatus.BAD_REQUEST, "Escribe un mensaje");
        if (req.message().length() > 1000) throw Util.error(HttpStatus.BAD_REQUEST, "El mensaje es muy largo (máximo 1000 caracteres)");
        // Anti-abuso (cuida también la cuota gratuita de Gemini): 15 mensajes/minuto por usuario, 8 por IP si es invitado
        String clave = "chat:" + (u != null ? "u" + u.id() : http.getRemoteAddr());
        limite.exigir(clave, u != null ? 15 : 8, VENTANA);
        limite.anotar(clave, VENTANA);
        return servicio.responder(u, req.message().trim(), req.courseId(), req.sessionId());
    }

    @GetMapping("/estado")
    public java.util.Map<String, Object> estado() { return java.util.Map.of("ia", servicio.configurado()); }
}
