package com.example.msalbff.controller;

import com.example.msalbff.dto.ApiResponse;
import com.example.msalbff.dto.Ride;
import com.example.msalbff.service.RidesService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Controller exposing the rides endpoint.
 *
 * This endpoint:
 * - Requires authentication via HTTP-only cookie
 * - Executes an on-behalf-of token exchange for the rides API
 * - Returns the list of rides from the downstream Java Spring rides service
 */
@RestController
@ConditionalOnProperty(prefix = "rides.api", name = "enabled", havingValue = "true")
@RequestMapping("/")
@CrossOrigin(origins = "${app.cors.allowed-origins}", allowCredentials = "true")
public class RidesController {

    private static final Logger logger = LoggerFactory.getLogger(RidesController.class);

    private final RidesService ridesService;

    public RidesController(RidesService ridesService) {
        this.ridesService = ridesService;
    }

    @GetMapping("/rides")
    public ResponseEntity<ApiResponse<List<Ride>>> getRides() {
        logger.info("Received request to get rides");
        try {
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

            if (authentication == null || !authentication.isAuthenticated()) {
                return ResponseEntity.status(401)
                        .body(ApiResponse.error("Authentication required"));
            }

            Object details = authentication.getDetails();
            if (!(details instanceof String token) || token.isEmpty()) {
                logger.warn("Authentication details did not contain a token string");
                return ResponseEntity.status(401)
                        .body(ApiResponse.error("Authentication token missing"));
            }

            List<Ride> rides = ridesService.getRides(token);
            return ResponseEntity.ok(ApiResponse.success("Rides retrieved successfully", rides));

        } catch (Exception ex) {
            logger.error("Error while retrieving rides", ex);
            return ResponseEntity.status(500)
                    .body(ApiResponse.error("Failed to retrieve rides"));
        }
    }
}
