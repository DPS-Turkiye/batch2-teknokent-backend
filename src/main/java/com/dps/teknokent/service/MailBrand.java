package com.dps.teknokent.service;

import org.jspecify.annotations.Nullable;

/**
 * Whose name a program's mail carries. {@link #ODTU_TEKNOKENT} keeps the wording and logo those mails always had;
 * any other institution signs as "Menton · {@code institutionName}", with its logo when it has one ({@code logoUrl},
 * absolute, readable without sign-in).
 */
public record MailBrand(@Nullable String institutionName, @Nullable String logoUrl) {

	public static final MailBrand ODTU_TEKNOKENT = new MailBrand(null, null);

	public boolean isOdtuTeknokent() {
		return institutionName == null;
	}
}
