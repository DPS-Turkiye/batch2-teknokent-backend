package com.dps.teknokent.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;

import com.dps.teknokent.domain.UserAccountStatus;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.exception.InvalidRequestException;

class CurrentActorTest {

	private static final UUID SIGNED_IN = UUID.fromString("20000000-0000-0000-0000-000000000001");
	private static final UUID CLAIMED = UUID.fromString("20000000-0000-0000-0000-000000000002");

	@AfterEach
	void clearContext() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void prefersTheVerifiedBearerUserOverTheClaimedActor() {
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
				new AppUserPrincipal(SIGNED_IN, "founder@dongu.co", UserRole.MENTEE, UserAccountStatus.APPROVED, "uid"),
				null, List.of()));

		assertThat(CurrentActor.resolve(CLAIMED)).isEqualTo(SIGNED_IN);
	}

	@Test
	void neverActsAsTheNamedActorWithoutAnAccountSession() {
		assertUnauthorized(() -> CurrentActor.resolve(CLAIMED));
		assertUnauthorized(() -> CurrentActor.resolve(null));

		signIn("anonymousUser");
		assertUnauthorized(() -> CurrentActor.resolve(CLAIMED));

		signIn(new FirebaseIdentity("uid-new", "yeni@dongu.co", true));
		assertUnauthorized(() -> CurrentActor.resolve(CLAIMED));

		signIn(new OfficeHoursPrincipal(CLAIMED));
		assertUnauthorized(() -> CurrentActor.resolve(CLAIMED));
	}

	@Test
	void anOptionalActorIsTheSignedInUserWhateverTheRequestNames() {
		signIn(account("uid"));

		assertThat(CurrentActor.resolveOptional(CLAIMED)).isEqualTo(SIGNED_IN);
		assertThat(CurrentActor.resolveOptional(null)).isEqualTo(SIGNED_IN);
	}

	@Test
	void anOptionalActorWithoutAnAccountSessionIsNobodyWhateverTheRequestNames() {
		assertThat(CurrentActor.resolveOptional(CLAIMED)).isNull();

		signIn("anonymousUser");
		assertThat(CurrentActor.resolveOptional(CLAIMED)).isNull();

		signIn(new FirebaseIdentity("uid-new", "yeni@dongu.co", true));
		assertThat(CurrentActor.resolveOptional(CLAIMED)).isNull();
		assertThat(CurrentActor.resolveOptional(null)).isNull();
	}

	// Before the account exists the bearer filter leaves only the Firebase login as the principal.
	@Test
	void theFirebaseUidComesFromTheLoginItselfDuringOnboarding() {
		signIn(new FirebaseIdentity("uid-new", "yeni@dongu.co", true));

		assertThat(CurrentActor.firebaseUid()).isEqualTo("uid-new");
	}

	@Test
	void theFirebaseUidOfASignedInAccountIsTheOneItsTokenCarried() {
		signIn(account("uid-known"));

		assertThat(CurrentActor.firebaseUid()).isEqualTo("uid-known");
	}

	@Test
	void thereIsNoFirebaseUidWithoutAFirebaseSession() {
		assertThatThrownBy(CurrentActor::firebaseUid).isInstanceOf(InvalidRequestException.class);

		signIn("anonymousUser");
		assertThatThrownBy(CurrentActor::firebaseUid).isInstanceOf(InvalidRequestException.class);

		signIn(account(null));
		assertThatThrownBy(CurrentActor::firebaseUid).isInstanceOf(InvalidRequestException.class);

		signIn(account(" "));
		assertThatThrownBy(CurrentActor::firebaseUid).isInstanceOf(InvalidRequestException.class);
	}

	@Test
	void aGraveActionTakesOnlyTheSignedInAccount() {
		assertThatThrownBy(CurrentActor::requireSignedIn).isInstanceOfSatisfying(ResponseStatusException.class,
				exception -> assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

		signIn("anonymousUser");
		assertThatThrownBy(CurrentActor::requireSignedIn).isInstanceOfSatisfying(ResponseStatusException.class,
				exception -> assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

		signIn(new FirebaseIdentity("uid-new", "yeni@dongu.co", true));
		assertThatThrownBy(CurrentActor::requireSignedIn).isInstanceOfSatisfying(ResponseStatusException.class,
				exception -> assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

		signIn(account("uid"));
		assertThat(CurrentActor.requireSignedIn()).isEqualTo(SIGNED_IN);
	}

	private static void assertUnauthorized(ThrowingCallable call) {
		assertThatThrownBy(call).isInstanceOfSatisfying(ResponseStatusException.class,
				exception -> assertThat(exception.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));
	}

	private static AppUserPrincipal account(String firebaseUid) {
		return new AppUserPrincipal(SIGNED_IN, "founder@dongu.co", UserRole.MENTEE, UserAccountStatus.APPROVED,
				firebaseUid);
	}

	private static void signIn(Object principal) {
		SecurityContextHolder.getContext().setAuthentication(
				new UsernamePasswordAuthenticationToken(principal, null, List.of()));
	}
}
