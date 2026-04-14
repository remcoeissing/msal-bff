package com.example.msalbff.dto;

/**
 * DTO representing an amusement park ride.
 */
public class Ride {

    private Long id;
    private String name;
    private String description;
    private String status;
    private Integer minHeightCm;

    public Ride() {
    }

    public Ride(Long id, String name, String description, String status, Integer minHeightCm) {
        this.id = id;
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
