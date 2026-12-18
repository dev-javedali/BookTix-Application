package com.booktix.security;

import com.booktix.identity.ApiError;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.dao.DataAccessException;

@Component
public class MaintenanceModeFilter extends OncePerRequestFilter {
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public MaintenanceModeFilter(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        String method = request.getMethod();
        String path = request.getRequestURI();
        if (isReadOnly(method) || isAlwaysAvailable(path)) {
            chain.doFilter(request, response);
            return;
        }

        final boolean enabled;
        final String message;
        try {
            MapState state = jdbc.queryForObject("""
                SELECT enabled,message FROM maintenance_state WHERE singleton=true
                """, (rs, row) -> new MapState(rs.getBoolean("enabled"), rs.getString("message")));
            enabled = state != null && state.enabled();
            message = state == null ? "Service maintenance status is unavailable." : state.message();
        } catch (DataAccessException unavailable) {
            response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            mapper.writeValue(response.getOutputStream(),
                new ApiError(false, "Service status is temporarily unavailable; retry later.", List.of()));
            return;
        }

        if (enabled) {
            response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            mapper.writeValue(response.getOutputStream(),
                new ApiError(false, message, List.of()));
            return;
        }
        chain.doFilter(request, response);
    }

    private boolean isReadOnly(String method) {
        return "GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method);
    }

    private boolean isAlwaysAvailable(String path) {
        return path.startsWith("/api/v1/auth/")
            || path.equals("/api/v1/service-status")
            || path.startsWith("/api/v1/admin/operations/")
            || path.startsWith("/api/v1/admin/admission/");
    }

    private record MapState(boolean enabled, String message) {}
}
