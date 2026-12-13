package com.yachay.config;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Component;

/** Pequeño ayudante para consultar MySQL con SQL directo. */
@Component
public class Db {
    private final JdbcTemplate j;

    public Db(JdbcTemplate j) { this.j = j; }

    public List<Map<String, Object>> lista(String sql, Object... a) { return j.queryForList(sql, a); }

    public Map<String, Object> uno(String sql, Object... a) {
        List<Map<String, Object>> l = j.queryForList(sql, a);
        return l.isEmpty() ? null : l.get(0);
    }

    public int act(String sql, Object... a) { return j.update(sql, a); }

    public long num(String sql, Object... a) {
        Long n = j.queryForObject(sql, Long.class, a);
        return n == null ? 0 : n;
    }

    public double dbl(String sql, Object... a) {
        Double n = j.queryForObject(sql, Double.class, a);
        return n == null ? 0 : n;
    }

    public long insertar(String sql, Object... a) {
        KeyHolder kh = new GeneratedKeyHolder();
        j.update(con -> {
            PreparedStatement ps = con.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
            for (int i = 0; i < a.length; i++) ps.setObject(i + 1, a[i]);
            return ps;
        }, kh);
        Number k = kh.getKey();
        return k == null ? 0 : k.longValue();
    }
}
