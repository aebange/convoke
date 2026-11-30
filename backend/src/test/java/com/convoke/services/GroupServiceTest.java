package com.convoke.services;

import com.convoke.models.groups.CreateGroupDTO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@ExtendWith(MockitoExtension.class)
class GroupServiceTest {

    @Mock
    private NamedParameterJdbcTemplate namedParameterJdbcTemplate;

    @Mock
    private BCryptPasswordEncoder passwordEncoder;

    @InjectMocks
    private GroupService groupService;

    // ------------------------------------------------------------- secret rules

    @Test
    void rejectsNullSecret() {
        assertThrows(ResponseStatusException.class, () -> groupService.validateSecret(null, "Group password"));
    }

    @Test
    void rejectsBlankSecret() {
        assertThrows(ResponseStatusException.class, () -> groupService.validateSecret("   ", "Group password"));
    }

    @Test
    void rejectsShortSecret() {
        assertThrows(ResponseStatusException.class, () -> groupService.validateSecret("abc123", "Group password"));
    }

    @Test
    void rejectsSecretWithoutDigit() {
        assertThrows(ResponseStatusException.class, () -> groupService.validateSecret("secretabc", "Group password"));
    }

    @Test
    void rejectsSecretWithoutLetter() {
        assertThrows(ResponseStatusException.class, () -> groupService.validateSecret("12345678", "Group password"));
    }

    @Test
    void rejectsSecretOver72BytesIncludingMultibyte() {
        String multibyte = "a1" + "é".repeat(36);
        assertTrue(multibyte.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72);

        assertThrows(ResponseStatusException.class,
                () -> groupService.validateSecret(multibyte, "Admin passphrase"));
    }

    @Test
    void acceptsSecretAt72Bytes() {
        String boundary = "a".repeat(71) + "1";
        assertEquals(72, boundary.getBytes(java.nio.charset.StandardCharsets.UTF_8).length);

        assertDoesNotThrow(() -> groupService.validateSecret(boundary, "Group password"));
    }

    @Test
    void rejectsNonAsciiLetterAndDigit() {
        assertThrows(ResponseStatusException.class,
                () -> groupService.validateSecret("パスワード１", "Group password"));
    }

    @Test
    void acceptsValidSecret() {
        assertDoesNotThrow(() -> groupService.validateSecret("secret123", "Group password"));
    }

    @Test
    void acceptsSecretAtMinimumLength() {
        assertDoesNotThrow(() -> groupService.validateSecret("abcdefg1", "Group password"));
    }

    @Test
    void secretErrorReasonsNeverContainTheRawSecret() {
        String secret = "abcdefghijklmno";

        ResponseStatusException ex = assertThrows(ResponseStatusException.class,
                () -> groupService.validateSecret(secret, "Group password"));
        assertFalse(ex.getReason() != null && ex.getReason().contains(secret));

        String longSecret = "a1" + "é".repeat(36);
        ResponseStatusException byteEx = assertThrows(ResponseStatusException.class,
                () -> groupService.validateSecret(longSecret, "Admin passphrase"));
        assertFalse(byteEx.getReason() != null && byteEx.getReason().contains(longSecret));
    }

    @Test
    void rejectsPassphraseEqualToPassword() {
        assertThrows(ResponseStatusException.class,
                () -> groupService.validateSecretsDiffer("secret123", "secret123"));
    }

    @Test
    void acceptsDifferentPassphraseAndPassword() {
        assertDoesNotThrow(() -> groupService.validateSecretsDiffer("secret123", "another456"));
    }

    // -------------------------------------------------------- member name rules

    @Test
    void rejectsNullMemberList() {
        assertThrows(ResponseStatusException.class, () -> groupService.normalizeMemberNames(null));
    }

    @Test
    void rejectsEmptyMemberList() {
        assertThrows(ResponseStatusException.class, () -> groupService.normalizeMemberNames(List.of()));
    }

    @Test
    void rejectsBlankMemberName() {
        assertThrows(ResponseStatusException.class, () -> groupService.normalizeMemberNames(List.of("Alice", "   ")));
    }

    @Test
    void rejectsMemberNameLongerThan50Characters() {
        assertThrows(ResponseStatusException.class,
                () -> groupService.normalizeMemberNames(List.of("a".repeat(51))));
    }

    @Test
    void acceptsMemberNameAt50Characters() {
        String boundary = "a".repeat(50);

        assertEquals(List.of(boundary), groupService.normalizeMemberNames(List.of(boundary)));
    }

    @Test
    void rejectsNullMemberEntry() {
        assertThrows(ResponseStatusException.class,
                () -> groupService.normalizeMemberNames(Arrays.asList("Alice", null)));
    }

    @Test
    void rejectsCaseInsensitiveDuplicateNames() {
        assertThrows(ResponseStatusException.class,
                () -> groupService.normalizeMemberNames(List.of("Bob", " bob ")));
    }

    @Test
    void trimsMemberNames() {
        List<String> normalized = groupService.normalizeMemberNames(List.of(" Alice ", "Bob"));

        assertEquals(List.of("Alice", "Bob"), normalized);
    }

    @Test
    void rejectsMoreThan50Members() {
        List<String> names = new ArrayList<>();
        for (int i = 0; i <= 50; i++) {
            names.add("member" + i);
        }

        assertThrows(ResponseStatusException.class, () -> groupService.normalizeMemberNames(names));
    }

    @Test
    void acceptsExactly50Members() {
        List<String> names = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            names.add("member" + i);
        }

        assertEquals(50, groupService.normalizeMemberNames(names).size());
    }

    // --------------------------------------------------------------- DTO safety

    @Test
    void createGroupDtoToStringNeverExposesSecrets() {
        CreateGroupDTO dto = new CreateGroupDTO();
        dto.setName("MyGroup");
        dto.setPassword("secret123");
        dto.setAdminPassphrase("admin456");
        dto.setMemberNames(Arrays.asList("Alice", "Bob"));

        String rendered = dto.toString();

        assertTrue(rendered.contains("MyGroup"));
        assertTrue(rendered.contains("memberCount=2"));
        assertFalse(rendered.contains("secret123"));
        assertFalse(rendered.contains("admin456"));
    }
}
