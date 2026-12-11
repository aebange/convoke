package com.convoke.security;

import com.convoke.models.members.ActingMember;
import com.convoke.services.ActingMemberService;
import org.springframework.core.MethodParameter;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.server.ResponseStatusException;

/**
 * Resolves {@link ActingMember} controller parameters from the {@code X-Convoke-Member}
 * request header. The group always comes from the authenticated JWT principal; the header
 * only names the member. The resolved identity is used for attribution and never for
 * authorization.
 */
@Component
public class ActingMemberResolver implements HandlerMethodArgumentResolver {

    public static final String HEADER = "X-Convoke-Member";

    private final ActingMemberService actingMemberService;

    public ActingMemberResolver(ActingMemberService actingMemberService) {
        this.actingMemberService = actingMemberService;
    }

    @Override
    public boolean supportsParameter(MethodParameter parameter) {
        return parameter.hasParameterAnnotation(ActingMemberParam.class)
                && ActingMember.class.isAssignableFrom(parameter.getParameterType());
    }

    @Override
    public Object resolveArgument(MethodParameter parameter,
                                  ModelAndViewContainer mavContainer,
                                  NativeWebRequest webRequest,
                                  WebDataBinderFactory binderFactory) {
        int groupId = authenticatedGroupId();

        String header = webRequest.getHeader(HEADER);
        if (header == null || header.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Acting member is required");
        }

        int memberId;
        try {
            memberId = Integer.parseInt(header.trim());
        } catch (NumberFormatException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid acting member");
        }

        return actingMemberService.resolve(groupId, memberId);
    }

    private int authenticatedGroupId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof GroupPrincipal principal)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        }
        return principal.getId();
    }
}
