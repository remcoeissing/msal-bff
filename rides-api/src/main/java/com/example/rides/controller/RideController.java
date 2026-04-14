package com.example.rides.controller;

import com.example.rides.model.Ride;
import com.example.rides.repository.RideRepository;
import jakarta.annotation.security.RolesAllowed;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Rides API protected by Entra ID (Azure AD) via JWT bearer tokens.
 *
 * The BFF acquires an access token for this API and calls GET /rides.
 */
@RestController
@RequestMapping("/rides")
public class RideController {

    private final RideRepository rideRepository;

    public RideController(RideRepository rideRepository) {
        this.rideRepository = rideRepository;
    }

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<List<Ride>> getRides() {
        List<Ride> rides = rideRepository.findAll();
        return ResponseEntity.ok(rides);
    }
}
