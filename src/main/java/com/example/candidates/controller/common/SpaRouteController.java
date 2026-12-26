package com.example.candidates.controller.common;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Forwards client-side SPA routes to {@code /index.html} so direct visits,
 * bookmarks, and browser refreshes work cleanly on History API URLs.
 */
@Controller
public class SpaRouteController {

    @GetMapping({"/candidates/list", "/candidates/{candidateId:\\d+}/details"})
    public String forwardSpa() {
        return "forward:/index.html";
    }
}
