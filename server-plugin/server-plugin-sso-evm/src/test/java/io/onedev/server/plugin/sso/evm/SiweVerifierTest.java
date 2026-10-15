package io.onedev.server.plugin.sso.evm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

import org.apache.shiro.authc.AuthenticationException;
import org.junit.jupiter.api.Test;
import org.web3j.crypto.ECKeyPair;
import org.web3j.crypto.Keys;
import org.web3j.crypto.Sign;
import org.web3j.utils.Numeric;

class SiweVerifierTest {

	@Test
	void authenticatesParsedWalletProofAndRejectsChangedIdentityOrMessage() {
		var key = ECKeyPair.create(BigInteger.ONE);
		var address = Keys.toChecksumAddress("0x" + Keys.getAddress(key));
		var message = new SiweMessage("git.example", address, "Sign in to GSG",
				"https://git.example", "1", 1, "0123456789abcdef",
				Instant.parse("2026-10-15T10:00:00.123Z"), null);
		var signed = Sign.signPrefixedMessage(message.toMessage().getBytes(StandardCharsets.UTF_8), key);
		var signature = Numeric.toHexString(signed.getR())
				+ Numeric.toHexStringNoPrefix(signed.getS()) + Numeric.toHexStringNoPrefix(signed.getV());
		var parsed = SiweMessage.parse(message.toMessage().replace("\n", "\r\n"));
		assertEquals(address, parsed.getAddress());
		assertTrue(SiweVerifier.verify(parsed, signature));
		parsed.setStatement("Link a different account");
		assertFalse(SiweVerifier.verify(parsed, signature));
		parsed.setStatement(message.getStatement());
		parsed.setAddress(Keys.toChecksumAddress("0x" + Keys.getAddress(ECKeyPair.create(BigInteger.TWO))));
		assertFalse(SiweVerifier.verify(parsed, signature));
		assertFalse(SiweVerifier.verify(message, "0x1234"));
	}

	@Test
	void rejectsWrongChallengeOriginAndExpiredProof() {
		var message = new SiweMessage("git.example", "0x0000000000000000000000000000000000000001",
				"Sign in to GSG", "https://git.example", "1", 1, "nonce123",
				Instant.now().minusSeconds(30), Instant.now().plusSeconds(30));
		message.validate("nonce123", "git.example");
		assertThrows(AuthenticationException.class, () -> message.validate("wrong", "git.example"));
		assertThrows(AuthenticationException.class, () -> message.validate("nonce123", "other.example"));
		message.setExpirationTime(Instant.now().minusSeconds(1));
		assertThrows(AuthenticationException.class, () -> message.validate("nonce123", "git.example"));
	}
}
