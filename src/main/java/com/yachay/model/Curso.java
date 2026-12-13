package com.yachay.model;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** Solo lectura: se alimenta de la vista vista_cursos de MySQL. */
@Entity
@Immutable
@Table(name = "vista_cursos")
public class Curso {
    @Id public Long id;
    public String titulo;
    public String categoria;
    public String docente;
    public Double precio;
    public Double rating;
    public String horas;
    public String nivel;
    public Boolean gratis;
    public String imagen;
    public String descripcion;
    public Long lecciones;
    public Long estudiantes;
}
