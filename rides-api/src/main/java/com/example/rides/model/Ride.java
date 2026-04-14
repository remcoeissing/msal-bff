package com.example.rides.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "rides")
public class Ride {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String name;

    @Column
    private String description;

    @Column
    private String status;

    @Column(name = "min_height_cm")
    private Integer minHeightCm;

    public Ride() {
    }

    public Ride(String name, String description, String status, Integer minHeightCm) {
        this.name = name;
        this.description = description;
        this.status = status;
        this.minHeightCm = minHeightCm;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Integer getMinHeightCm() {
        return minHeightCm;
    }

    public void setMinHeightCm(Integer minHeightCm) {
        this.minHeightCm = minHeightCm;
    }
}
