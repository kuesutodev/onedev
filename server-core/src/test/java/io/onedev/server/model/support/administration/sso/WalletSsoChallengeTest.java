package io.onedev.server.model.support.administration.sso;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import org.apache.shiro.authc.AuthenticationException;
import org.junit.jupiter.api.Test;

class WalletSsoChallengeTest {
	@Test
	void bindsProviderPurposeAndCurrentUserAndConsumesFailures() {
		var now = Instant.now();
		var valid = new WalletSsoChallenge("wallet", "https://git.example", 300, 12L, now);
		assertTrue(valid.isLinking());
		valid.claim("wallet", 12L, 12L, now);
		assertThrows(AuthenticationException.class, () -> valid.claim("wallet", 12L, 12L, now));
		for (var mismatch : List.of(
				new Object[] {"other", 12L, 12L}, new Object[] {"wallet", null, null},
				new Object[] {"wallet", 12L, 13L}, new Object[] {"wallet", 13L, 13L})) {
			var challenge = new WalletSsoChallenge("wallet", "https://git.example", 300, 12L, now);
			assertThrows(AuthenticationException.class, () -> challenge.claim((String) mismatch[0],
					(Long) mismatch[1], (Long) mismatch[2], now));
			assertThrows(AuthenticationException.class, () -> challenge.claim("wallet", 12L, 12L, now));
		}
		var login = new WalletSsoChallenge("wallet", "https://git.example", 300, null, now);
		assertFalse(login.isLinking());
		assertThrows(AuthenticationException.class, () -> login.claim("wallet", 12L, 12L, now));
	}

	@Test
	void enforcesServerDeadlineAndExactUriRegardlessOfSignedExpiry() {
		var now = Instant.now();
		var challenge = new WalletSsoChallenge("wallet", "https://git.example:443/gsg", 300, null, now);
		challenge.validateProof(challenge.getNonce(), "git.example:443", "https://git.example:443/gsg", now);
		assertThrows(AuthenticationException.class, () -> challenge.validateProof(challenge.getNonce(),
				"git.example:443", "https://git.example:443/other", now));
		assertThrows(AuthenticationException.class, () -> challenge.validateProof(challenge.getNonce(),
				"git.example:443", "https://git.example:443/gsg", now.minusSeconds(86400)));
		assertThrows(AuthenticationException.class, () -> challenge.claim("wallet", null, null, now.plusSeconds(300)));
		var expired = new WalletSsoChallenge("wallet", "https://git.example", 1, null, now.minusSeconds(10));
		assertThrows(AuthenticationException.class, () -> expired.validateProof(expired.getNonce(),
				"git.example", "https://git.example", now));
	}

	@Test
	void onlyOneConcurrentClaimCanSucceed() throws Exception {
		var now = Instant.now();
		var challenge = new WalletSsoChallenge("wallet", "https://git.example", 300, null, now);
		var executor = Executors.newFixedThreadPool(2);
		try {
			Callable<Boolean> claim = () -> {
				try {
					challenge.claim("wallet", null, null, now);
					return true;
				} catch (AuthenticationException e) {
					return false;
				}
			};
			var results = executor.invokeAll(List.of(claim, claim));
			assertNotEquals(results.get(0).get(), results.get(1).get());
		} finally {
			executor.shutdownNow();
		}
	}
}
