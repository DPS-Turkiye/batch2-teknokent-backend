package com.dps.teknokent.controller;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.dps.teknokent.dto.requests.InviteCodeCheckRequest;
import com.dps.teknokent.dto.responses.InviteCodeCheckResponse;
import com.dps.teknokent.service.InviteCodeCheckService;
import com.dps.teknokent.util.ClientAddressKey;

import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/auth/invite-code")
@RequiredArgsConstructor
@Tag(name = "Auth")
public class AuthInviteCodeController {

	private final InviteCodeCheckService inviteCodeCheckService;

	/**
	 * Asked by /invite before a Firebase login exists, so it is outside /register, like "Şifremi unuttum". The
	 * browser calls it directly, so the visitor's budget keys on the address the ALB saw, never on a header the
	 * caller could write. A POST so the code stays out of URLs and access logs.
	 */
	@PostMapping("/check")
	public InviteCodeCheckResponse check(@Valid @RequestBody InviteCodeCheckRequest request,
			HttpServletRequest servletRequest) {
		return inviteCodeCheckService.check(request.code(), ClientAddressKey.callerAddress(servletRequest));
	}
}
