package com.capstone.platform.controller;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Serves the React app for its own routes, so reloading a page such as
 * {@code /app/projects/123/versions} or opening {@code /login} directly works instead of
 * returning 403. The client-side router then shows the right page.
 */
@Controller
public class SpaForwardController {

    /** Client-side routes from frontend/src/App.jsx. Static files and /api/** are not matched. */
    public static final String[] ROUTES = {"/login", "/app", "/app/**", "/projects", "/projects/**"};

    @GetMapping({"/login", "/app", "/app/**", "/projects", "/projects/**"})
    public String index() {
        return "forward:/index.html";
    }
}
