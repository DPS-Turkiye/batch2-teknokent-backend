package com.dps.teknokent.security;

import java.time.Instant;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.exception.InvalidRequestException;
import com.dps.teknokent.util.Texts;

public final class CurrentActor {

	private CurrentActor() {
	}

	// A verified bearer token always wins; the actorId is only trusted on the
	// shared service credentials the Next.js proxy uses.
	/**
	 * Like {@link #resolve}, but null instead of an error when nobody is named: for reads that only narrow what a
	 * known caller sees. A signed-in caller is always themselves.
	 */
	public static @Nullable UUID resolveOptional(@Nullable UUID requestedActorId) {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof AppUserPrincipal principal) {
			return principal.id();
		}
		return requestedActorId;
	}

	/**
	 * The Firebase uid behind a bearer token, for /api/onboarding paths that run before the account is approved
	 * (or exists). The proxy's shared credentials never carry one, so they cannot act for anybody here.
	 */
	public static String firebaseUid() {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof FirebaseIdentity identity) {
			return identity.uid();
		}
		if (authentication != null
				&& authentication.getPrincipal() instanceof AppUserPrincipal principal
				&& principal.firebaseUid() != null
				&& !principal.firebaseUid().isBlank()) {
			return principal.firebaseUid();
		}
		throw new InvalidRequestException("A Firebase session is required.");
	}

	public static UUID resolve(@Nullable UUID requestedActorId) {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof AppUserPrincipal principal) {
			return principal.id();
		}
		if (requestedActorId == null) {
			throw new InvalidRequestException("actorId is required");
		}
		return requestedActorId;
	}

	/**
	 * When the caller behind the verified token last entered their credentials; null on the service credentials or
	 * when the token did not say.
	 */
	public static @Nullable Instant signedInAt() {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof AppUserPrincipal principal) {
			return principal.signedInAt();
		}
		return null;
	}

	/**
	 * The caller's own account from their verified Firebase sign-in, and nothing else: for actions too grave to
	 * take on the word of the shared service credentials, where the actor is only a field the caller fills in.
	 */
	public static UUID requireSignedIn() {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof AppUserPrincipal principal) {
			return principal.id();
		}
		throw new ResponseStatusException(HttpStatus.FORBIDDEN, Texts.forRequest("error.signInRequiredForAction"));
	}

	/**
	 * The office-hours person behind the request's office-hours session (an LTI launch); 403 for anyone else. The
	 * office-hours endpoints name that person in their path, and it must be this one.
	 */
	public static UUID officeHoursUser() {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof OfficeHoursPrincipal principal) {
			return principal.userId();
		}
		throw new ResponseStatusException(HttpStatus.FORBIDDEN, "No office-hours session");
	}

	/** Like {@link #officeHoursUser()}, for an endpoint that names the person: it must be the session's own. */
	public static UUID requireOfficeHoursUser(UUID named) {
		Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
		if (authentication != null && authentication.getPrincipal() instanceof OfficeHoursPrincipal principal
				&& principal.userId().equals(named)) {
			return named;
		}
		throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This is not your office-hours session");
	}
}
