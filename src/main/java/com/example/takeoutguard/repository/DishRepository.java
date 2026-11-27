package com.example.takeoutguard.repository;

import com.example.takeoutguard.model.Dish;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

@Repository
public class DishRepository {
    private final JdbcTemplate jdbcTemplate;
    private final AtomicInteger queryCount = new AtomicInteger();

    public DishRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Dish findById(String id) {
        queryCount.incrementAndGet();
        List<Dish> dishes = jdbcTemplate.query(
                "SELECT id, name, price FROM dish WHERE id = ?",
                (row, rowNumber) -> new Dish(
                        row.getString("id"), row.getString("name"), row.getBigDecimal("price")),
                id);
        return dishes.isEmpty() ? null : dishes.get(0);
    }

    public int getQueryCount() {
        return queryCount.get();
    }
}
