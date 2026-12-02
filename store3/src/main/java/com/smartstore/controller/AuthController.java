package com.smartstore.controller;

import com.smartstore.model.User;
import com.smartstore.security.SessionUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.SecurityContextRepository;
import com.smartstore.service.AuthService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/auth")
public class AuthController {

    @Autowired
    private AuthService authService;

    @Autowired
    private SecurityContextRepository securityContextRepository;

    /**
     * Checks the password and, on success, stores the user in a fresh HTTP session
     * (the session id is changed to prevent fixation). Every later request is
     * authorised from that session, not from anything the client sends.
     */
    @PostMapping("/login")
    public Map<String, Object> login(@RequestBody Map<String, String> body,
                                     HttpServletRequest request, HttpServletResponse response) {
        String username = body.get("username");
        String password = body.get("password");

        User user = authService.login(username, password);
        Map<String, Object> map = new HashMap<>();
        if (user == null) {
            map.put("status", "ERROR");
            return map;
        }

        SessionUser principal = new SessionUser(user.getId(), user.getUsername(), user.getRole());
        var authentication = UsernamePasswordAuthenticationToken.authenticated(
                principal, null, List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole())));
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        request.getSession(true);
        request.changeSessionId();
        securityContextRepository.saveContext(context, request, response);

        map.put("status", "OK");
        map.put("role", user.getRole());
        map.put("userId", user.getId());
        return map;
    }

    @PostMapping("/logout")
    public Map<String, Object> logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
        SecurityContextHolder.clearContext();
        return Map.of("status", "OK");
    }

    /** The signed-in user, so pages can check the session instead of trusting sessionStorage. */
    @GetMapping("/me")
    public Map<String, Object> me(@AuthenticationPrincipal SessionUser user) {
        return Map.of("userId", user.id(), "username", user.username(), "role", user.role());
    }

    @PostMapping("/signup")
    public Map<String, String> signup(@RequestBody Map<String, String> body) {
        String username = body.get("username");
        String password = body.get("password");
        String res = authService.signupCustomer(username, password);
        Map<String, String> map = new HashMap<>();
        map.put("status", res);
        return map;
    }

    @PostMapping("/signup/customer")
    public Map<String, String> signupCustomer(@RequestBody Map<String, String> body) {
        String username = body.get("username");
        String password = body.get("password");
        String res = authService.signupCustomer(username, password);
        Map<String, String> map = new HashMap<>();
        map.put("status", res);
        return map;
    }

    @PostMapping("/signup-staff")
    public Map<String, String> signupStaff(@RequestBody Map<String, String> body) {
        String username = body.get("username");
        String password = body.get("password");
        String res = authService.signupStaff(username, password);
        Map<String, String> map = new HashMap<>();
        map.put("status", res);
        return map;
    }

    @PostMapping("/init-admin")
    public Map<String, String> initAdmin(@RequestBody Map<String, String> body) {
        String username = body.get("username");
        String password = body.get("password");
        String res = authService.createAdminIfNotExists(username, password);
        Map<String, String> map = new HashMap<>();
        map.put("status", res);
        return map;
    }
}
