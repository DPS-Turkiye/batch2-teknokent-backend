package com.dps.teknokent.controller;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;

import com.dps.teknokent.dto.requests.LtiLaunchRequest;
import com.dps.teknokent.dto.requests.LtiLoginRequest;
import com.dps.teknokent.dto.responses.LtiLaunchResponse;
import com.dps.teknokent.security.LtiToolKeys;
import com.dps.teknokent.security.SessionTokenService;
import com.dps.teknokent.service.LtiLaunchService;

import io.swagger.v3.oas.annotations.tags.Tag;

/**
 * Moodle's LTI 1.3 steps, made by the browser itself: Moodle posts to the frontend's /lti/login and /lti/launch,
 * which send the browser on here unchanged (307), so the launch's session cookie is set on this host and no
 * server holds a credential for it. Failures go back to the frontend's launch-error page with a reason.
 */
@RestController
@RequestMapping("/api/lti")
@Tag(name = "LTI")
public class LtiController {

	private final LtiLaunchService launchService;
	private final LtiToolKeys toolKeys;
	private final SessionTokenService sessions;
	private final String frontendUrl;

	public LtiController(LtiLaunchService launchService, LtiToolKeys toolKeys, SessionTokenService sessions,
			@Value("${app.mail.public-url:https://menton.com.tr}") String frontendUrl) {
		this.launchService = launchService;
		this.toolKeys = toolKeys;
		this.sessions = sessions;
		this.frontendUrl = frontendUrl;
	}

	/** The OIDC login initiation; Moodle may send it as a GET or a form POST. Answers with Moodle's auth URL. */
	@RequestMapping(path = "/login", method = { RequestMethod.GET, RequestMethod.POST })
	public ResponseEntity<?> login(@RequestParam MultiValueMap<String, String> form) {
		List<String> missing = missing(form, "iss", "login_hint", "target_link_uri");
		if (!missing.isEmpty()) {
			return misconfigured(missing);
		}
		LtiLoginRequest request = new LtiLoginRequest(form.getFirst("iss"), form.getFirst("login_hint"),
				form.getFirst("target_link_uri"), form.getFirst("lti_message_hint"), form.getFirst("client_id"),
				form.getFirst("lti_deployment_id"));
		try {
			return redirect(HttpStatus.FOUND, URI.create(launchService.startLogin(request).redirectUrl()));
		} catch (ResponseStatusException refused) {
			return toLaunchError(refused.getStatusCode());
		}
	}

	/** Moodle's launch: the signed id_token and the state from the login step. Opens the office-hours session. */
	@PostMapping("/launch")
	public ResponseEntity<?> launch(@RequestParam MultiValueMap<String, String> form) {
		List<String> missing = missing(form, "id_token", "state");
		if (!missing.isEmpty()) {
			return misconfigured(missing);
		}
		LtiLaunchResponse launch;
		try {
			launch = launchService.completeLaunch(new LtiLaunchRequest(form.getFirst("id_token"),
					form.getFirst("state")));
		} catch (ResponseStatusException refused) {
			return toLaunchError(refused.getStatusCode());
		}
		URI course = UriComponentsBuilder.fromUriString(frontendUrl)
				.pathSegment("office-hours", "courses", launch.courseId().toString())
				.build().toUri();
		// 303 so the browser follows Moodle's form POST with a GET.
		return ResponseEntity.status(HttpStatus.SEE_OTHER)
				.location(course)
				.header(HttpHeaders.SET_COOKIE,
						SessionTokenService.officeHoursCookie(sessions.issueOfficeHours(launch.userId())).toString())
				.build();
	}

	@GetMapping("/jwks")
	public Map<String, Object> keySet() {
		return toolKeys.publicKeySet();
	}

	private static List<String> missing(MultiValueMap<String, String> form, String... fields) {
		List<String> missing = new ArrayList<>();
		for (String field : fields) {
			String value = form.getFirst(field);
			if (value == null || value.isBlank()) {
				missing.add(field);
			}
		}
		return missing;
	}

	/** Only a Moodle set up wrong sends a form like this, so whoever configures it gets the fields back. */
	private static ResponseEntity<Map<String, String>> misconfigured(List<String> missing) {
		return ResponseEntity.badRequest().body(Map.of("code", "INVALID_REQUEST",
				"message", "Missing LTI fields: " + String.join(", ", missing)));
	}

	private ResponseEntity<Void> toLaunchError(HttpStatusCode status) {
		String reason = status.value() == 403 ? "no-role"
				: status.value() == 400 || status.value() == 401 ? "rejected"
						: "unavailable";
		URI page = UriComponentsBuilder.fromUriString(frontendUrl)
				.pathSegment("office-hours", "launch-error")
				.queryParam("reason", reason)
				.build().toUri();
		return redirect(HttpStatus.SEE_OTHER, page);
	}

	private static ResponseEntity<Void> redirect(HttpStatus status, URI location) {
		return ResponseEntity.status(status).location(location).build();
	}
}
