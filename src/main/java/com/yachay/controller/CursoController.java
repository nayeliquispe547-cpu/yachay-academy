package com.yachay.controller;

import com.yachay.model.Curso;
import com.yachay.repository.CursoRepository;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/cursos")
public class CursoController {
    private final CursoRepository repo;

    public CursoController(CursoRepository repo) { this.repo = repo; }

    @GetMapping
    public List<Curso> listar() { return repo.findAll(); }

    @GetMapping("/{id}")
    public ResponseEntity<Curso> uno(@PathVariable Long id) {
        return repo.findById(id).map(ResponseEntity::ok).orElse(ResponseEntity.notFound().build());
    }
}
