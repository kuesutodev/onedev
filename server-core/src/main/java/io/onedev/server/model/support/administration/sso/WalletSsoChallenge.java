package io.onedev.server.model.support.administration.sso;

import java.io.Serializable;
import java.net.URI;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Objects;

import org.apache.shiro.authc.AuthenticationException;
import org.apache.wicket.Session;

import io.onedev.server.security.SecurityUtils;
import io.onedev.server.web.page.security.SsoProcessPage;

/** One pending wallet proof per session; time and purpose are server-owned. */
public final class WalletSsoChallenge implements Serializable {
	private static final long serialVersionUID = 1L;
	private static final String SESSION_KEY = "walletSsoChallenge";
	private static final SecureRandom RANDOM = new SecureRandom();
	private final String provider;
	private final String nonce;
	private final String domain;
	private final String uri;
	private final int lifetimeSeconds;
	private final Instant issuedAt;
	private final Instant expiresAt;
	private final Long linkUserId;
	private boolean consumed;

	WalletSsoChallenge(String provider, String serverUrl, int lifetime, Long linkUserId, Instant now) {
		if (lifetime <= 0)
			throw new AuthenticationException("Wallet challenge lifetime must be positive");
		var origin = URI.create(serverUrl);
		if (origin.getHost() == null || origin.getUserInfo() != null
				|| !("https".equals(origin.getScheme()) || "http".equals(origin.getScheme())))
			throw new AuthenticationException("Invalid wallet server URL");
		this.provider = provider;
		this.uri = serverUrl;
		this.domain = origin.getRawAuthority();
		this.lifetimeSeconds = lifetime;
		this.issuedAt = now;
		this.expiresAt = now.plusSeconds(lifetime);
		this.linkUserId = linkUserId;
		var bytes = new byte[16];
		RANDOM.nextBytes(bytes);
		this.nonce = HexFormat.of().formatHex(bytes);
	}

	public static WalletSsoChallenge issue(String provider, String serverUrl, int lifetime) {
		var session = Session.get();
		session.bind();
		synchronized (session) {
			var linkUserId = (Long) session.getAttribute(SsoProcessPage.SESSION_ATTR_LINK_MODE);
			if (linkUserId != null && !SsoAccountHelper.isLinkRequest(SecurityUtils.getAuthUser(), linkUserId))
				throw new AuthenticationException("Sign in again before linking a wallet");
			var challenge = new WalletSsoChallenge(provider, serverUrl, lifetime, linkUserId, Instant.now());
			session.setAttribute(SESSION_KEY, challenge);
			return challenge;
		}
	}

	public static WalletSsoChallenge getRequired(String provider) {
		var session = Session.get();
		synchronized (session) {
			var challenge = (WalletSsoChallenge) session.getAttribute(SESSION_KEY);
			if (challenge == null || challenge.consumed || !challenge.provider.equals(provider))
				throw new AuthenticationException("No pending wallet authentication. Please try again.");
			challenge.checkDeadline(Instant.now());
			return challenge;
		}
	}

	public static WalletSsoChallenge consume(String provider) {
		var session = Session.get();
		synchronized (session) {
			var challenge = (WalletSsoChallenge) session.getAttribute(SESSION_KEY);
			session.removeAttribute(SESSION_KEY);
			if (challenge == null)
				throw new AuthenticationException("No pending wallet authentication. Please try again.");
			var user = SecurityUtils.getAuthUser();
			var currentLink = (Long) session.getAttribute(SsoProcessPage.SESSION_ATTR_LINK_MODE);
			if (currentLink != null && !SsoAccountHelper.isLinkRequest(user, currentLink))
				throw new AuthenticationException("Sign in again before linking a wallet");
			challenge.claim(provider, currentLink, user != null ? user.getId() : null, Instant.now());
			return challenge;
		}
	}

	// Consume even failed attempts, including provider/purpose mismatches.
	synchronized void claim(String provider, Long linkUserId, Long currentUserId, Instant now) {
		if (consumed)
			throw new AuthenticationException("Wallet challenge already used");
		consumed = true;
		if (!this.provider.equals(provider) || !Objects.equals(this.linkUserId, linkUserId)
				|| !Objects.equals(linkUserId, currentUserId))
			throw new AuthenticationException("Wallet challenge context changed. Please try again.");
		checkDeadline(now);
	}

	private void checkDeadline(Instant now) {
		if (!now.isBefore(expiresAt))
			throw new AuthenticationException("Wallet challenge expired. Please try again.");
	}

	public void validateProof(String nonce, String domain, String uri, Instant signedAt) {
		var now = Instant.now();
		checkDeadline(now);
		if (!this.nonce.equals(nonce) || !this.domain.equalsIgnoreCase(domain) || !this.uri.equals(uri))
			throw new AuthenticationException("Wallet challenge nonce or origin mismatch");
		// Browser clocks may drift slightly, but cannot supply an arbitrarily old proof.
		if (signedAt == null || signedAt.isBefore(issuedAt.minusSeconds(60))
				|| signedAt.isAfter(now.plusSeconds(60)))
			throw new AuthenticationException("Wallet proof issue time is invalid");
	}

	public String getNonce() {
		return nonce;
	}

	public String getDomain() {
		return domain;
	}

	public String getUri() {
		return uri;
	}

	public int getLifetimeSeconds() {
		return lifetimeSeconds;
	}

	public boolean isLinking() {
		return linkUserId != null;
	}

	public static void clear() {
		var session = Session.get();
		synchronized (session) {
			session.removeAttribute(SESSION_KEY);
			session.setAttribute(SsoProcessPage.SESSION_ATTR_LINK_MODE, null);
		}
	}
}
