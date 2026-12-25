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

	@Test
	void preservesZeroMillisecondBrowserWireFormatAndRejectsNonCanonicalOrInvalidSignatures() {
		var key = ECKeyPair.create(BigInteger.ONE);
		var address = Keys.toChecksumAddress("0x" + Keys.getAddress(key));
		// Browser Date.prototype.toISOString() always emits ".000Z" even on whole seconds
		var browserWireMessage = "git.example wants you to sign in with your Ethereum account:\n"
				+ address + "\n\n"
				+ "Sign in to GSG\n\n"
				+ "URI: https://git.example\n"
				+ "Version: 1\n"
				+ "Chain ID: 1\n"
				+ "Nonce: 0123456789abcdef\n"
				+ "Issued At: 2026-10-15T10:00:00.000Z\n"
				+ "Expiration Time: 2026-10-15T10:05:00.000Z";
		var signed = Sign.signPrefixedMessage(browserWireMessage.getBytes(StandardCharsets.UTF_8), key);
		var rHex = Numeric.toHexStringNoPrefix(Numeric.toBytesPadded(new BigInteger(1, signed.getR()), 32));
		var sBig = new BigInteger(1, signed.getS());
		var sHex = Numeric.toHexStringNoPrefix(Numeric.toBytesPadded(sBig, 32));
		int v = signed.getV()[0] & 0xFF;
		var validSig = "0x" + rHex + sHex + String.format("%02x", v);

		var parsed = SiweMessage.parse(browserWireMessage.replace("\n", "\r\n"));
		assertTrue(SiweVerifier.verify(parsed, validSig));

		// Reject trailing/leading injected whitespace that was not signed
		assertThrows(AuthenticationException.class, () -> SiweMessage.parse("  " + browserWireMessage));
		assertThrows(AuthenticationException.class, () -> SiweMessage.parse(browserWireMessage + "\nExtra: line"));

		// Reject flipped recovery ID (no 1 - recId fallback)
		int flippedV = (v == 27) ? 28 : 27;
		var flippedSig = "0x" + rHex + sHex + String.format("%02x", flippedV);
		assertFalse(SiweVerifier.verify(parsed, flippedSig));

		// Reject invalid recovery IDs (e.g. 29 and 0xff signed-byte wraparound)
		assertThrows(AuthenticationException.class,
				() -> SiweVerifier.recoverAddress(browserWireMessage, "0x" + rHex + sHex + "1d"));
		assertThrows(AuthenticationException.class,
				() -> SiweVerifier.recoverAddress(browserWireMessage, "0x" + rHex + sHex + "ff"));

		// Reject EIP-2 malleable high-s signature (n - s)
		BigInteger highS = Sign.CURVE_PARAMS.getN().subtract(sBig);
		var highSHex = Numeric.toHexStringNoPrefix(Numeric.toBytesPadded(highS, 32));
		assertThrows(AuthenticationException.class,
				() -> SiweVerifier.recoverAddress(browserWireMessage, "0x" + rHex + highSHex + String.format("%02x", v)));
	}
}
