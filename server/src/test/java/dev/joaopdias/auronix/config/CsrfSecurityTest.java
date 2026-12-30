package dev.joaopdias.auronix.config;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import dev.joaopdias.auronix.core.user.UserController;
import dev.joaopdias.auronix.core.user.UserService;
import dev.joaopdias.auronix.core.user.dto.AuthResponseDto;
import dev.joaopdias.auronix.core.user.dto.CreateUserDto;
import dev.joaopdias.auronix.core.user.dto.LoginUserDto;
import dev.joaopdias.auronix.core.user.dto.UpdateUserDto;
import dev.joaopdias.auronix.core.user.dto.UserResponseDto;
import dev.joaopdias.auronix.shared.security.AuthenticatedUser;
import dev.joaopdias.auronix.shared.security.ClientIpResolver;
import dev.joaopdias.auronix.shared.security.DistributedRateLimitService;
import dev.joaopdias.auronix.shared.security.JwtAuthFilter;
import dev.joaopdias.auronix.shared.services.SecurityService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.context.annotation.Import;

@WebMvcTest({ UserController.class, CsrfController.class })
@AutoConfigureMockMvc
@Import({ SecurityConfig.class, CorsConfig.class, JwtAuthFilter.class })
@TestPropertySource(properties = "security.cookie.secure=true")
class CsrfSecurityTest {
    private static final UUID USER_ID = UUID.fromString("019b1f0d-9b5c-7c5f-9a57-34e2d66fbd10");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private SecurityService securityService;

    @MockitoBean
    private UserService userService;

    @MockitoBean
    private DistributedRateLimitService rateLimitService;

    @MockitoBean
    private ClientIpResolver clientIpResolver;

    @Test
    void csrfBootstrapReturnsTokenInNoStoreResponseAndSeparateCookie() throws Exception {
        MvcResult result = mockMvc.perform(get("/csrf"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.token").isNotEmpty())
            .andExpect(cookie().exists("XSRF-TOKEN"))
            .andExpect(cookie().httpOnly("XSRF-TOKEN", true))
            .andExpect(cookie().secure("XSRF-TOKEN", true))
            .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
                .string("Cache-Control", org.hamcrest.Matchers.containsString("no-store")))
            .andReturn();
        assertThat(result.getResponse().getCookie("XSRF-TOKEN").getAttribute("SameSite")).isEqualTo("Strict");
    }

    @Test
    void loginRequiresMissingInvalidAndValidCsrfTokens() throws Exception {
        assertRejectedWithoutCsrf(post("/user/login").content(loginBody()));
        assertRejectedWithInvalidCsrf(post("/user/login").content(loginBody()));
        when(userService.login(any(LoginUserDto.class))).thenReturn(authResponse("login-token"));

        mockMvc.perform(withCsrf(post("/user/login").content(loginBody())))
            .andExpect(status().isOk())
            .andExpect(cookie().value("access_token", "login-token"))
            .andExpect(cookie().maxAge("XSRF-TOKEN", 0));
    }

    @Test
    void accountCreationRequiresMissingInvalidAndValidCsrfTokens() throws Exception {
        assertRejectedWithoutCsrf(post("/user").content(createBody()));
        assertRejectedWithInvalidCsrf(post("/user").content(createBody()));
        when(userService.create(any(CreateUserDto.class))).thenReturn(authResponse("created-token"));

        mockMvc.perform(withCsrf(post("/user").content(createBody())))
            .andExpect(status().isOk())
            .andExpect(cookie().value("access_token", "created-token"))
            .andExpect(cookie().maxAge("XSRF-TOKEN", 0));
    }

    @Test
    void logoutRequiresMissingInvalidAndValidCsrfTokens() throws Exception {
        assertRejectedWithoutCsrf(post("/user/logout"));
        assertRejectedWithInvalidCsrf(post("/user/logout"));

        mockMvc.perform(withCsrf(post("/user/logout")))
            .andExpect(status().isOk())
            .andExpect(cookie().maxAge("access_token", 0))
            .andExpect(cookie().maxAge("XSRF-TOKEN", 0));
    }

    @Test
    void authenticatedWriteRequiresMissingInvalidAndValidCsrfTokens() throws Exception {
        assertRejectedWithoutCsrf(updateRequest());
        assertRejectedWithInvalidCsrf(updateRequest());

        mockMvc.perform(withCsrf(updateRequest()))
            .andExpect(status().isOk());
    }

    @Test
    void tokenRefreshClearsThePreviousCsrfCookie() throws Exception {
        when(securityService.decodeJwt("old-token")).thenReturn(USER_ID);
        when(userService.decodeToken("old-token")).thenReturn(authResponse("new-token"));

        mockMvc.perform(get("/user").cookie(new Cookie("access_token", "old-token")))
            .andExpect(status().isOk())
            .andExpect(cookie().value("access_token", "new-token"))
            .andExpect(cookie().maxAge("XSRF-TOKEN", 0));
    }

    private static MockHttpServletRequestBuilder updateRequest() {
        return patch("/user")
            .with(authentication(new UsernamePasswordAuthenticationToken(
                new AuthenticatedUser(USER_ID), null, List.of()
            )))
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"name\":\"Joao\"}");
    }

    private void assertRejectedWithoutCsrf(MockHttpServletRequestBuilder request) throws Exception {
        mockMvc.perform(request.contentType(MediaType.APPLICATION_JSON))
            .andExpect(status().isForbidden());
    }

    private void assertRejectedWithInvalidCsrf(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult bootstrap = mockMvc.perform(get("/csrf")).andExpect(status().isOk()).andReturn();
        String issuedToken = JsonPath.read(bootstrap.getResponse().getContentAsString(), "$.token");
        mockMvc.perform(request
                .contentType(MediaType.APPLICATION_JSON)
                .cookie(new Cookie("XSRF-TOKEN", issuedToken))
                .header("X-XSRF-TOKEN", "invalid-token"))
            .andExpect(status().isForbidden());
    }

    private MockHttpServletRequestBuilder withCsrf(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult bootstrap = mockMvc.perform(get("/csrf")).andExpect(status().isOk()).andReturn();
        String token = JsonPath.read(bootstrap.getResponse().getContentAsString(), "$.token");
        return request
            .contentType(MediaType.APPLICATION_JSON)
            .cookie(new Cookie("XSRF-TOKEN", token))
            .header("X-XSRF-TOKEN", token);
    }

    private static String loginBody() {
        return "{\"email\":\"joao@example.com\",\"password\":\"Password1!\"}";
    }

    private static String createBody() {
        return "{\"email\":\"joao@example.com\",\"name\":\"Joao\",\"password\":\"Password1!\"}";
    }

    private static AuthResponseDto authResponse(String token) {
        return new AuthResponseDto(token, new UserResponseDto(USER_ID, "joao@example.com", "Joao", Instant.now()));
    }
}
