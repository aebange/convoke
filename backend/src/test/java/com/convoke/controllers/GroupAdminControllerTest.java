package com.convoke.controllers;

import com.convoke.config.AppConfig;
import com.convoke.config.SecurityConfig;
import com.convoke.models.groups.AdminActionDTO;
import com.convoke.security.JwtService;
import com.convoke.services.ExceptionService;
import com.convoke.services.GroupDetailsService;
import com.convoke.services.GroupService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(controllers = GroupController.class)
@Import({SecurityConfig.class, JwtService.class, AppConfig.class})
@TestPropertySource(properties = {
        "convoke.jwt.secret=" + GroupAdminControllerTest.SECRET,
        "convoke.jwt.expiration-days=30"
})
class GroupAdminControllerTest {

    static final String SECRET = "3rs1PJDRvUbfiE69leG8gCWeTF1UL9BM/CRfKCIblfE=";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private GroupDetailsService groupDetailsService;

    @MockitoBean
    private GroupService groupService;

    @MockitoBean
    private ExceptionService exceptionService;

    @Test
    void verifyAdminUsesTokenGroupAndRequestBody() throws Exception {
        mockMvc.perform(post("/api/groups/MyGroup/admin/verify")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adminPassphrase\":\"admin456\",\"actorMemberId\":101}"))
                .andExpect(status().isNoContent());

        verify(groupService).verifyAdmin(
                eq("MyGroup"),
                eq(7),
                argThat(dto -> "admin456".equals(dto.getAdminPassphrase())
                        && Integer.valueOf(101).equals(dto.getActorMemberId())));
    }

    @Test
    void verifyAdminRequiresAuthentication() throws Exception {
        mockMvc.perform(post("/api/groups/MyGroup/admin/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adminPassphrase\":\"admin456\",\"actorMemberId\":101}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void verifyAdminPropagatesGenericForbiddenWithoutSecrets() throws Exception {
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN, "Incorrect admin passphrase"))
                .when(groupService).verifyAdmin(eq("MyGroup"), eq(7), org.mockito.ArgumentMatchers.any(AdminActionDTO.class));

        MvcResult result = mockMvc.perform(post("/api/groups/MyGroup/admin/verify")
                        .header("Authorization", "Bearer " + jwtService.issue(7, "MyGroup"))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"adminPassphrase\":\"admin456\",\"actorMemberId\":101}"))
                .andExpect(status().isForbidden())
                .andReturn();

        assertThat(result.getResponse().getContentAsString())
                .isEqualTo("Incorrect admin passphrase")
                .doesNotContain("admin456")
                .doesNotContain("Hash");
    }
}
