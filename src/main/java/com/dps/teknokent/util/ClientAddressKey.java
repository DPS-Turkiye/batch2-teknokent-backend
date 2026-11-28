package com.dps.teknokent.util;

import java.net.Inet6Address;
import java.net.InetAddress;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.regex.Pattern;

import org.jspecify.annotations.Nullable;

import jakarta.servlet.http.HttpServletRequest;

/**
 * The visitor's address, turned into a rate-limit key. A browser calling the API directly is read from the request
 * itself ({@link #callerAddress}); the frontend's server, which once called on everyone's behalf, named the visitor
 * in {@link #HEADER} instead.
 */
public final class ClientAddressKey {

	/** The frontend's server once set this to the visitor's address; nothing reads it any more. */
	public static final String HEADER = "X-Menton-Client-Address";
	public static final String UNKNOWN = "unknown";

	/** Only an IP literal is taken, so a header cannot make a host name lookup or mint endless bucket keys. */
	private static final Pattern IP_LITERAL = Pattern.compile("[0-9A-Fa-f:.]{2,45}");
	/** An IPv6 visitor usually holds a whole /64, so the budget is per /64, not per address in it. */
	private static final int IPV6_PREFIX_BYTES = 8;

	private ClientAddressKey() {
	}

	/**
	 * The address the caller connected from. The ALB appends the address it saw to whatever X-Forwarded-For the
	 * caller sent, so only the last entry is ours; the first, and X-Real-IP, are whatever the caller chose to write.
	 */
	// ponytail: trusts exactly one proxy hop (the ALB, xff_header_processing_mode = append; 8080 accepts only
	// the ALB's security group). If another proxy is added in front, skip that many trailing entries.
	public static String callerAddress(HttpServletRequest request) {
		String forwardedFor = request.getHeader("X-Forwarded-For");
		if (forwardedFor != null && !forwardedFor.isBlank()) {
			String[] hops = forwardedFor.split(",");
			return hops[hops.length - 1].trim();
		}
		return request.getRemoteAddr();
	}

	/** The key for {@code clientAddress}, or {@link #UNKNOWN} when it is missing or not an IP literal. */
	public static String of(@Nullable String clientAddress) {
		String value = clientAddress == null ? "" : clientAddress.trim();
		if (!IP_LITERAL.matcher(value).matches()) {
			return UNKNOWN;
		}
		try {
			InetAddress address = InetAddress.ofLiteral(value);
			if (address instanceof Inet6Address) {
				return "v6:" + HexFormat.of().formatHex(Arrays.copyOf(address.getAddress(), IPV6_PREFIX_BYTES));
			}
			return address.getHostAddress();
		} catch (IllegalArgumentException invalid) {
			return UNKNOWN;
		}
	}
}
