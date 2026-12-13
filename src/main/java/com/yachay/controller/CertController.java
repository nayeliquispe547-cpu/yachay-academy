package com.yachay.controller;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Font;
import com.lowagie.text.Image;
import com.lowagie.text.PageSize;
import com.lowagie.text.Paragraph;
import com.lowagie.text.pdf.PdfWriter;
import com.yachay.config.Db;
import com.yachay.config.Util;
import com.yachay.security.Sesion;
import com.yachay.security.UsuarioAuth;
import com.yachay.service.Notificador;
import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.time.Year;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

/** Certificados: validación de requisitos, código único, PDF con código QR y verificación pública. */
@RestController
public class CertController {
    private final Db db;
    private final Notificador notif;
    @Value("${yachay.frontend-url}") private String frontend;

    public CertController(Db db, Notificador notif) { this.db = db; this.notif = notif; }

    @GetMapping("/api/mis/certificados")
    public List<Map<String, Object>> mis(Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        return db.lista("SELECT ce.codigo,ce.emitido,c.titulo AS curso FROM certificados ce JOIN cursos c ON c.id=ce.curso_id WHERE ce.estudiante_id=? ORDER BY ce.emitido DESC", u.id());
    }

    @GetMapping("/api/docente/certificados")
    public List<Map<String, Object>> deMisCursos(Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        return db.lista("SELECT ce.codigo,ce.emitido,c.titulo AS curso,us.nombre AS estudiante FROM certificados ce JOIN cursos c ON c.id=ce.curso_id JOIN usuarios us ON us.id=ce.estudiante_id" +
            " WHERE c.docente_id=? OR ?=1 ORDER BY ce.emitido DESC", u.id(), "ADMIN".equals(u.rol()) ? 1 : 0);
    }

    /** Requisitos: curso al 100 % y todas las evaluaciones del curso aprobadas. */
    @PostMapping("/api/certificados/{cursoId}")
    public Map<String, Object> solicitar(@PathVariable long cursoId, Authentication au) {
        UsuarioAuth u = Sesion.exigir(au);
        Map<String, Object> ins = db.uno("SELECT progreso FROM inscripciones WHERE estudiante_id=? AND curso_id=?", u.id(), cursoId);
        if (ins == null) throw Util.error(HttpStatus.FORBIDDEN, "No estás inscrito en este curso");
        Map<String, Object> ya = db.uno("SELECT codigo FROM certificados WHERE estudiante_id=? AND curso_id=?", u.id(), cursoId);
        if (ya != null) return Map.of("codigo", ya.get("codigo"), "mensaje", "Ya tienes este certificado");
        if (Util.num(ins.get("progreso")) < 100) throw Util.error(HttpStatus.BAD_REQUEST, "Debes completar el 100 % de las clases (llevas " + ins.get("progreso") + " %)");
        long pend = db.num("SELECT COUNT(*) FROM evaluaciones e WHERE e.curso_id=? AND NOT EXISTS (SELECT 1 FROM resultados r WHERE r.evaluacion_id=e.id AND r.estudiante_id=? AND r.nota>=e.nota_minima)", cursoId, u.id());
        if (pend > 0) throw Util.error(HttpStatus.BAD_REQUEST, "Te faltan " + pend + " evaluación(es) por aprobar");
        String codigo = "YACH-" + Year.now().getValue() + "-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8).toUpperCase();
        db.act("INSERT INTO certificados (estudiante_id,curso_id,codigo) VALUES (?,?,?)", u.id(), cursoId, codigo);
        notif.a(u.id(), "¡Certificado emitido!", "Ya puedes descargar tu certificado. Código: " + codigo, true);
        return Map.of("codigo", codigo, "mensaje", "Certificado emitido");
    }

    /** Verificación pública (la abre el código QR). */
    @GetMapping("/api/publico/certificados/{codigo}")
    public Map<String, Object> verificar(@PathVariable String codigo) {
        Map<String, Object> c = datos(codigo);
        if (c == null) return Map.of("valido", false);
        return Map.of("valido", true, "codigo", c.get("codigo"), "estudiante", c.get("estudiante"), "curso", c.get("curso"), "docente", c.get("docente"), "emitido", c.get("emitido"));
    }

