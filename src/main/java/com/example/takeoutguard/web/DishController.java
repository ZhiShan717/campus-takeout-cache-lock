package com.example.takeoutguard.web;

import com.example.takeoutguard.model.Dish;
import com.example.takeoutguard.repository.DishRepository;
import com.example.takeoutguard.service.DishQueryService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class DishController {
    private final DishQueryService dishQueryService;
    private final DishRepository repository;

    public DishController(DishQueryService dishQueryService, DishRepository repository) {
        this.dishQueryService = dishQueryService;
        this.repository = repository;
    }

    @GetMapping("/api/dishes/{id}")
    public ResponseEntity<Dish> getDish(@PathVariable("id") String id) {
        return ResponseEntity.ofNullable(dishQueryService.queryDish(id));
    }

    @GetMapping("/api/demo/db-query-count")
    public Map<String, Integer> getDatabaseQueryCount() {
        return Map.of("count", repository.getQueryCount());
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ProblemDetail invalidInput(IllegalArgumentException exception) {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.getMessage());
    }
}
