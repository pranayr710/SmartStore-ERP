package com.smartstore.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("it")
class AuthorizationTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;

    private int productId;

    @BeforeEach
    void seed() {
        jdbc.update("INSERT INTO products (name, category, brand, price, stock) VALUES (?, 'Test', 'Test', 100, 10)",
                "authz-" + System.nanoTime());
        productId = jdbc.queryForObject("SELECT LAST_INSERT_ID()", Integer.class);
    }

    private static RequestPostProcessor as(int id, String role) {
        return authentication(UsernamePasswordAuthenticationToken.authenticated(
                new SessionUser(id, role.toLowerCase() + id, role), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @Test
    void anonymousCallsToTheApiAre401() throws Exception {
        mvc.perform(get("/api/orders")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/products")).andExpect(status().isUnauthorized());
    }

    @Test
    void pagesAreStillServedAnonymously() throws Exception {
        mvc.perform(get("/index.html")).andExpect(status().isOk());
        mvc.perform(get("/js/api.js")).andExpect(status().isOk());
    }

    @Test
    void customerCannotChangeStock() throws Exception {
        mvc.perform(patch("/api/products/" + productId + "/stock").with(as(7, "CUSTOMER")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("999"))
                .andExpect(status().isForbidden());
        assertEquals(10, jdbc.queryForObject("SELECT stock FROM products WHERE id = ?", Integer.class, productId));
    }

    @Test
    void staffCanRestock() throws Exception {
        mvc.perform(patch("/api/products/" + productId + "/stock").with(as(2, "STAFF")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("25"))
                .andExpect(status().isOk());
        assertEquals(25, jdbc.queryForObject("SELECT stock FROM products WHERE id = ?", Integer.class, productId));
    }

    @Test
    void customerSeesOnlyTheirOwnOrders() throws Exception {
        mvc.perform(get("/api/orders/customer/7").with(as(7, "CUSTOMER"))).andExpect(status().isOk());
        mvc.perform(get("/api/orders/customer/8").with(as(7, "CUSTOMER"))).andExpect(status().isForbidden());
        mvc.perform(get("/api/orders").with(as(7, "CUSTOMER"))).andExpect(status().isForbidden());
    }

    @Test
    void orderIsRecordedForTheSignedInCustomerNotTheBody() throws Exception {
        mvc.perform(post("/api/orders").with(as(7, "CUSTOMER")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"customerId\":999,\"productId\":" + productId + ",\"quantity\":1}"))
                .andExpect(status().isOk());
        assertEquals(7, jdbc.queryForObject("SELECT customer_id FROM orders WHERE product_id = ?", Integer.class, productId));
    }

    @Test
    void onlyAdminCanCreateStaffAccounts() throws Exception {
        String body = "{\"username\":\"s" + System.nanoTime() + "\",\"password\":\"pw\"}";
        mvc.perform(post("/api/auth/signup-staff").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/signup-staff").with(as(2, "STAFF")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/signup-staff").with(as(1, "ADMIN")).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
    }

    @Test
    void writesWithoutACsrfTokenAreRejected() throws Exception {
        mvc.perform(post("/api/orders").with(as(7, "CUSTOMER"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"productId\":" + productId + ",\"quantity\":1}"))
                .andExpect(status().isForbidden());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE product_id = ?", Integer.class, productId));
    }

    @Test
    void loginCreatesASessionThatAuthorisesLaterRequests() throws Exception {
        // admin / admin123 is seeded by data.sql
        MockHttpSession session = (MockHttpSession) mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"admin123\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("OK"))
                .andReturn().getRequest().getSession(false);

        mvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN"));
        mvc.perform(get("/api/reports/summary").session(session)).andExpect(status().isOk());

        mvc.perform(post("/api/auth/logout").session(session).with(csrf())).andExpect(status().isOk());
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void wrongPasswordCreatesNoSession() throws Exception {
        mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"wrong\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ERROR"));
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
    }
}