    @GetMapping("/api/certificados/{codigo}/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable String codigo, Authentication au) throws Exception {
        UsuarioAuth u = Sesion.exigir(au);
        Map<String, Object> c = datos(codigo);
        if (c == null) throw Util.error(HttpStatus.NOT_FOUND, "Certificado no encontrado");
        if (Util.num(c.get("estudiante_id")) != u.id() && !"ADMIN".equals(u.rol())) throw Util.error(HttpStatus.FORBIDDEN, "Este certificado no es tuyo");
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"certificado-" + codigo + ".pdf\"")
                .body(generar(c));
    }

    private Map<String, Object> datos(String codigo) {
        return db.uno("SELECT ce.codigo,ce.emitido,ce.estudiante_id,us.nombre AS estudiante,c.titulo AS curso,d.nombre AS docente,c.horas FROM certificados ce" +
            " JOIN usuarios us ON us.id=ce.estudiante_id JOIN cursos c ON c.id=ce.curso_id JOIN usuarios d ON d.id=c.docente_id WHERE ce.codigo=?", codigo);
    }

    private byte[] generar(Map<String, Object> c) throws Exception {
        Document d = new Document(PageSize.A4.rotate(), 60, 60, 50, 50);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        PdfWriter.getInstance(d, out);
        d.open();
        Color azul = new Color(11, 63, 196);
        Paragraph marca = new Paragraph("YACHAY ACADEMY", new Font(Font.HELVETICA, 16, Font.BOLD, new Color(255, 140, 0)));
        marca.setAlignment(Element.ALIGN_CENTER);
        d.add(marca);
        Paragraph t = new Paragraph("CERTIFICADO DE FINALIZACIÓN", new Font(Font.HELVETICA, 34, Font.BOLD, azul));
        t.setAlignment(Element.ALIGN_CENTER); t.setSpacingBefore(14);
        d.add(t);
        Paragraph a = new Paragraph("Se otorga a", new Font(Font.HELVETICA, 14));
        a.setAlignment(Element.ALIGN_CENTER); a.setSpacingBefore(26);
        d.add(a);
        Paragraph n = new Paragraph(String.valueOf(c.get("estudiante")), new Font(Font.TIMES_ROMAN, 32, Font.BOLDITALIC, Color.BLACK));
        n.setAlignment(Element.ALIGN_CENTER); n.setSpacingBefore(8);
        d.add(n);
        Paragraph m = new Paragraph("por completar satisfactoriamente el curso", new Font(Font.HELVETICA, 14));
        m.setAlignment(Element.ALIGN_CENTER); m.setSpacingBefore(14);
        d.add(m);
        Paragraph cu = new Paragraph(String.valueOf(c.get("curso")), new Font(Font.HELVETICA, 24, Font.BOLD, azul));
        cu.setAlignment(Element.ALIGN_CENTER); cu.setSpacingBefore(8);
        d.add(cu);
        Paragraph doc = new Paragraph("Docente: " + c.get("docente") + "   ·   Emitido: " + String.valueOf(c.get("emitido")).substring(0, 10), new Font(Font.HELVETICA, 12));
        doc.setAlignment(Element.ALIGN_CENTER); doc.setSpacingBefore(14);
        d.add(doc);
        String url = frontend + "/verificar/" + c.get("codigo");
        BitMatrix bm = new QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 220, 220);
        ByteArrayOutputStream png = new ByteArrayOutputStream();
        MatrixToImageWriter.writeToStream(bm, "PNG", png);
        Image qr = Image.getInstance(png.toByteArray());
        qr.scaleAbsolute(95, 95);
        qr.setAlignment(Element.ALIGN_CENTER);
        qr.setSpacingBefore(10);
        d.add(qr);
        Paragraph cod = new Paragraph("Código: " + c.get("codigo") + "  ·  Verifica en " + url, new Font(Font.HELVETICA, 9, Font.NORMAL, Color.GRAY));
        cod.setAlignment(Element.ALIGN_CENTER);
        d.add(cod);
        d.close();
        return out.toByteArray();
    }
}
