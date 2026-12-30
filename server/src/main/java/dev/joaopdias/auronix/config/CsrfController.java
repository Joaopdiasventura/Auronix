package dev.joaopdias.auronix.config;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class CsrfController {
    @GetMapping("/csrf")
    public ResponseEntity<CsrfTokenResponse> token(@RequestAttribute("_csrf") CsrfToken csrfToken) {
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(new CsrfTokenResponse(csrfToken.getToken()));
    }

    public record CsrfTokenResponse(String token) {}
}
